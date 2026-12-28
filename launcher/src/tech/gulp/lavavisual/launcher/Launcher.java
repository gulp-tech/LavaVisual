package tech.gulp.lavavisual.launcher;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

// LavaVisual Launcher: downloads Minecraft, Fabric Loader, Fabric API and the
// mod itself into a portable "game" folder next to the launcher, then starts
// the game with an offline name. No account needed; premium servers that
// insist on a licensed name will still want the real account nickname typed in.
public final class Launcher {
    private Launcher() { }

    private static final String MC = "26.2";
    private static final String LOADER = "0.19.3";
    private static final String FABRIC_API = "0.161.0+26.2";
    private static final String MOD_FILE = "lavavisual-1.0.2-mc26.2.jar";
    private static final String MANIFEST_URL = "https://launchermeta.mojang.com/mc/game/version_manifest_v2.json";
    private static final String FABRIC_PROFILE_URL =
            "https://meta.fabricmc.net/v2/versions/loader/" + MC + "/" + LOADER + "/profile/json";
    private static final String CENTRAL = "https://repo1.maven.org/maven2/";

    interface Ui {
        void log(String line);
        void progress(double fraction, String label);
    }

    private final Path base;
    private final Path gameDir;

    Launcher(Path base) {
        this.base = base;
        this.gameDir = base.resolve("game");
    }

    // ------------------------------------------------------------------ main

