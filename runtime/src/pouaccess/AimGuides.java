package pouaccess;

import android.graphics.RectF;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Aiming games (shots chosen from a list of targets) and tilt games (sound cues; the player tilts the
 * phone). See notes/aim-tilt-games.md for the fields.
 */
final class AimGuides {
    private AimGuides() {}

    static void registerAll() {
        Games.add(7, new PouPopper());
        Games.add(29, new StarPopper());
        Games.add(26, new Hoops());
        Games.add(2, new SkyJump());
        Games.add(3, new FreeFall());
        Games.add(27, new Tumble());
    }

    static final float F = 2.25f;

    static float g() { return Ref.sf("me.pou.app.view.AppView", "q", 2.4f); }

    // ---------------------------------------------------------------------------------------------
    // 7 Pou Popper (zm2): square grid n1 l41[] (W0 rows x X0 cols, b0 occupied, X colour). Ball o1,
    // next p1. Local units: column pitch Z0, row pitch a1, grid g1 high, launcher (r1, s1), wall
    // limits t1/u1. Screen = (b1 + i1 * x, d1 + i1 * y). N0 == 0 idle.
    // Shots are simulated like the game to list where each angle lands.
    // ---------------------------------------------------------------------------------------------
    static final class PouPopper extends Guide {
        private int lastBall = -2, lastNext = -2, lastState = -1;

        @Override String hint() {
            return "Shoot Pous to make groups of 3 or more of the same colour. The list shows every place your Pou can land, "
                    + "best first, with how many would pop. Double tap one to shoot there. The current and next colour are spoken after each shot.";
        }
        @Override boolean direct() { return false; }
        @Override void reset(Object g) { lastBall = -2; lastNext = -2; lastState = -1; }

        @Override void frame(Object g) {
            int state = Ref.i(g, "N0", 0);
            int ball = Ref.i(Ref.get(g, "o1"), "X", -1);
            int next = Ref.i(Ref.get(g, "p1"), "X", -1);
            if (state == 0 && ball >= 0 && (lastState != 0 || ball != lastBall || next != lastNext)) {
                lastBall = ball;
                lastNext = next;
                int[] pal = GridGuides.palette(g);
                say("Shooting " + GridGuides.colour(pal, ball) + ", next " + GridGuides.colour(pal, next));
            }
            lastState = state;
        }

        static final class Landing { int row, col, pops, group, colour; float angle; int count; float angleSum; }

