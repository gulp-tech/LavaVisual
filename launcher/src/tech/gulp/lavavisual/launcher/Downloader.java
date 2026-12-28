package tech.gulp.lavavisual.launcher;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

// Downloads with one retry and a .part file, so a dropped connection never
// leaves a half-written jar behind. Zip and tar.gz unpacking for the JRE
// bundle and for native libraries.
final class Downloader {
    private Downloader() { }

    interface Progress {
        void tick(long totalBytes);
    }

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(30))
            .build();

    static String text(String url) throws IOException, InterruptedException {
        HttpRequest request = request(url);
        HttpResponse<String> response = HTTP.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        check(response.statusCode(), url);
        return response.body();
    }

    static void download(String url, Path dest) throws IOException, InterruptedException {
        download(url, dest, null);
    }

    static void download(String url, Path dest, Progress progress) throws IOException, InterruptedException {
        Files.createDirectories(dest.toAbsolutePath().getParent());
        Path part = dest.resolveSibling(dest.getFileName() + ".part");
        IOException failure = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                HttpRequest request = request(url);
                HttpResponse<InputStream> response = HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream());
                check(response.statusCode(), url);
                long total = 0;
                try (InputStream in = new BufferedInputStream(response.body());
                     OutputStream out = Files.newOutputStream(part)) {
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    while ((read = in.read(buffer)) >= 0) {
                        out.write(buffer, 0, read);
                        total += read;
                        if (progress != null) progress.tick(total);
                    }
                }
                Files.move(part, dest, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (IOException e) {
                failure = e;
            }
        }
        throw failure;
    }

    private static HttpRequest request(String url) {
        return HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", "LavaVisual-Launcher/1.0.2")
                .timeout(Duration.ofMinutes(15))
                .GET()
                .build();
    }

    private static void check(int status, String url) throws IOException {
        if (status < 200 || status >= 300) throw new IOException("HTTP " + status + " for " + url);
    }

    static boolean sha1Matches(Path file, String expectedHex) {
        if (expectedHex == null || expectedHex.isBlank()) return true;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) >= 0) digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(expectedHex);
        } catch (Exception e) {
            return false;
        }
    }

    static void unzip(Path zip, Path outDir) throws IOException {
        Files.createDirectories(outDir);
        try (ZipInputStream in = new ZipInputStream(new BufferedInputStream(Files.newInputStream(zip)))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                Path dest = safe(outDir, entry.getName());
                if (entry.isDirectory()) Files.createDirectories(dest);
                else {
                    Files.createDirectories(dest.getParent());
                    Files.copy(in, dest, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    static void extractNatives(Path jar, Path outDir) throws IOException {
        Files.createDirectories(outDir);
        try (ZipInputStream in = new ZipInputStream(new BufferedInputStream(Files.newInputStream(jar)))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                String name = entry.getName();
                if (entry.isDirectory() || name.endsWith(".sha1") || name.endsWith(".md5") || name.contains("/")) continue;
                Files.copy(in, outDir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    static void untarGz(Path tarGz, Path outDir) throws IOException {
        Files.createDirectories(outDir);
        byte[] header = new byte[512];
        String pendingName = null;   // set by a GNU long-name or pax path record before the real entry
        try (InputStream raw = new BufferedInputStream(Files.newInputStream(tarGz));
             InputStream in = new GZIPInputStream(raw)) {
            while (true) {
                if (readFully(in, header) < 512) return;
                if (isZero(header)) return;
                long size = tarSize(header);
                char type = (char) header[156];
                if (type == 'L' || type == 'x') {
                    // The content is the next entry's name (GNU longname) or key=value records (pax).
                    byte[] content = in.readNBytes((int) size);
                    skipN(in, (size + 511) / 512 * 512 - size);
                    pendingName = type == 'L' ? cString(content, 0, content.length) : paxPath(content);
                    continue;
                }
                String name = pendingName != null ? pendingName : tarName(header);
                pendingName = null;
                Path dest = safe(outDir, name);
                long padded = (size + 511) / 512 * 512;
                if (type == '5' || name.endsWith("/") || name.endsWith("\\")) {
                    Files.createDirectories(dest);
                    skipN(in, padded);
                } else {
                    Files.createDirectories(dest.getParent());
                    copyN(in, dest, size);
                    skipN(in, padded - size);
                }
            }
        }
    }

    private static String tarName(byte[] header) {
        String name = cString(header, 0, 100);
        String prefix = cString(header, 345, 155);
        return prefix.isEmpty() ? name : prefix + "/" + name;
    }

    private static String paxPath(byte[] content) {
        String text = new String(content, StandardCharsets.UTF_8);
        for (String record : text.split("\n")) {
            int eq = record.indexOf(" path=");
            if (eq >= 0) return record.substring(eq + 6).trim();
        }
        return null;
    }

    private static String cString(byte[] data, int offset, int length) {
        int end = offset;
        while (end < offset + length && data[end] != 0) end++;
        return new String(data, offset, end - offset, StandardCharsets.UTF_8);
    }

    private static long tarSize(byte[] header) {
        String octal = cString(header, 124, 12).trim();
        if (octal.isEmpty()) return 0;
        try {
            return Long.parseLong(octal, 8);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static boolean isZero(byte[] header) {
        for (byte b : header) if (b != 0) return false;
        return true;
    }

    private static int readFully(InputStream in, byte[] buffer) throws IOException {
        int total = 0, read;
        while (total < buffer.length && (read = in.read(buffer, total, buffer.length - total)) >= 0) total += read;
        return total;
    }

    private static void copyN(InputStream in, Path dest, long size) throws IOException {
        try (OutputStream out = Files.newOutputStream(dest)) {
            byte[] buffer = new byte[8192];
            long left = size;
            while (left > 0) {
                int read = in.read(buffer, 0, (int) Math.min(buffer.length, left));
                if (read < 0) return;
                out.write(buffer, 0, read);
                left -= read;
            }
        }
    }

    private static void skipN(InputStream in, long count) throws IOException {
        long left = count;
        while (left > 0) {
            long skipped = in.skip(left);
            if (skipped <= 0) {
                if (in.read() < 0) return;
                skipped = 1;
            }
            left -= skipped;
        }
    }

    private static Path safe(Path outDir, String name) throws IOException {
        Path dest = outDir.resolve(name).normalize();
        if (!dest.startsWith(outDir.normalize())) throw new IOException("unsafe path in archive: " + name);
        return dest;
    }
}