    public static void main(String[] args) throws Exception {
        String name = "Player";
        int seconds = 0;
        boolean headless = false;
        Path baseOverride = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--headless" -> headless = true;
                case "--name" -> name = ++i < args.length ? args[i] : name;
                case "--seconds" -> seconds = ++i < args.length ? Integer.parseInt(args[i]) : 0;
                case "--dir" -> baseOverride = ++i < args.length ? Path.of(args[i]) : null;
                default -> { }
            }
        }
        Path base = baseOverride != null ? baseOverride.toAbsolutePath() : defaultBase();
        Launcher launcher = new Launcher(base);
        if (headless || java.awt.GraphicsEnvironment.isHeadless()) {
            launcher.runHeadless(name, seconds);
        } else {
            SwingUtilities.invokeLater(() -> new Window(launcher).show());
        }
    }

    private static Path defaultBase() {
        try {
            Path source = Path.of(Launcher.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path dir = Files.isDirectory(source) ? source : source.getParent();
            if (dir != null) return dir.toAbsolutePath();
        } catch (Exception ignored) {
            // fall through to the working directory
        }
        return Path.of(".").toAbsolutePath();
    }

    private void runHeadless(String name, int seconds) throws Exception {
        Ui ui = new Ui() {
            public void log(String line) { System.out.println(line); }
            public void progress(double fraction, String label) {
                System.out.printf("[%s] %s%n", fraction < 0 ? "...." : String.format("%.0f%%", fraction * 100), label);
            }
        };
        Process process = run(sanitize(name), ui);
        if (seconds <= 0) {
            int code = process.waitFor();
            System.exit(code);
        }
        Thread.sleep(seconds * 1000L);
        process.destroyForcibly();
        process.waitFor();
        Path latest = gameDir.resolve("logs/latest.log");
        String log = Files.exists(latest) ? Files.readString(latest) : "";
        boolean ok = log.contains("LavaVisual") || log.contains("Fabric Loader") || log.contains("Setting user:");
        System.out.println(ok ? "LAUNCH OK" : "LAUNCH CHECK FAILED");
        System.exit(ok ? 0 : 1);
    }

    // ------------------------------------------------------------- pipeline

    Process run(String name, Ui ui) throws Exception {
        ui.log("LavaVisual · Minecraft " + MC + " + Fabric Loader " + LOADER);
        Files.createDirectories(gameDir);
        Map<String, Object> vanilla = fetchVanilla();
        int requiredJava = (int) Json.num(Json.get(vanilla, "javaVersion").get("majorVersion"), 25);
        String javaExe = ensureJava(requiredJava, ui);
        ui.log("Java: " + javaExe);
        Map<String, Object> fabric = Json.map(Json.parse(Downloader.text(FABRIC_PROFILE_URL)));
        Libs libs = resolveLibraries(vanilla, fabric, ui);
        String indexId = downloadAssets(vanilla, ui);
        installMods(ui);
        List<String> command = buildCommand(javaExe, name, vanilla, fabric, libs.classpath(), libs.nativesDir(), indexId);
        ui.log("Запускаю игру (ник " + name + ")...");
        ui.progress(1, "Игра запущена");
        Path logs = gameDir.resolve("logs");
        Files.createDirectories(logs);
        return new ProcessBuilder(command)
                .directory(gameDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(logs.resolve("launcher-console.log").toFile())
                .start();
    }

    private Map<String, Object> fetchVanilla() throws Exception {
        Map<String, Object> manifest = Json.map(Json.parse(Downloader.text(MANIFEST_URL)));
        String url = null;
        for (Object o : Json.list(manifest.get("versions"))) {
            Map<String, Object> version = Json.map(o);
            if (MC.equals(Json.getStr(version, "id", ""))) {
                url = Json.getStr(version, "url", null);
                break;
            }
        }
        if (url == null) throw new IllegalStateException("Minecraft " + MC + " not found in the Mojang manifest");
        return Json.map(Json.parse(Downloader.text(url)));
    }

    // ------------------------------------------------------------------ java

    private String ensureJava(int required, Ui ui) throws Exception {
        String exe = isWindows() ? "java.exe" : "java";
        Path bundled = base.resolve("runtime/bin/" + exe);
        if (Files.isExecutable(bundled)) return bundled.toString();
        String home = System.getenv("JAVA_HOME");
        if (home != null && !home.isBlank()) {
            Path candidate = Path.of(home, "bin", exe);
            if (javaMajor(candidate.toString()) >= required) return candidate.toString();
        }
        if (javaMajor("java") >= required) return "java";
        String os = switch (osKey()) {
            case "windows" -> "windows";
            case "osx" -> "mac";
            default -> "linux";
        };
        String arch = "aarch64".equals(archKey()) ? "aarch64" : "x64";
        String url = "https://api.adoptium.net/v3/binary/latest/" + required + "/ga/" + os + "/" + arch
                + "/jre/hotspot/normal/eclipse";
        ui.log("Скачиваю Java " + required + " (один раз, дальше будет своя копия)...");
        Path pkg = base.resolve(".runtime-download");
        Downloader.download(url, pkg);
        Path tmp = base.resolve(".runtime-tmp");
        deleteRecursively(tmp);
        Files.createDirectories(tmp);
        byte[] magic = Files.readAllBytes(pkg);
        if (magic.length > 2 && magic[0] == 'P' && magic[1] == 'K') Downloader.unzip(pkg, tmp);
        else Downloader.untarGz(pkg, tmp);
        Path homeDir = null;
        try (var walk = Files.walk(tmp, 4)) {
            homeDir = walk.filter(p -> p.getFileName().toString().equals(exe))
                    .map(p -> p.getParent().getParent()).findFirst().orElse(null);
        }
        if (homeDir == null) throw new IllegalStateException("Java archive did not contain bin/" + exe);
        Path runtime = base.resolve("runtime");
        deleteRecursively(runtime);
        Files.move(homeDir, runtime);
        makeExecutable(runtime);
        Files.deleteIfExists(pkg);
        deleteRecursively(tmp);
        return bundled.toString();
    }

    private static int javaMajor(String exe) {
        try {
            Process p = new ProcessBuilder(exe, "-version").redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            p.waitFor();
            Matcher m = Pattern.compile("version \"?(\\d+)").matcher(out);
            return m.find() ? Integer.parseInt(m.group(1)) : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private static void makeExecutable(Path root) {
        try (var walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile).forEach(p -> {
                try {
                    String name = p.getFileName().toString();
                    if (p.getParent() != null && p.getParent().getFileName().toString().equals("bin")
                            || name.endsWith(".so") || name.endsWith(".dylib") || name.endsWith(".dll")) {
                        var perms = new java.util.HashSet<>(Files.getPosixFilePermissions(p));
                        perms.add(java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE);
                        perms.add(java.nio.file.attribute.PosixFilePermission.GROUP_EXECUTE);
                        perms.add(java.nio.file.attribute.PosixFilePermission.OTHERS_EXECUTE);
                        Files.setPosixFilePermissions(p, perms);
                    }
                } catch (Exception ignored) {
                    // not a posix filesystem (Windows): nothing to do
                }
            });
        } catch (Exception ignored) {
            // same as above
        }
    }

    // ------------------------------------------------------------- libraries

    private record Libs(List<Path> classpath, Path nativesDir) { }

    private Libs resolveLibraries(Map<String, Object> vanilla, Map<String, Object> fabric, Ui ui) throws Exception {
        Path libraries = gameDir.resolve("libraries");
        Path nativesDir = gameDir.resolve("versions/" + MC + "/natives");
        Files.createDirectories(nativesDir);
        List<Object> all = new ArrayList<>();
        all.addAll(Json.list(fabric.get("libraries")));
        all.addAll(Json.list(vanilla.get("libraries")));
        List<Path> classpath = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        Path clientJar = null;
        int index = 0;
        for (Object o : all) {
            Map<String, Object> lib = Json.map(o);
            if (!rulesAllow(lib.get("rules"))) continue;
            index++;
            ui.progress(index / (double) all.size() * 0.35, "Библиотеки: " + index + "/" + all.size());
            String name = Json.getStr(lib, "name", "");
            Map<String, Object> downloads = Json.get(lib, "downloads");
            Map<String, Object> artifact = Json.get(downloads, "artifact");
            String url, path;
            if (!artifact.isEmpty() || !downloads.isEmpty()) {
                url = Json.getStr(artifact, "url", "");
                path = Json.getStr(artifact, "path", "");
                if (path.isBlank()) path = mavenPath(name, null);
            } else if (!name.isEmpty()) {
                path = mavenPath(name, null);
                String baseUrl = Json.getStr(lib, "url", CENTRAL);
                url = (baseUrl.endsWith("/") ? baseUrl : baseUrl + "/") + path;
            } else continue;
            boolean isClient = name.startsWith("com.mojang:minecraft:");
            Path dest = libraries.resolve(path);
            String sha1 = Json.getStr(artifact, "sha1", null);
            if (url != null && !url.isBlank() && (!Files.exists(dest) || !org...sha1safe(dest, sha1))) {
                ui.log("Качаю " + name);
                Downloader.download(url, dest);
            }
            if (isClient) clientJar = dest;
            if (seen.add(dest.toString()) && !dest.equals(clientJar)) classpath.add(dest);
            Map<String, Object> classifiers = Json.get(downloads, "classifiers");
            if (!classifiers.isEmpty()) {
                Map.Entry<String, Object> pick = pickNatives(classifiers);
                if (pick != null) {
                    Map<String, Object> natives = Json.map(pick.getValue());
                    String nPath = Json.getStr(natives, "path", "");
                    if (nPath.isBlank()) nPath = mavenPath(name, pick.getKey());
                    Path nDest = libraries.resolve(nPath);
                    String nSha = Json.getStr(natives, "sha1", null);
                    if (!Files.exists(nDest) || !sha1safe(nDest, nSha)) Downloader.download(Json.getStr(natives, "url", ""), nDest);
                    if (Files.exists(nDest)) Downloader.extractNatives(nDest, nativesDir);
                }
            }
        }
        if (clientJar == null) {
            Map<String, Object> client = Json.get(Json.get(vanilla, "downloads"), "client");
            clientJar = gameDir.resolve("versions/" + MC + "/" + MC + ".jar");
            String sha1 = Json.getStr(client, "sha1", null);
            if (!Files.exists(clientJar) || !sha1safe(clientJar, sha1)) {
                Downloader.download(Json.getStr(client, "url", ""), clientJar);
            }
        }
        classpath.add(clientJar);
        return new Libs(classpath, nativesDir);
    }

    private static boolean sha1safe(Path file, String sha1) {
        return Downloader.sha1Matches(file, sha1);
    }

    private static Map.Entry<String, Object> pickNatives(Map<String, Object> classifiers) {
        String osPart = nativesOs();
        List<String> wanted = List.of("natives-" + osPart + "-" + archKey(), "natives-" + osPart);
        for (String key : wanted) if (classifiers.containsKey(key)) return Map.entry(key, classifiers.get(key));
        for (Map.Entry<String, Object> e : classifiers.entrySet()) {
            if (e.getKey().startsWith("natives-" + osPart)) return e;
        }
        return null;
    }

    private static String mavenPath(String name, String classifier) {
        String[] parts = name.split(":");
        if (parts.length < 3) return "unknown/" + name;
        String group = parts[0].replace('.', '/');
        String artifact = parts[1];
        String version = parts[2];
        String suffix = classifier != null && !classifier.isBlank() ? "-" + classifier
                : parts.length > 3 ? "-" + parts[3] : "";
        return group + "/" + artifact + "/" + version + "/" + artifact + "-" + version + suffix + ".jar";
    }

    // ----------------------------------------------------------------- assets

    private String downloadAssets(Map<String, Object> vanilla, Ui ui) throws Exception {
        Map<String, Object> indexInfo = Json.get(vanilla, "assetIndex");
        String indexId = Json.getStr(indexInfo, "id", MC);
        Path indexFile = gameDir.resolve("assets/indexes/" + indexId + ".json");
        if (!Files.exists(indexFile)) Downloader.download(Json.getStr(indexInfo, "url", ""), indexFile);
        Map<String, Object> objects = Json.get(Json.map(Json.parse(Files.readString(indexFile))), "objects");
        AtomicInteger done = new AtomicInteger(0);
        int total = objects.size();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<?>> futures = new ArrayList<>();
        for (Map.Entry<String, Object> e : objects.entrySet()) {
            Map<String, Object> file = Json.map(e.getValue());
            String hash = Json.getStr(file, "hash", "");
            long size = (long) Json.num(file.get("size"), -1);
            if (hash.isBlank()) continue;
            Path dest = gameDir.resolve("assets/objects/" + hash.substring(0, 2) + "/" + hash);
            if (Files.exists(dest) && Files.size(dest) == size) {
                done.incrementAndGet();
                continue;
            }
            String url = "https://resources.download.minecraft.net/" + hash.substring(0, 2) + "/" + hash;
            futures.add(pool.submit(() -> {
                Downloader.download(url, dest);
                int n = done.incrementAndGet();
                ui.progress(0.35 + 0.55 * n / Math.max(1, total), "Ресурсы игры: " + n + "/" + total);
                return null;
            }));
        }
        for (Future<?> f : futures) f.get();
        pool.shutdown();
        ui.log("Ресурсы игры готовы: " + total + " файлов");
        return indexId;
    }

    // ------------------------------------------------------------------- mods

    private void installMods(Ui ui) throws Exception {
        Path mods = gameDir.resolve("mods");
        Files.createDirectories(mods);
        try (InputStream in = getClass().getResourceAsStream("/" + MOD_FILE)) {
            if (in != null) {
                byte[] bytes = in.readAllBytes();
                Path dest = mods.resolve(MOD_FILE);
                if (!Files.exists(dest) || Files.size(dest) != bytes.length) {
                    Files.write(dest, bytes);
                    ui.log("Мод LavaVisual установлен");
                }
            } else {
                ui.log("Внимание: jar мода не вшит в лаунчер (dev-запуск)");
            }
        }
        String apiPath = "net/fabricmc/fabric-api/fabric-api/" + FABRIC_API + "/fabric-api-" + FABRIC_API + ".jar";
        Path apiDest = mods.resolve("fabric-api-" + FABRIC_API + ".jar");
        if (!Files.exists(apiDest)) {
            ui.log("Качаю Fabric API " + FABRIC_API + "...");
            Downloader.download("https://maven.fabricmc.net/" + apiPath, apiDest);
        }
    }

    // ------------------------------------------------------------------ launch

    private List<String> buildCommand(String javaExe, String name, Map<String, Object> vanilla,
                                      Map<String, Object> fabric, List<Path> classpath,
                                      Path nativesDir, String indexId) {
        Map<String, String> vars = new HashMap<>();
        vars.put("auth_player_name", name);
        vars.put("version_name", "LavaVisual");
        vars.put("game_directory", gameDir.toString());
        vars.put("assets_root", gameDir.resolve("assets").toString());
        vars.put("game_assets", gameDir.resolve("assets").toString());
        vars.put("assets_index_name", indexId);
        vars.put("auth_uuid", offlineUuid(name));
        vars.put("auth_access_token", "0");
        vars.put("auth_xuid", "0");
        vars.put("user_type", "legacy");
        vars.put("version_type", Json.getStr(vanilla, "type", "release"));
        vars.put("natives_directory", nativesDir.toString());
        vars.put("launcher_name", "LavaVisual Launcher");
        vars.put("launcher_version", "1.0.2");
        StringBuilder joined = new StringBuilder();
        for (Path p : classpath) {
            if (joined.length() > 0) joined.append(javaClassPathSeparator());
            joined.append(p);
        }
        vars.put("classpath", joined.toString());

        List<String> jvm = new ArrayList<>(), game = new ArrayList<>();
        Set<String> seenArgs = new HashSet<>();
        collectArgs(vanilla, vars, seenArgs, jvm, game);
        collectArgs(fabric, vars, seenArgs, jvm, game);
        String main = Json.getStr(fabric, "mainClass", Json.getStr(vanilla, "mainClass", "net.minecraft.client.main.Main"));

        List<String> cmd = new ArrayList<>();
        cmd.add(javaExe);
        cmd.add("-Xmx2G");
        cmd.add("-Djava.library.path=" + nativesDir);
        cmd.addAll(jvm);
        cmd.add("-cp");
        cmd.add(joined.toString());
        cmd.add(main);
        cmd.addAll(game);
        return cmd;
    }

    private static String javaClassPathSeparator() {
        return isWindows() ? ";" : ":";
    }

    private void collectArgs(Map<String, Object> profile, Map<String, String> vars, Set<String> seen,
                             List<String> jvm, List<String> game) {
        Map<String, Object> args = Json.get(profile, "arguments");
        for (Object e : Json.list(args.get("jvm"))) appendArg(e, "jvm", vars, seen, jvm);
        for (Object e : Json.list(args.get("game"))) appendArg(e, "game", vars, seen, game);
    }

    private void appendArg(Object entry, String kind, Map<String, String> vars, Set<String> seen, List<String> out) {
        if (!seen.add(kind + ":" + entry)) return;
        if (entry instanceof String s) {
            out.add(subst(s, vars));
            return;
        }
        Map<String, Object> rule = Json.map(entry);
        if (rule.isEmpty() || !rulesAllow(rule.get("rules"))) return;
        Object value = rule.get("value");
        if (value instanceof String s) out.add(subst(s, vars));
        else for (Object v : Json.list(value)) if (v instanceof String s) out.add(subst(s, vars));
    }

    private static final Pattern VAR = Pattern.compile("\\$\\{[^}]*\\}");

    private static String subst(String s, Map<String, String> vars) {
        for (Map.Entry<String, String> e : vars.entrySet()) s = s.replace("${" + e.getKey() + "}", e.getValue());
        return VAR.matcher(s).replaceAll("");
    }

    static boolean rulesAllow(Object rulesObj) {
        List<Object> rules = Json.list(rulesObj);
        if (rules.isEmpty()) return true;
        boolean result = false;
        String os = osKey();
        Set<String> archs = archCandidates();
        String osVersion = System.getProperty("os.version", "");
        for (Object ro : rules) {
            Map<String, Object> rule = Json.map(ro);
            if (rule.containsKey("features")) continue;   // quickplay etc: not used by the launcher
            Map<String, Object> osRule = Json.get(rule, "os");
            boolean match = true;
            if (!osRule.isEmpty()) {
                String n = Json.getStr(osRule, "name", null);
                if (n != null && !n.equals(os)) match = false;
                String a = Json.getStr(osRule, "arch", null);
                if (a != null && !archs.contains(a)) match = false;
                String v = Json.getStr(osRule, "version", null);
                if (v != null && !osVersion.matches(v)) match = false;
            }
            if (match) result = "allow".equals(Json.getStr(rule, "action", "allow"));
        }
        return result;
    }

    // ------------------------------------------------------------------ utils

    static String sanitize(String name) {
        String cleaned = name == null ? "" : name.trim().replaceAll("[^A-Za-z0-9_]", "");
        if (cleaned.length() > 16) cleaned = cleaned.substring(0, 16);
        return cleaned.length() >= 3 ? cleaned : "Player";
    }

    private static String offlineUuid(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8)).toString();
    }

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    static String osKey() {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("win")) return "windows";
        if (os.contains("mac")) return "osx";
        return "linux";
    }

    private static String nativesOs() {
        return switch (osKey()) {
            case "windows" -> "windows";
            case "osx" -> "macos";
            default -> "linux";
        };
    }

    private static String archKey() {
        String arch = System.getProperty("os.arch", "").toLowerCase();
        if (arch.contains("aarch64") || arch.contains("arm64")) return "aarch64";
        return "x86_64";
    }

    private static Set<String> archCandidates() {
        String arch = System.getProperty("os.arch", "").toLowerCase();
        Set<String> out = new HashSet<>();
        out.add(arch);
        if (arch.contains("aarch64") || arch.contains("arm64")) { out.add("aarch64"); out.add("arm64"); }
        if (arch.contains("amd64") || arch.contains("x86_64")) { out.add("x86_64"); out.add("amd64"); }
        return out;
    }

    private static void deleteRecursively(Path dir) throws Exception {
        if (dir == null || !Files.exists(dir)) return;
        try (var walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (Exception ignored) { }
            });
        }
    }

    // -------------------------------------------------------------------- gui

    private static final class Window {
        private final Launcher launcher;
        private final JFrame frame = new JFrame("LavaVisual Launcher");
        private final JTextField nameField = new JTextField(16);
        private final JButton play = new JButton("Играть");
        private final JProgressBar bar = new JProgressBar(0, 100);
        private final JTextArea logArea = new JTextArea(9, 44);

        Window(Launcher launcher) {
            this.launcher = launcher;
        }

        void show() {
            Color bg = new Color(0x0E1014), panel = new Color(0x16181E), accent = new Color(0x8CCBF5), text = new Color(0xE8EAF0);
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            frame.setResizable(false);
            JPanel root = new JPanel(new BorderLayout(0, 10));
            root.setBackground(bg);
            root.setBorder(BorderFactory.createEmptyBorder(18, 18, 18, 18));

            JPanel top = new JPanel(new GridBagLayout());
            top.setBackground(bg);
            GridBagConstraints gbc = new GridBagConstraints();
            gbc.insets = new Insets(2, 4, 2, 4);
            gbc.anchor = GridBagConstraints.WEST;
            JLabel title = new JLabel("LavaVisual");
            title.setForeground(accent);
            title.setFont(new Font("SansSerif", Font.BOLD, 22));
            gbc.gridx = 0; gbc.gridy = 0; gbc.gridwidth = 2;
            top.add(title, gbc);
            JLabel sub = new JLabel("Minecraft 26.2 · Fabric · все visual-функции внутри");
            sub.setForeground(new Color(0x8B95A4));
            gbc.gridy = 1;
            top.add(sub, gbc);
            root.add(top, BorderLayout.NORTH);

            JPanel mid = new JPanel(new GridBagLayout());
            mid.setBackground(panel);
            mid.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
            gbc.gridy = 0; gbc.gridwidth = 1;
            JLabel nameLabel = new JLabel("Никнейм:");
            nameLabel.setForeground(text);
            mid.add(nameLabel, gbc);
            gbc.gridx = 1; gbc.fill = GridBagConstraints.HORIZONTAL; gbc.weightx = 1;
            nameField.setBackground(new Color(0x0B0D11));
            nameField.setForeground(text);
            nameField.setCaretColor(text);
            nameField.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(new Color(0x2A2F38)), BorderFactory.createEmptyBorder(4, 6, 4, 6)));
            mid.add(nameField, gbc);
            gbc.gridx = 2; gbc.fill = GridBagConstraints.NONE; gbc.weightx = 0;
            play.setBackground(accent);
            play.setForeground(new Color(0x0B0D11));
            play.setFont(new Font("SansSerif", Font.BOLD, 14));
            play.setFocusPainted(false);
            play.addActionListener(e -> start());
            mid.add(play, gbc);
            gbc.gridx = 0; gbc.gridy = 1; gbc.gridwidth = 3; gbc.fill = GridBagConstraints.HORIZONTAL;
            gbc.insets = new Insets(8, 4, 2, 4);
            bar.setStringPainted(true);
            bar.setBackground(new Color(0x0B0D11));
            mid.add(bar, gbc);

            logArea.setBackground(panel);
            logArea.setForeground(new Color(0xAEB6C4));
            logArea.setFont(new Font("Monospaced", Font.PLAIN, 11));
            logArea.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
            logArea.setEditable(false);
            logArea.setLineWrap(true);
            JScrollPane scroll = new JScrollPane(logArea);
            scroll.setBorder(BorderFactory.createLineBorder(new Color(0x262A33)));
            scroll.setPreferredSize(new Dimension(440, 120));

            JPanel center = new JPanel(new BorderLayout(0, 10));
            center.setBackground(bg);
            center.add(mid, BorderLayout.NORTH);
            center.add(scroll, BorderLayout.CENTER);
            root.add(center, BorderLayout.CENTER);

            JButton folder = new JButton("Папка игры");
            folder.setBackground(panel);
            folder.setForeground(text);
            folder.setFocusPainted(false);
            folder.addActionListener(e -> {
                try {
                    Files.createDirectories(launcher.gameDir);
                    if (isWindows()) new ProcessBuilder("explorer.exe", launcher.gameDir.toString()).start();
                    else if (osKey().equals("osx")) new ProcessBuilder("open", launcher.gameDir.toString()).start();
                    else new ProcessBuilder("xdg-open", launcher.gameDir.toString()).start();
                } catch (Exception ex) {
                    append("Не удалось открыть папку: " + launcher.gameDir);
                }
            });
            JPanel bottom = new JPanel(new BorderLayout());
            bottom.setBackground(bg);
            JLabel hint = new JLabel("Первый запуск качает игру (~400 МБ). Дальше — быстро.");
            hint.setForeground(new Color(0x6F7988));
            bottom.add(hint, BorderLayout.WEST);
            bottom.add(folder, BorderLayout.EAST);
            root.add(bottom, BorderLayout.PAGE_END);

            frame.setContentPane(root);
            frame.pack();
            frame.setMinimumSize(new Dimension(480, 360));
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
            loadName();
        }

        private void loadName() {
            try {
                Properties props = new Properties();
                Path file = launcher.base.resolve("launcher.properties");
                if (Files.exists(file)) {
                    try (InputStream in = Files.newInputStream(file)) { props.load(in); }
                    nameField.setText(props.getProperty("name", "Player"));
                } else {
                    nameField.setText("Player");
                }
            } catch (Exception ignored) {
                nameField.setText("Player");
            }
        }

        private void saveName(String name) {
            try {
                Properties props = new Properties();
                props.setProperty("name", name);
                try (OutputStream out = Files.newOutputStream(launcher.base.resolve("launcher.properties"))) {
                    props.store(out, "LavaVisual Launcher");
                }
            } catch (Exception ignored) {
                // settings are a nicety, never block the game for them
            }
        }

        private void append(String line) {
            SwingUtilities.invokeLater(() -> {
                logArea.append(line + "\n");
                logArea.setCaretPosition(logArea.getDocument().getLength());
            });
        }

        private void start() {
            String name = sanitize(nameField.getText());
            nameField.setText(name);
            saveName(name);
            play.setEnabled(false);
            Ui ui = new Ui() {
                public void log(String line) { append(line); }
                public void progress(double fraction, String label) {
                    SwingUtilities.invokeLater(() -> {
                        bar.setValue(fraction < 0 ? 0 : (int) Math.round(fraction * 100));
                        bar.setString(label);
                    });
                }
            };
            Thread thread = new Thread(() -> {
                try {
                    launcher.run(name, ui);
                    append("Игра запущена. Лаунчер можно закрывать.");
                } catch (Exception e) {
                    append("Ошибка: " + e.getMessage());
                } finally {
                    SwingUtilities.invokeLater(() -> play.setEnabled(true));
                }
            });
            thread.setDaemon(true);
            thread.start();
        }
    }
}