        @Override void items(Object g, Screens s) {
            if (Ref.i(g, "N0", 0) != 0) return;
            Object[] cells = ActionGuides.arr(g, "n1");
            int rows = Ref.i(g, "W0", 9), cols = Ref.i(g, "X0", 8);
            if (cells.length < rows * cols) return;
            float colW = Ref.f(g, "Z0", 135), rowH = Ref.f(g, "a1", 121.5f), gridH = Ref.f(g, "g1", rows * rowH);
            float lx = Ref.f(g, "r1", 540), ly = Ref.f(g, "s1", gridH + rowH / 2);
            float wl = Ref.f(g, "t1", colW / 2), wr = Ref.f(g, "u1", cols * colW - colW / 2);
            float sx0 = Ref.f(g, "b1", 0), scale = Ref.f(g, "i1", 1), sy0 = Ref.f(g, "d1", 0);
            int[] grid = new int[rows * cols];
            for (int i = 0; i < grid.length; i++) grid[i] = Ref.b(cells[i], "b0") ? Ref.i(cells[i], "X", 0) : -1;
            int ball = Ref.i(Ref.get(g, "o1"), "X", -1);
            Map<Integer, Landing> spots = new LinkedHashMap<>();
            for (float deg = -170; deg <= -10; deg += 0.5f) {
                double a = Math.toRadians(deg);
                int slot = simulate(grid, rows, cols, colW, rowH, gridH, lx, ly, wl, wr, (float) Math.cos(a) * 22.5f, (float) Math.sin(a) * 22.5f);
                if (slot < 0) continue;
                Landing l = spots.get(slot);
                if (l == null) { l = new Landing(); l.row = slot / cols; l.col = slot % cols; spots.put(slot, l); }
                l.count++;
                l.angleSum += deg;
            }
            List<Landing> list = new ArrayList<>(spots.values());
            for (Landing l : list) {
                l.angle = l.angleSum / l.count;
                int[] tmp = grid.clone();
                tmp[l.row * cols + l.col] = ball;
                l.group = GridGuides.MatchTap.groups(tmp, rows, cols)[l.row * cols + l.col];
                l.pops = l.group >= 3 ? l.group : 0;
            }
            Collections.sort(list, (x, y) -> y.pops != x.pops ? y.pops - x.pops : (y.group != x.group ? y.group - x.group : x.row - y.row));
            int[] pal = GridGuides.palette(g);
            String colour = GridGuides.colour(pal, ball);
            s.info("ball", "Shooting " + colour + ", next " + GridGuides.colour(pal, Ref.i(Ref.get(g, "p1"), "X", -1)),
                    Guide.rect(0, Math.min(height(g) - 100, sy0 + scale * (gridH + rowH * 0.2f)), width(g) / 2, 80));
            int n = 0;
            for (Landing l : list) {
                final float deg = l.angle;
                String prefix = l.pops > 0 ? "Pops " + l.pops + ", " : (l.group == 2 ? "group of 2, " : "");
                String label = prefix + "row " + (l.row + 1) + ", column " + (l.col + 1)
                        + (Math.abs(deg + 90) > 55 ? ", off the wall" : "");
                RectF r = Guide.rect(sx0 + scale * l.col * colW, sy0 + scale * l.row * rowH, scale * colW, scale * rowH);
                s.actionButton("shot" + l.row + "_" + l.col, label, r, () -> {
                    double a = Math.toRadians(deg);
                    float d = 280;
                    float px = lx + d * (float) Math.cos(a), py = ly + d * (float) Math.sin(a);
                    px = clamp(px, 2, cols * colW - 2);
                    Touch.press(s.view(), sx0 + scale * px, sy0 + scale * py, 70);
                });
                if (++n >= 30) break;
            }
        }

