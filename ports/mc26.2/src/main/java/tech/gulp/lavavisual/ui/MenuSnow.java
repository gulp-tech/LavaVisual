package tech.gulp.lavavisual.ui;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Snow piling up on the top edge of the menu panel. Flakes keep falling and settle
 * into a drift along the "roof"; hold the left button on the roof and roll a
 * snowball out of the drift, stack three balls and they turn into a snowman.
 * Sweep with the right button or a fast swipe of the cursor.
 *
 * Everything is stored panel-locally (x from the panel's left edge, y is height
 * above the panel's top edge), so the drift, balls and snowmen ride along when
 * the panel is dragged around.
 */
public final class MenuSnow {
    private static final double COL = 3.0;       // heightfield column width, px
    private static final double MAX_H = 36.0;    // tallest drift, px
    private static final int MAX_BALLS = 14, MAX_MEN = 5, MAX_FLAKES = 90, MAX_PARTS = 220;

    private float[] h = new float[0];
    private int width;
    private double time;
    private boolean seeded;

    private static final class Flake { double x, above, vy, r, phase; }
    private static final class Ball { double x, lift, rest, r, angle, vx, va, velX, velY; boolean grabbed, flying; }
    private static final class Man { double x, base, s, born; }
    private static final class Part { double x, above, vx, va, life, max, size; }
    private final List<Flake> flakes = new ArrayList<>();
    private final List<Ball> balls = new ArrayList<>();
    private final List<Man> men = new ArrayList<>();
    private final List<Part> parts = new ArrayList<>();

    // Pointer modes: rolling a new ball, carrying one, or sweeping snow away.
    private boolean rolling, wiping;
    private double rollX, rollTargetX, rollAbove, rollR, rollVol, rollAngle, lastRollX, lastX;
    private Ball held;
    private double grabT, grabX0, grabAbove0, prevX, prevAbove;
    private double wipeX;

    // Scripted snowman from the button, and the animated clear-all.
    private boolean building, clearing;
    private double buildT, buildX, buildBase, br1, br2, br3;

    public boolean active() { return rolling || wiping || held != null; }

    // ---------- heightfield ----------

    private void ensureWidth(int w) {
        if (w <= 0) return;
        int cols = Math.max(1, (int) Math.ceil(w / COL));
        if (h.length != cols) {
            float[] next = new float[cols];
            if (!seeded) {
                for (int i = 0; i < cols; i++) {
                    double n = (Math.sin(i * 12.9898) * 43758.5453) % 1;
                    next[i] = (float) Math.clamp(6.5 + 2.8 * Math.sin(i * 0.31 + 1.7) + 2.2 * Math.sin(i * 0.83) + Math.abs(n) * 1.5, 3, 16);
                }
                seeded = true;
            } else if (h.length > 0 && width > 0) {
                for (int i = 0; i < cols; i++) {
                    double fx = (i + 0.5) * COL / w * h.length - 0.5;
                    int i0 = (int) Math.floor(fx), i1 = Math.min(h.length - 1, i0 + 1);
                    i0 = Math.max(0, i0);
                    next[i] = h[i0] + (h[i1] - h[i0]) * (float) Math.clamp(fx - i0, 0, 1);
                }
            }
            h = next;
        }
        width = w;
        for (Ball b : balls) b.x = Math.clamp(b.x, 0, w);
        for (Man m : men) m.x = Math.clamp(m.x, 8, Math.max(8, w - 8));
    }

    private int colAt(double x) { return (int) Math.clamp(Math.floor(x / COL), 0, h.length - 1); }

    private double taper(double x) {
        double t = Math.clamp(Math.min(x, width - x) / 14.0, 0, 1);
        return t * t * (3 - 2 * t);
    }

    private double driftAt(double x) {
        if (h.length == 0 || width <= 0) return 0;
        double fx = Math.clamp(x / COL - 0.5, 0, h.length - 1);
        int i0 = (int) Math.floor(fx), i1 = Math.min(h.length - 1, i0 + 1);
        double v = h[i0] + (h[i1] - h[i0]) * (fx - i0);
        return v * taper(x);
    }

    private void deposit(double x, double amt) {
        if (h.length == 0) return;
        int c = colAt(x);
        h[c] = (float) Math.min(MAX_H, h[c] + amt);
        if (c > 0) h[c - 1] = (float) Math.min(MAX_H, h[c - 1] + amt * 0.4);
        if (c < h.length - 1) h[c + 1] = (float) Math.min(MAX_H, h[c + 1] + amt * 0.4);
    }

    private void relax() {
        for (int i = 1; i < h.length - 1; i++) {
            double d = h[i] - h[i - 1];
            if (d > 1.5) { double m = (d - 1.5) * 0.3; h[i] -= m; h[i - 1] += m; }
            d = h[i] - h[i + 1];
            if (d > 1.5) { double m = (d - 1.5) * 0.3; h[i] -= m; h[i + 1] += m; }
        }
    }

    private double supportTop(double x, double r, double centerAbove, Ball exclude) {
        double top = driftAt(x);
        for (Ball b : balls) {
            if (b.grabbed || b.flying || b == exclude) continue;
            if (Math.abs(b.x - x) < (b.r + r) * 0.62) {
                double bt = Math.max(b.lift, b.rest) + 2 * b.r;
                if (bt <= centerAbove + r + 1 && bt > top) top = bt;
            }
        }
        return top;
    }

    /** Recomputes where resting balls belong. The lift itself eases there in update: no teleports. */
    private void settle() {
        List<Ball> order = new ArrayList<>(balls);
        for (int pass = 0; pass < 2; pass++) {
            order.sort((p, q) -> Double.compare(p.rest, q.rest));
            for (Ball b : order) {
                if (b.grabbed || b.flying) continue;
                if (b.rest <= 0) b.rest = b.lift;
                double lift = driftAt(b.x);
                for (Ball o : balls) {
                    if (o == b || o.grabbed || o.flying) continue;
                    if (Math.abs(o.x - b.x) < (o.r + b.r) * 0.62) {
                        double top = o.rest + 2 * o.r;
                        if (top <= b.rest + 1.5 && top > lift) lift = top;
                    }
                }
                b.rest = lift;
            }
        }
    }

    // ---------- snowmen ----------

    private void trySnowman() {
        if (men.size() >= MAX_MEN) return;
        for (Ball b1 : balls) {
            if (b1.r < 9 || Math.abs(b1.lift - driftAt(b1.x)) > 3.5) continue;
            Ball b2 = null, b3 = null;
            for (Ball b : balls) {
                if (Math.abs(b.lift - (b1.lift + 2 * b1.r)) < 3.5 && Math.abs(b.x - b1.x) < 6 && b.r >= 6.5 && b.r < b1.r) b2 = b;
            }
            if (b2 == null) continue;
            for (Ball b : balls) {
                if (Math.abs(b.lift - (b2.lift + 2 * b2.r)) < 3.5 && Math.abs(b.x - b2.x) < 6 && b.r >= 4.2 && b.r < b2.r) b3 = b;
            }
            if (b3 == null) continue;
            Man m = new Man();
            m.x = b1.x; m.base = b1.lift; m.s = b1.r / 13.0; m.born = time;
            men.add(m);
            balls.remove(b1); balls.remove(b2); balls.remove(b3);
            poof(m.x, m.base + 30 * m.s, 12, 16 * m.s);
            return;
        }
    }

    private void breakMan(Man m) {
        men.remove(m);
        poof(m.x, m.base + 28 * m.s, 14, 15 * m.s);
        if (balls.size() <= MAX_BALLS - 3) {
            double[] rs = {13 * m.s, 9.5 * m.s, 6.5 * m.s};
            double lift = m.base;
            for (double r : rs) {
                Ball b = new Ball();
                b.x = m.x; b.r = r; b.lift = b.rest = lift;
                balls.add(b);
                lift += 2 * r - 1.2;
            }
            settle();
        } else {
            deposit(m.x, 7);
        }
    }

    /** Button: a snowman grows out of the drift where the drift is thickest. */
    public void buildSnowman() {
        if (width <= 0 || building || men.size() >= MAX_MEN) return;
        double bestX = width / 2.0, bestScore = -1e9;
        for (double cx = 30; cx < width - 30; cx += 6) {
            double score = avgDrift(cx - 12, cx + 12);
            for (Ball b : balls) if (Math.abs(b.x - cx) < 40) score -= (40 - Math.abs(b.x - cx)) * 1.5;
            for (Man mn : men) if (Math.abs(mn.x - cx) < 44) score -= (44 - Math.abs(mn.x - cx)) * 2;
            if (score > bestScore) { bestScore = score; bestX = cx; }
        }
        buildX = bestX;
        buildBase = driftAt(buildX);
        buildT = 0;
        br1 = br2 = br3 = 0;
        building = true;
        clearing = false;
    }

    private double avgDrift(double x0, double x1) {
        double sum = 0;
        int n = 0;
        for (double x = x0; x <= x1; x += 3) { sum += driftAt(x); n++; }
        return n == 0 ? 0 : sum / n;
    }

    private void stepBuild(double dt) {
        buildT += dt;
        br1 = 13 * easeOutCubic(Math.clamp(buildT / 0.5, 0, 1));
        br2 = 9.5 * easeOutCubic(Math.clamp((buildT - 0.5) / 0.35, 0, 1));
        br3 = 6.5 * easeOutCubic(Math.clamp((buildT - 0.85) / 0.3, 0, 1));
        // Growing balls pack the drift under themselves down a little.
        double[] feet = {buildX};
        for (double fx : feet) {
            int c0 = colAt(fx - br1 * 0.8), c1 = colAt(fx + br1 * 0.8);
            for (int c = c0; c <= c1; c++) h[c] = (float) Math.max(0, h[c] - dt * 16);
        }
        if (buildT >= 1.15) {
            building = false;
            if (men.size() < MAX_MEN) {
                Man m = new Man();
                m.x = buildX; m.base = buildBase; m.s = 1; m.born = time;
                men.add(m);
                poof(m.x, m.base + 30, 14, 18);
            }
        }
    }

    /** Button: every drift, ball and snowman goes away (fresh flakes keep coming). */
    public void clearSnow() {
        building = false;
        rolling = false;
        wiping = false;
        held = null;
        for (Ball b : balls) poof(b.x, b.lift + b.r, 8, b.r + 3);
        for (Man m : men) poof(m.x, m.base + 28 * m.s, 16, 15 * m.s);
        balls.clear();
        men.clear();
        clearing = true;
    }

    // ---------- pointer ----------

    /** Returns true when the press belongs to the roof snow (roll / carry / sweep). */
    public boolean press(double x, double above, int button) {
        if (width <= 0 || x < -10 || x > width + 10 || above < -8 || above > 110) return false;
        if (button == 1) {
            wiping = true;
            wipeX = x;
            if (building && Math.abs(buildX - x) < 46) building = false;
            return true;
        }
        if (button != 0) return false;
        // A snowman tapped with the left button falls apart back into balls.
        for (Man m : men) {
            if (Math.abs(x - m.x) < 9 * m.s && above >= m.base - 4 && above <= m.base + 58 * m.s) {
                breakMan(m);
                return true;
            }
        }
        for (Ball b : balls) {
            if (Math.hypot(x - b.x, above - (b.lift + b.r)) < b.r + 5) {
                held = b;
                b.grabbed = true;
                b.flying = false;
                b.velX = b.velY = 0;
                grabT = time;
                grabX0 = x;
                grabAbove0 = above;
                prevX = x;
                prevAbove = above;
                lastX = x;
                settle();
                return true;
            }
        }
        double surf = driftAt(x);
        if (above <= surf + 16 && above >= -4) {
            rolling = true;
            rollX = Math.clamp(x, 4, Math.max(4, width - 4));
            rollTargetX = rollX;
            rollAbove = above;
            rollR = 3.5;
            rollVol = 0;
            rollAngle = 0;
            lastRollX = rollX;
            lastX = x;
            return true;
        }
        return false;
    }

    public void drag(double x, double above) {
        if (rolling) {
            double nx = Math.clamp(x, 4, Math.max(4, width - 4));
            for (Ball b : balls) {
                if (!b.grabbed && !b.flying && Math.abs(b.x - nx) < (b.r + rollR) * 0.72 && rollAbove < b.lift + 2 * b.r - 2) {
                    nx = rollX + Math.signum(nx - rollX) * 0.01;
                    break;
                }
            }
            rollTargetX = nx;   // the ball itself lags behind the cursor in update, like a real roll
            rollAbove = above;
        }
        if (held != null) {
            held.angle += (x - lastX) / Math.max(held.r, 1);
            held.x = Math.clamp(x, 2, Math.max(2, width - 2));
            held.lift = Math.max(0, above - held.r);
        }
        if (wiping) wipeX = Math.clamp(x, -10, width + 10);
        lastX = x;
    }

    public void release() {
        if (rolling) {
            rolling = false;
            if (rollR >= 4.2 && balls.size() < MAX_BALLS) {
                Ball b = new Ball();
                b.x = rollX;
                b.r = rollR;
                b.angle = rollAngle;
                b.lift = b.rest = supportTop(rollX, rollR, rollAbove, null);
                balls.add(b);
                settle();
                trySnowman();
            } else {
                poof(rollX, driftAt(rollX) + rollR, 5, rollR + 2);
            }
        }
        if (held != null) {
            Ball b = held;
            held = null;
            b.grabbed = false;
            double moved = Math.hypot(b.x - grabX0, (b.lift + b.r) - grabAbove0);
            double speed = Math.hypot(b.velX, b.velY);
            if (time - grabT < 0.3 && moved < 6) {
                // A tap smashes the ball back into the drift.
                balls.remove(b);
                poof(b.x, b.lift + b.r, 12, b.r + 4);
                deposit(b.x, b.r * 0.5);
                deposit(b.x - b.r * 0.5, b.r * 0.3);
                deposit(b.x + b.r * 0.5, b.r * 0.3);
                settle();
            } else if (speed > 300) {
                // Flicked: the ball flies, bounces or splats where it lands.
                b.flying = true;
                b.vx = b.velX;
                b.va = b.velY;
                settle();
            } else {
                // Placed down: falls the last pixels under gravity instead of snapping to the surface.
                b.flying = true;
                b.vx = 0;
                b.va = 0;
                settle();
            }
        }
        wiping = false;
    }

    /** The screen is going away mid-gesture: put any carried ball down where it is. */
    public void cancel() {
        rolling = false;
        wiping = false;
        if (held != null) {
            held.grabbed = false;
            held = null;
            settle();
        }
    }

    /** Just waving the cursor over the drift brushes snow aside; faster means deeper. */
    public void hover(double x, double above, double speed, double dt) {
        if (width <= 0 || dt <= 0) return;
        double surf = driftAt(x);
        if (above < -3 || above > surf + 10) return;
        double k = Math.clamp(speed / 1300.0, 0.12, 1) * 6;
        int c0 = colAt(x - 20), c1 = colAt(x + 20);
        for (int c = c0; c <= c1; c++) {
            double dx = Math.abs((c + 0.5) * COL - x);
            double f = Math.clamp(1 - dx / 21, 0, 1);
            f = f * f * (3 - 2 * f);
            h[c] = (float) Math.max(0, h[c] * Math.exp(-k * dt * f));
        }
        if (Math.random() < dt * 20) spawnPart(x + (Math.random() - 0.5) * 20, surf + 2, (Math.random() - 0.5) * 34, 10 + Math.random() * 16, 0.4, 1.3);
    }

    // ---------- simulation ----------

    public void update(double dt, int panelW) {
        if (panelW <= 0) return;
        dt = Math.clamp(dt, 0, 0.05);
        ensureWidth(panelW);
        if (width <= 0 || dt <= 0) return;
        time += dt;

        // Fresh flakes drift in from above the roof.
        if (flakes.size() < 80) {
            for (int i = 0; i < 2 && flakes.size() < MAX_FLAKES; i++) {
                Flake f = new Flake();
                f.x = -14 + Math.random() * (width + 28);
                f.above = 66 + Math.random() * 26;
                f.vy = 15 + Math.random() * 18;
                f.r = 0.8 + Math.random() * 0.9;
                f.phase = Math.random() * 6.28;
                flakes.add(f);
            }
        }
        double wind = Math.sin(time * 0.21) * 6 + Math.sin(time * 0.071) * 4;
        for (Iterator<Flake> it = flakes.iterator(); it.hasNext(); ) {
            Flake f = it.next();
            f.above -= f.vy * dt;
            f.x += (Math.sin(time * 1.4 + f.phase) * 5 + wind) * dt;
            f.x = Math.clamp(f.x, -26, width + 26);
            boolean landed = f.above <= driftAt(f.x);
            if (!landed) {
                for (Ball b : balls) {
                    if (!b.grabbed && Math.abs(f.x - b.x) < b.r && f.above <= b.lift + 2 * b.r && f.above > b.lift + b.r) { landed = true; break; }
                }
            }
            if (landed) {
                deposit(f.x, 0.55);
                it.remove();
            }
        }

        if (held != null) {
            double nvx = (held.x - prevX) / dt, nvy = ((held.lift + held.r) - prevAbove) / dt;
            held.velX = held.velX * 0.65 + nvx * 0.35;
            held.velY = held.velY * 0.65 + nvy * 0.35;
            prevX = held.x;
            prevAbove = held.lift + held.r;
        }
        if (rolling) {
            rollX += (rollTargetX - rollX) * (1 - Math.exp(-dt * 16));
            if (Math.abs(rollTargetX - rollX) < 0.05) rollX = rollTargetX;
        }
        updateFlying(dt);
        settle();
        boolean settled = false;
        for (Ball b : balls) {
            if (b.grabbed || b.flying) continue;
            double before = b.lift;
            b.lift += (b.rest - b.lift) * Math.min(1, dt * 15);
            if (Math.abs(b.rest - b.lift) < 0.05) b.lift = b.rest;
            if (Math.abs(b.lift - before) > 0.001) settled = true;
        }
        if (settled) trySnowman();
        if (rolling) eatDrift(dt);
        if (wiping) applyWipe(dt);
        if (clearing) {
            double worst = 0;
            for (int i = 0; i < h.length; i++) { h[i] *= Math.exp(-5 * dt); worst = Math.max(worst, h[i]); }
            if (worst < 0.1) { java.util.Arrays.fill(h, 0); clearing = false; }
        }
        if (building) stepBuild(dt);
        relax();
        relax();

        for (Iterator<Part> it = parts.iterator(); it.hasNext(); ) {
            Part p = it.next();
            p.life -= dt;
            if (p.life <= 0) { it.remove(); continue; }
            p.va -= 30 * dt;
            p.x += p.vx * dt;
            p.above += p.va * dt;
            double surf = driftAt(p.x);
            if (p.above < surf) { p.above = surf; p.va *= -0.25; p.vx *= 0.6; }
        }
    }

    /** Thrown balls: gravity, a bounce or two, splat on a hard landing, gone off the edges. */
    private void updateFlying(double dt) {
        boolean landed = false;
        for (Iterator<Ball> it = balls.iterator(); it.hasNext(); ) {
            Ball b = it.next();
            if (!b.flying) continue;
            b.va -= 950 * dt;
            b.x += b.vx * dt;
            b.lift += b.va * dt;
            b.angle += b.vx / Math.max(b.r, 1) * dt;
            double surf = supportTop(b.x, b.r, b.lift + b.r, b);
            if (b.lift <= surf && b.va < 0) {
                if (Math.abs(b.va) > 620) {
                    poof(b.x, b.lift + b.r, 12, b.r + 4);
                    deposit(b.x, b.r * 0.5);
                    it.remove();
                    landed = true;
                    continue;
                }
                b.lift = surf;
                if (Math.abs(b.va) > 200) {
                    b.va *= -0.35;
                    b.vx *= 0.55;
                    poof(b.x, surf + 2, 4, b.r);
                } else {
                    b.flying = false;
                    landed = true;
                }
            }
            if (b.lift < -170 || b.x < -70 || b.x > width + 70) it.remove();
        }
        if (landed) { settle(); trySnowman(); }
    }

    private void eatDrift(double dt) {
        double moved = Math.abs(rollX - lastRollX);
        int c0 = colAt(rollX - rollR - 2), c1 = colAt(rollX + rollR + 2);
        for (int c = c0; c <= c1; c++) {
            double dx = Math.abs((c + 0.5) * COL - rollX);
            if (dx > rollR + 2) continue;
            double f = Math.clamp(1 - dx / (rollR + 2), 0.12, 1);
            double take = Math.min(h[c], Math.max(moved * 0.85, dt * 14) * f);
            if (take <= 0) continue;
            h[c] -= (float) take;
            rollVol += take * COL;
        }
        rollR = Math.min(15.5, Math.sqrt(12.25 + rollVol * 0.012));
        rollAngle += (rollX - lastRollX) / Math.max(rollR, 1);
        lastRollX = rollX;
    }

    private void applyWipe(double dt) {
        int c0 = colAt(wipeX - 30), c1 = colAt(wipeX + 30);
        for (int c = c0; c <= c1; c++) {
            double dx = Math.abs((c + 0.5) * COL - wipeX);
            double f = Math.clamp(1 - dx / 30, 0, 1);
            f = f * f * (3 - 2 * f);
            h[c] = (float) Math.max(0, h[c] * (1 - Math.min(1, dt * 7 * f)));
        }
        if (parts.size() < MAX_PARTS && Math.random() < 0.6) {
            spawnPart(wipeX + (Math.random() - 0.5) * 22, driftAt(wipeX) + 2 + Math.random() * 5,
                    (Math.random() - 0.5) * 46, 14 + Math.random() * 22, 0.4 + Math.random() * 0.25, 1.6);
        }
        boolean changed = false;
        for (Iterator<Ball> it = balls.iterator(); it.hasNext(); ) {
            Ball b = it.next();
            if (!b.grabbed && Math.abs(b.x - wipeX) < 30 + b.r * 0.6) {
                poof(b.x, b.lift + b.r, 8, b.r + 3);
                it.remove();
                changed = true;
            }
        }
        for (Iterator<Man> it = men.iterator(); it.hasNext(); ) {
            Man m = it.next();
            if (Math.abs(m.x - wipeX) < 30 + 10 * m.s) {
                poof(m.x, m.base + 28 * m.s, 16, 15 * m.s);
                it.remove();
                changed = true;
            }
        }
        if (changed) settle();
    }

    private void spawnPart(double x, double above, double vx, double va, double life, double size) {
        if (parts.size() >= MAX_PARTS) return;
        Part p = new Part();
        p.x = x; p.above = above; p.vx = vx; p.va = va;
        p.life = p.max = life; p.size = size;
        parts.add(p);
    }

    private void poof(double x, double above, int n, double spread) {
        for (int i = 0; i < n; i++) {
            double a = Math.random() * Math.PI * 2, sp = 8 + Math.random() * spread;
            spawnPart(x + (Math.random() - 0.5) * spread, above + (Math.random() - 0.5) * spread,
                    Math.cos(a) * sp, Math.abs(Math.sin(a)) * sp * 0.7 + 6, 0.45 + Math.random() * 0.45, 1 + Math.random() * 1.3);
        }
    }

    // ---------- drawing ----------

    public void draw(GuiGraphicsExtractor g, int left, int top, double alpha) {
        if (width <= 0 || h.length == 0 || alpha <= 0.01) return;
        double a = Math.clamp(alpha, 0, 1);

        for (Flake f : flakes) {
            UiDraw.circle(g, left + f.x, top - f.above, f.r, UiDraw.alpha(0xFFFFFF, 0.7 * a));
        }

        // The drift: vertically shaded body (white top, bluish foot) under two rows of soft lumps.
        int bodyTop = UiDraw.alpha(0xFFFFFF, 0.98 * a), bodyBot = UiDraw.alpha(0xB7CBE6, 0.96 * a);
        for (int i = 0; i < h.length; i++) {
            double hh = (driftAt((i - 0.5) * COL) + 2 * driftAt((i + 0.5) * COL) + driftAt((i + 1.5) * COL)) * 0.25;
            if (hh < 0.4) continue;
            int x0 = left + (int) Math.round(i * COL), x1 = left + (int) Math.round((i + 1) * COL);
            int ySurf = top - (int) Math.round(hh);
            g.fillGradient(x0, ySurf, x1, top + 2, bodyTop, bodyBot);
        }
        for (double x = 1; x < width; x += 3.4) {
            double hh = (driftAt(x - COL) + 2 * driftAt(x) + driftAt(x + COL)) * 0.25;
            if (hh < 0.9) continue;
            UiDraw.circle(g, left + x, top - hh + 0.7, 3.0, UiDraw.alpha(0xFFFFFF, 0.5 * a));
        }
        for (double x = 2.4; x < width; x += 2.3) {
            double hh = (driftAt(x - COL) + 2 * driftAt(x) + driftAt(x + COL)) * 0.25;
            if (hh < 1.2) continue;
            UiDraw.circle(g, left + x, top - hh + 0.2, 1.5, UiDraw.alpha(0xFFFFFF, 0.75 * a));
        }
        // Soft shadow where the drift meets the glass below.
        g.fillGradient(left, top + 1, left + width, top + 9, UiDraw.alpha(0x0D1622, 0.22 * a), 0x00000000);

        // Occasional glints in the snow.
        long bucket = (long) Math.floor(time * 1.6);
        for (int i = 2; i < h.length - 2; i += 9) {
            double hh = driftAt((i + 0.5) * COL);
            if (hh < 2.5) continue;
            double tw = Math.sin(time * 2.3 + i * 1.71);
            double hash = Math.abs((Math.sin(i * 12.9898 + bucket * 78.233) * 43758.5453) % 1);
            if (tw > 0.9 && hash > 0.72) {
                int cx = left + (int) ((i + 0.5) * COL), sy = top - (int) Math.round(hh) + 1;
                double al = a * (tw - 0.9) * 7;
                g.fill(cx - 2, sy, cx + 3, sy + 1, UiDraw.alpha(0xFFFFFF, al));
                g.fill(cx, sy - 2, cx + 1, sy + 3, UiDraw.alpha(0xFFFFFF, al));
            }
        }

        for (Ball b : balls) {
            if (!b.grabbed) drawBall(g, left + b.x, top - (b.lift + b.r), b.r, b.angle, a, true);
        }
        if (building) {
            double base = buildBase;
            if (br1 > 0.5) drawBall(g, left + buildX, top - (base + br1), br1, 0, a, false);
            if (br2 > 0.5) drawBall(g, left + buildX, top - (base + 2 * br1 + br2 - 1), br2, 0, a, false);
            if (br3 > 0.5) drawBall(g, left + buildX, top - (base + 2 * br1 + 2 * br2 + br3 - 2), br3, 0, a, false);
        }
        if (rolling) {
            double lift = supportTop(rollX, rollR, rollAbove, null);
            drawBall(g, left + rollX, top - (lift + rollR), rollR, rollAngle, a, true);
        }
        if (held != null) {
            drawBall(g, left + held.x, top - held.lift - held.r, held.r, held.angle, a, true);
        }
        for (Man m : men) drawMan(g, left, top, m, a);

        for (Part p : parts) {
            UiDraw.circle(g, left + p.x, top - p.above, p.size, UiDraw.alpha(0xFFFFFF, a * Math.clamp(p.life / p.max, 0, 1)));
        }
    }

    private void drawBall(GuiGraphicsExtractor g, double cx, double cy, double r, double angle, double a, boolean dots) {
        if (r < 0.4) return;
        UiDraw.circle(g, cx, cy, r * 1.18, UiDraw.alpha(0xFFFFFF, 0.16 * a));
        UiDraw.circle(g, cx, cy + r * 0.16, r * 0.98, UiDraw.alpha(0xB9CBE4, 0.5 * a));
        UiDraw.circle(g, cx, cy, r, UiDraw.alpha(0xF4F8FF, 0.98 * a));
        UiDraw.circle(g, cx - r * 0.34, cy - r * 0.38, r * 0.34, UiDraw.alpha(0xFFFFFF, 0.55 * a));
        if (dots) {
            for (int k = 0; k < 2; k++) {
                double ang = angle + k * Math.PI;
                UiDraw.circle(g, cx + Math.cos(ang) * r * 0.55, cy + Math.sin(ang) * r * 0.55, Math.max(0.5, r * 0.13), UiDraw.alpha(0xC9D8EC, 0.8 * a));
            }
        }
    }

    private void drawMan(GuiGraphicsExtractor g, int left, int top, Man m, double a) {
        double t = time - m.born;
        double pop = t < 0.45 ? 0.72 + 0.28 * easeOutBack(Math.clamp(t / 0.45, 0, 1)) : 1;
        double s = m.s * pop;
        double x = left + m.x;
        double baseY = top - m.base;
        double midY = baseY - 34.7 * s, headY = baseY - 49.9 * s;

        drawBall(g, x, baseY - 13 * s, 13 * s, 0, a, false);
        drawBall(g, x, midY, 9.5 * s, 0, a, false);
        drawBall(g, x, headY, 6.5 * s, 0, a, false);

        // Twig arms, dotted lines with a little fork at the end.
        int arm = UiDraw.alpha(0x7A5230, a);
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 1; i <= 4; i++) {
                double tt = i * 0.25;
                UiDraw.circle(g, x + side * (8 + 9 * tt) * s, midY + (1 - 6 * tt) * s, Math.max(0.5, s), arm);
            }
            UiDraw.circle(g, x + side * 17.5 * s, midY - 7.5 * s, Math.max(0.5, s), arm);
            UiDraw.circle(g, x + side * 18.5 * s, midY - 5 * s, Math.max(0.5, s), arm);
        }

        // Coat buttons.
        int dark = UiDraw.alpha(0x232830, 0.9 * a);
        UiDraw.circle(g, x, midY - 2.5 * s, Math.max(0.5, 1.1 * s), dark);
        UiDraw.circle(g, x, midY + 3 * s, Math.max(0.5, 1.1 * s), dark);

        // Scarf around the neck, tail hanging on one side.
        int red = UiDraw.alpha(0xE5484D, a);
        double neckY = baseY - 43.5 * s;
        UiDraw.round(g, (int) (x - 8.5 * s), (int) neckY, Math.max(2, (int) (17 * s)), Math.max(2, (int) (4 * s)), Math.max(1, (int) (2 * s)), red);
        UiDraw.round(g, (int) (x + 4 * s), (int) (neckY + 3 * s), Math.max(1, (int) (4 * s)), Math.max(3, (int) (9 * s)), Math.max(1, (int) (2 * s)), red);

        // Face: eyes, smile, carrot nose.
        UiDraw.circle(g, x - 2.3 * s, headY - 1.2 * s, Math.max(0.5, 0.95 * s), dark);
        UiDraw.circle(g, x + 2.3 * s, headY - 1.2 * s, Math.max(0.5, 0.95 * s), dark);
        UiDraw.circle(g, x - 2.6 * s, headY + 2.6 * s, Math.max(0.4, 0.7 * s), dark);
        UiDraw.circle(g, x, headY + 3.4 * s, Math.max(0.4, 0.7 * s), dark);
        UiDraw.circle(g, x + 2.6 * s, headY + 2.6 * s, Math.max(0.4, 0.7 * s), dark);
        int carrot = UiDraw.alpha(0xF08A24, a);
        UiDraw.circle(g, x, headY + 0.6 * s, Math.max(0.5, 1.7 * s), carrot);
        UiDraw.circle(g, x, headY + 2.3 * s, Math.max(0.4, 1.25 * s), carrot);
        UiDraw.circle(g, x, headY + 3.8 * s, Math.max(0.3, 0.8 * s), carrot);

        // Little top hat with a red band.
        int hat = UiDraw.alpha(0x1E222B, a);
        double brimY = headY - 6.5 * s;
        UiDraw.round(g, (int) (x - 5 * s), (int) (brimY - 9 * s), Math.max(2, (int) (10 * s)), Math.max(3, (int) (8 * s)), Math.max(1, (int) (1.5 * s)), hat);
        UiDraw.round(g, (int) (x - 5 * s), (int) (brimY - 3 * s), Math.max(2, (int) (10 * s)), Math.max(1, (int) (2 * s)), 1, red);
        UiDraw.round(g, (int) (x - 8 * s), (int) (brimY - 1.8 * s), Math.max(3, (int) (16 * s)), Math.max(1, (int) (2.2 * s)), 1, hat);
    }

    private static double easeOutCubic(double t) { double u = 1 - t; return 1 - u * u * u; }

    private static double easeOutBack(double t) {
        double c1 = 1.70158, c3 = c1 + 1, u = t - 1;
        return 1 + c3 * u * u * u + c1 * u * u;
    }
}