        /** Where a shot with velocity (vx, vy) per frame lands, as a cell index, or -1. */
        static int simulate(int[] grid, int rows, int cols, float colW, float rowH, float gridH, float x, float y,
                            float wl, float wr, float vx, float vy) {
            float half = colW / 2;
            for (int step = 0; step < 400; step++) {
                x += vx;
                y += vy;
                if (x < wl) { x = 2 * wl - x; vx = -vx; }
                if (x > wr) { x = 2 * wr - x; vx = -vx; }
                float top = y - half;
                int col = Math.max(0, Math.min(cols - 1, (int) (x / colW)));
                if (top < 0) return grid[col] < 0 ? col : -1;
                if (top >= gridH) continue;
                int row = (int) (top / rowH);
                for (int c = col - 1; c <= col + 1; c++) {
                    for (int r = row; r <= row + 1 && r < rows; r++) {
                        if (c < 0 || c >= cols || grid[r * cols + c] < 0) continue;
                        float cx = c * colW + half, cy = r * rowH + rowH / 2;
                        if (Math.hypot(x - cx, y - cy) >= rowH) continue;
                        float cellTop = r * rowH;
                        int below = (r + 1) * cols + c;
                        if (top - cellTop > Math.abs(x - cx) && r + 1 < rows && grid[below] < 0) return below;
                        int sc = x < cx ? c - 1 : c + 1;
                        if (sc >= 0 && sc < cols && grid[r * cols + sc] < 0) return r * cols + sc;
                        if (sc >= 0 && sc < cols && r + 1 < rows && grid[(r + 1) * cols + sc] < 0) return (r + 1) * cols + sc;
                        return r + 1 < rows && grid[below] < 0 ? below : -1;
                    }
                }
            }
            return -1;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 29 Star Popper (om3): rotating cluster W0 l41[] (X0 rows x Y0 cols, cells where row+col is odd).
    // Cluster centre (g1, h1), angle i1 degrees, spin j1 degrees per frame (x0.99 each frame). Cell in
    // cluster frame: ((a1/2)(col-19), b1(row-12) + (odd row ? c1 : 0)). Launcher (y1, z1).
    // Screen = (p1 + k1 * x, r1 + k1 * y). Targets: balls of the shot colour with a free neighbour,
    // aimed at where they will be when the ball arrives.
    // ---------------------------------------------------------------------------------------------
    static final class StarPopper extends Guide {
        private int lastBall = -2, lastNext = -2, lastState = -1;

        @Override String hint() {
            return "Shoot Pous at the spinning star to make groups of 3 or more of the same colour; clear everything around the black core. "
                    + "The list shows balls of your colour you can hit, best first, by group size and direction. Double tap one to shoot at it. "
                    + "Don't let the star reach your launcher.";
        }
        @Override boolean direct() { return false; }
        @Override void reset(Object g) { lastBall = -2; lastNext = -2; lastState = -1; }

        @Override void frame(Object g) {
            int state = Ref.i(g, "N0", 0);
            int ball = Ref.i(Ref.get(g, "t1"), "X", -1);
            int next = Ref.i(Ref.get(g, "u1"), "X", -1);
            if (state == 0 && ball >= 0 && (lastState != 0 || ball != lastBall || next != lastNext)) {
                lastBall = ball;
                lastNext = next;
                int[] pal = GridGuides.palette(g);
                say("Shooting " + GridGuides.colour(pal, ball) + ", next " + GridGuides.colour(pal, next));
            }
            lastState = state;
        }

        static final class StarTarget { int idx, group; float ax, ay, dist; double dir; }

        @Override void items(Object g, Screens s) {
            if (Ref.i(g, "N0", 0) != 0) return;
            Object[] cells = ActionGuides.arr(g, "W0");
            int rows = Ref.i(g, "X0", 25), cols = Ref.i(g, "Y0", 38);
            if (cells.length < rows * cols) return;
            float a1 = Ref.f(g, "a1", 67.5f), b1 = Ref.f(g, "b1", 49.3f), c1 = Ref.f(g, "c1", 7.4f);
            float gx = Ref.f(g, "g1", 540), gy = Ref.f(g, "h1", 540), lx = Ref.f(g, "y1", 540), ly = Ref.f(g, "z1", 1104);
            float angle = Ref.f(g, "i1", 0), spin = Ref.f(g, "j1", 0);
            float sx0 = Ref.f(g, "p1", 0), scale = Ref.f(g, "k1", 1), sy0 = Ref.f(g, "r1", 0);
            int ball = Ref.i(Ref.get(g, "t1"), "X", -1);
            int next = Ref.i(Ref.get(g, "u1"), "X", -1);
            int[] col = new int[rows * cols];
            for (int i = 0; i < col.length; i++) col[i] = Ref.b(cells[i], "b0") ? Ref.i(cells[i], "X", -1) : -1;
            int[] pal = GridGuides.palette(g);
            s.info("ball", "Shooting " + GridGuides.colour(pal, ball) + ", next " + GridGuides.colour(pal, next),
                    Guide.rect(0, Math.max(175, sy0), width(g), 70));
            List<StarTarget> targets = new ArrayList<>();
            for (int r = 0; r < rows; r++) for (int c = 0; c < cols; c++) {
                int i = r * cols + c;
                if (col[i] != ball || ball < 0 || !hasFreeNeighbour(col, rows, cols, r, c)) continue;
                float cx = (a1 / 2) * (c - 19), cy = b1 * (r - 12) + (r % 2 == 1 ? c1 : 0);
                // where will it be when the ball gets there? two passes: flight time depends on the aim
                float tx = 0, ty = 0;
                float frames = 0;
                for (int pass = 0; pass < 3; pass++) {
                    double rot = Math.toRadians(angle + spin * (1 - Math.pow(0.99, frames)) / 0.01);
                    tx = gx + (float) (Math.cos(rot) * cx - Math.sin(rot) * cy);
                    ty = gy + (float) (Math.sin(rot) * cx + Math.cos(rot) * cy);
                    frames = (float) Math.hypot(tx - lx, ty - ly) / 22.5f;
                }
                if (ty >= ly - 10) continue;
                StarTarget st = new StarTarget();
                st.idx = i;
                st.ax = tx;
                st.ay = ty;
                st.dist = (float) Math.hypot(tx - lx, ty - ly);
                st.dir = Math.toDegrees(Math.atan2(tx - lx, ly - ty)); // 0 = straight up, + = right
                st.group = sameGroup(col, rows, cols, r, c);
                targets.add(st);
            }
            Collections.sort(targets, (x, y) -> y.group != x.group ? y.group - x.group : Float.compare(x.dist, y.dist));
            int n = 0;
            for (StarTarget st : targets) {
                String label = (st.group >= 2 ? "Group of " + st.group + ", " : "") + clock(st.dir) + ", " + Math.round(st.dist / a1) + " away";
                final float ax = st.ax, ay = st.ay;
                RectF rr = Guide.rect(sx0 + scale * (st.ax - a1 / 2), sy0 + scale * (st.ay - a1 / 2), scale * a1, scale * a1);
                s.actionButton("t" + st.idx, label, rr, () -> {
                    float px = ax, py = Math.min(ay, Ref.f(g, "e1", 1080) - 2);
                    Touch.press(s.view(), sx0 + scale * px, sy0 + scale * py, 70);
                });
                if (++n >= 30) break;
            }
            if (n == 0) {
                s.info("none", "No " + GridGuides.colour(pal, ball) + " balls on the star. Shoot anywhere: aim buttons below",
                        Guide.rect(0, Math.max(250, sy0 + 80), width(g), 80));
                for (int d = -60; d <= 60; d += 30) {
                    final double a = Math.toRadians(d - 90);
                    s.actionButton("aim" + d, "Shoot " + clock(d), Guide.rect(width(g) / 2 + d * 6 - 60, Math.max(340, sy0 + 170), 120, 120), () ->
                            Touch.press(s.view(), sx0 + scale * (lx + 300 * (float) Math.cos(a)), sy0 + scale * (ly + 300 * (float) Math.sin(a)), 70));
                }
            }
        }

        static String clock(double degFromUp) {
            if (Math.abs(degFromUp) < 8) return "straight up";
            return Math.round(Math.abs(degFromUp)) + " degrees " + (degFromUp < 0 ? "left" : "right");
        }

        static boolean hasFreeNeighbour(int[] col, int rows, int cols, int r, int c) {
            int[][] nb = {{r, c - 2}, {r, c + 2}, {r - 1, c - 1}, {r - 1, c + 1}, {r + 1, c - 1}, {r + 1, c + 1}};
            for (int[] p : nb) {
                if (p[0] < 0 || p[1] < 0 || p[0] >= rows || p[1] >= cols) continue;
                if (col[p[0] * cols + p[1]] < 0) return true;
            }
            return false;
        }

        static int sameGroup(int[] col, int rows, int cols, int r0, int c0) {
            int want = col[r0 * cols + c0];
            boolean[] seen = new boolean[col.length];
            List<int[]> stack = new ArrayList<>();
            stack.add(new int[]{r0, c0});
            seen[r0 * cols + c0] = true;
            int n = 0;
            while (!stack.isEmpty()) {
                int[] p = stack.remove(stack.size() - 1);
                n++;
                int r = p[0], c = p[1];
                int[][] nb = {{r, c - 2}, {r, c + 2}, {r - 1, c - 1}, {r - 1, c + 1}, {r + 1, c - 1}, {r + 1, c + 1}};
                for (int[] q : nb) {
                    if (q[0] < 0 || q[1] < 0 || q[0] >= rows || q[1] >= cols) continue;
                    int k = q[0] * cols + q[1];
                    if (!seen[k] && col[k] == want) { seen[k] = true; stack.add(q); }
                }
            }
            return n;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 26 Hoops (pd1): the ball starts at (t1, u1); p1 = ready. Release point: vx = (t1 - x) * 3g/f,
    // vy = (u1 - y) * 3, gravity 675 px/s^2. Hoop centre (0.8b + 32f, c - 209f).
    // ---------------------------------------------------------------------------------------------
    static final class Hoops extends Guide {
        private boolean wasReady;

        @Override String hint() {
            return "Throw the ball into the hoop on the right. Choose a high, medium or low throw; each one is aimed at the hoop. "
                    + "Clean shots that don't touch the rim score more and give more time.";
        }
        @Override boolean direct() { return false; }
        @Override void reset(Object g) { wasReady = false; }

        @Override void frame(Object g) {
            boolean ready = Ref.b(g, "p1");
            if (ready && !wasReady) synth.chime(990, 0, 0.3f, 0.1f);
            wasReady = ready;
        }

        @Override void items(Object g, Screens s) {
            if (!Ref.b(g, "p1") || Ref.b(g, "Y0")) {
                s.info("wait", "Wait for the ball", Guide.rect(0, height(g) / 2, width(g), 100));
                return;
            }
            float b = width(g), c = height(g), sx = Ref.f(g, "t1", b * 0.4f), sy = Ref.f(g, "u1", c * 0.45f);
            float top = Ref.f(g, "o", 168);
            String[] names = {"High throw", "Medium throw", "Low throw"};
            float[] heights = {200 * F, 120 * F, 70 * F};
            for (int k = 0; k < 3; k++) {
                float[] rel = release(b, c, sx, sy, heights[k], top);
                if (rel == null) continue;
                final float rx = rel[0], ry = rel[1];
                s.actionButton("throw" + k, names[k], Guide.rect(0, c * 0.6f + k * 130, b, 120), () -> Touch.press(s.view(), rx, ry, 70));
            }
        }

        /** Where to let go so the ball drops through the hoop, or null if that point is off screen. */
        static float[] release(float b, float c, float sx, float sy, float arc, float top) {
            float G = 675, gg = g();
            float xh = 0.8f * b + 32 * F, yh = c - 209 * F;
            for (float h = arc; h >= 30 * F; h -= 20 * F) {
                float ya = Math.max(top + 20, Math.min(sy, yh) - h);
                float vy = -(float) Math.sqrt(2 * G * (sy - ya));
                float target = yh;
                float vx = 0, T = 0;
                for (int it = 0; it < 2; it++) {
                    T = -vy / G + (float) Math.sqrt(2 * Math.max(1, target - ya) / G);
                    vx = (xh - sx) / T;
                    target = yh - 0.5f * G * (1 / 60f) * T;
                }
                float rx = sx - vx * F / (3 * gg), ry = sy - vy / 3;
                if (rx >= 0 && rx <= b && ry > top && ry < c) return new float[]{rx, ry};
            }
            return null;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Tilt games: the player tilts the phone; a panned tone points the way.
    // ---------------------------------------------------------------------------------------------
    abstract static class TiltGuide extends Guide {
        Synth.Tone tone, warn;
        @Override void stop() { if (tone != null) { tone.amp = 0; warn.amp = 0; warn.pulse = 0; } }
        void init() { if (tone == null) { tone = synth.tone(); warn = synth.tone(); warn.bright = 1; } }

        /** Steering tone: pan toward the target, bright when lined up. */
        void steer(float dx, float range, float tolerance) {
            init();
            boolean on = Math.abs(dx) < tolerance;
            tone.pan = clamp(dx / range, -1, 1);
            tone.freq = on ? 660 : 440;
            tone.bright = on ? 0.9f : 0.2f;
            tone.amp = 0.09f;
        }
    }

    // 2 Sky Jump (xj3): Pou Z0 (d x, e y, i vy, r size), platforms k1 wj3[] (k,l,e: surface l + M;
    // L == 3 breaks, N broken, P spring). Screen wraps sideways.
    static final class SkyJump extends TiltGuide {
        @Override String hint() {
            return "Tilt the phone left and right to steer Pou as it bounces up from platform to platform. "
                    + "A tone plays from the side of the next platform: tilt toward it until the tone turns bright. "
                    + "Going off one side brings Pou back on the other.";
        }

        @Override void frame(Object g) {
            Object pou = Ref.get(g, "Z0");
            float x = Ref.f(pou, "d", 0), feet = Ref.f(pou, "e", 0) + Ref.f(pou, "r", 60) * 0.9f, vy = Ref.f(pou, "i", 0);
            float b = width(g), grav = Math.max(0.1f, Ref.f(g, "b1", 1.2f));
            float apex = vy < 0 ? feet - vy * vy / (2 * grav) : feet;
            Object best = null;
            float bestY = Float.MAX_VALUE;
            for (Object p : ActionGuides.arr(g, "k1")) {
                if (p == null || Ref.b(p, "N") || Ref.f(p, "l", -1e9f) <= -height(g)) continue;
                float surf = Ref.f(p, "l", 0) + Ref.f(p, "M", 0);
                if (surf <= apex) continue;
                if (surf < bestY) { bestY = surf; best = p; }
            }
            if (best == null) { stop(); return; }
            float dx = ActionGuides.cx(best) - x;
            if (dx > b / 2) dx -= b;
            if (dx < -b / 2) dx += b;
            steer(dx, b / 2, Ref.f(best, "e", 150) / 2);
        }
    }

    // 3 Free Fall (j21): Pou Z0 (d x, e y, r size) falls past clouds c1 i21[] rising from below.
    static final class FreeFall extends TiltGuide {
        @Override String hint() {
            return "Tilt the phone left and right to dodge the clouds coming up from below. "
                    + "When a cloud is about to hit Pou, a pulsing warning plays from the side to move to: tilt that way until it stops.";
        }

        @Override void frame(Object g) {
            init();
            tone.amp = 0;
            Object pou = Ref.get(g, "Z0");
            float x = Ref.f(pou, "d", 0), bottom = Ref.f(pou, "e", 0) + Ref.f(pou, "r", 60) * 0.9f;
            float minX = Ref.f(g, "U0", 112), maxX = Ref.f(g, "V0", width(g) - 112);
            Object next = null;
            float nextY = Float.MAX_VALUE;
            for (Object cl : ActionGuides.arr(g, "c1")) {
                float cy = ActionGuides.cy(cl);
                if (cy > bottom && cy < nextY) { nextY = cy; next = cl; }
            }
            if (next == null) { warn.amp = 0; warn.pulse = 0; return; }
            float k = Ref.f(next, "k", 0), w = Ref.f(next, "e", 300), m = 30;
            float dist = nextY - bottom;
            if (x > k - m && x < k + w + m && dist < height(g) * 0.55f) {
                float leftT = k - m, rightT = k + w + m;
                boolean goLeft = (x - leftT < rightT - x && leftT > minX) || rightT > maxX;
                float urgency = clamp(1 - dist / (height(g) * 0.55f), 0, 1);
                warn.freq = 300;
                warn.pan = goLeft ? -0.9f : 0.9f;
                warn.pulse = 4 + urgency * 10;
                warn.amp = 0.1f + urgency * 0.1f;
            } else {
                warn.amp = 0;
                warn.pulse = 0;
            }
        }
    }

    // 27 Tumble (vy3): Pou U0 (d x, e y), rows g1 ty3[] with a gap (left d(), width m; l = row y,
    // o = passed). Camera P0 + Q0; Pou dies if pushed off the top.
    static final class Tumble extends TiltGuide {
        @Override String hint() {
            return "Tilt the phone to roll Pou left and right and drop through the gaps in each floor. "
                    + "A tone plays from the side of the next gap: tilt toward it until the tone turns bright. "
                    + "A pulsing warning means Pou is getting close to the top of the screen.";
        }

        @Override void frame(Object g) {
            init();
            Object pou = Ref.get(g, "U0");
            float x = Ref.f(pou, "d", 0), y = Ref.f(pou, "e", 0);
            Object next = null;
            float nextY = Float.MAX_VALUE;
            for (Object row : ActionGuides.arr(g, "g1")) {
                if (row == null || Ref.b(row, "o")) continue;
                float ry = Ref.f(row, "l", 0);
                if (ry > y && ry < nextY) { nextY = ry; next = row; }
            }
            if (next != null) {
                Object gl = Ref.call(next, "d");
                float gapLeft = gl instanceof Float ? (Float) gl : 0, gapW = Ref.f(next, "m", 225);
                steer(gapLeft + gapW / 2 - x, width(g) / 2, Math.max(20, gapW / 2 - 56));
            } else {
                tone.amp = 0;
            }
            float screenY = y + Ref.f(g, "P0", 0) + Ref.f(g, "Q0", 0);
            float danger = clamp(1 - screenY / (height(g) * 0.25f), 0, 1);
            warn.freq = 250;
            warn.pan = 0;
            warn.pulse = danger > 0 ? 4 + danger * 8 : 0;
            warn.amp = danger > 0 ? 0.08f + danger * 0.1f : 0;
        }
    }
}
