package pouaccess;

import android.os.SystemClock;
import android.util.SparseIntArray;

/**
 * Real-time games played with BackTalk direct touch, guided by sound. See notes/action-games.md for
 * the game fields. All positions are virtual screen pixels unless noted; speeds are per 16 ms tick.
 */
final class ActionGuides {
    private ActionGuides() {}

    static void registerAll() {
        Games.add(1, new FoodDrop());
        Games.add(16, new CloudPass());
        Games.add(17, new CliffJump());
        Games.add(22, new CliffDash());
        Games.add(24, new PetWalk());
        Games.add(25, new JetPou());
        Games.add(31, new BeachVolley());
    }

    static Object[] arr(Object o, String f) {
        Object a = Ref.get(o, f);
        return a instanceof Object[] ? (Object[]) a : new Object[0];
    }

    static float[] floats(Object o, String f) {
        Object a = Ref.get(o, f);
        return a instanceof float[] ? (float[]) a : new float[0];
    }

    static float cx(Object h04) { return Ref.f(h04, "k", 0) + Ref.f(h04, "e", 0) / 2; }
    static float cy(Object h04) { return Ref.f(h04, "l", 0) + Ref.f(h04, "f", 0) / 2; }

    static long now() { return SystemClock.uptimeMillis(); }

    /** Pitch for "where the target is": above (negative dy) is higher. */
    static float pitchFor(float dy, float range) {
        return (float) (440 * Math.pow(2, Guide.clamp(-dy / range, -1.2f, 1.2f)));
    }

    // ---------------------------------------------------------------------------------------------
    // 1 Food Drop (jz0): Pou follows the finger's x. h1 good food, m1 bad objects (h04 pools),
    // b1 Pou x, c1 catch line y, d1 catch half-width.
    // ---------------------------------------------------------------------------------------------
    static final class FoodDrop extends Guide {
        private Synth.Tone food, bad;

        @Override String hint() {
            return "Keep a finger on the lower part of the screen and slide it left and right; Pou follows it. "
                    + "A tone plays from the side of the next falling food, relative to Pou: slide toward it. "
                    + "It turns bright when Pou is right under it. A harsh pulsing buzz is a bad object about to land on Pou: slide away.";
        }

        @Override void stop() { if (food != null) { food.amp = 0; bad.amp = 0; bad.pulse = 0; } }

        @Override void frame(Object g) {
            if (food == null) { food = synth.tone(); bad = synth.tone(); bad.bright = 1; }
            float w = width(g), screenH = height(g);
            float px = Ref.f(g, "b1", w / 2), line = Ref.f(g, "c1", screenH * 0.9f), half = Ref.f(g, "d1", 112);
            Object next = null;
            float nextY = -1e9f;
            for (Object it : arr(g, "h1")) {
                float y = cy(it);
                if (Ref.f(it, "l", screenH) >= screenH || y >= line) continue;
                if (y > nextY) { nextY = y; next = it; }
            }
            if (next != null) {
                float dx = cx(next) - px;
                boolean under = Math.abs(dx) < half * 0.8f;
                float closeness = clamp(1 - (line - nextY) / line, 0, 1);
                food.pan = clamp(dx / (w * 0.5f), -1, 1);
                food.freq = (float) (330 * Math.pow(2, closeness));
                food.bright = under ? 0.9f : 0.15f;
                food.amp = 0.09f + 0.06f * closeness;
            } else {
                food.amp = 0;
            }
            float danger = 0, dangerPan = 0;
            for (Object it : arr(g, "m1")) {
                float y = cy(it);
                if (Ref.f(it, "l", screenH) >= screenH || y >= line) continue;
                float dx = cx(it) - px;
                float ticks = (line - y) / Math.max(1, Ref.f(it, "q", 14));
                if (ticks < 70 && Math.abs(dx) < half + 90) {
                    float d = 1 - ticks / 70;
                    if (d > danger) { danger = d; dangerPan = clamp(dx / (w * 0.5f), -1, 1); }
                }
            }
            bad.freq = 160;
            bad.pan = dangerPan;
            bad.pulse = 6 + danger * 10;
            bad.amp = danger > 0 ? 0.08f + danger * 0.12f : 0;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Pitch guidance shared by Cloud Pass and Jet Pou: a tone that is higher when the gap is above Pou.
    // ---------------------------------------------------------------------------------------------
    abstract static class GapGuide extends Guide {
        Synth.Tone tone;

        @Override void stop() { if (tone != null) { tone.amp = 0; tone.pulse = 0; } }

        void play(float pouY, float vy, float gapTop, float gapBottom, float lead) {
            if (tone == null) { tone = synth.tone(); tone.bright = 0.3f; }
            float centre = (gapTop + gapBottom) / 2;
            float err = pouY + vy * lead - centre; // > 0: Pou is (or will be) below the gap centre
            tone.freq = pitchFor(err, 260);
            float margin = Math.min(pouY - gapTop, gapBottom - pouY);
            float half = (gapBottom - gapTop) / 2;
            float danger = clamp(1 - margin / Math.max(1, half * 0.6f), 0, 1);
            tone.pulse = danger > 0.05f ? 4 + danger * 10 : 0;
            tone.amp = 0.09f + danger * 0.06f;
            tone.pan = 0;
        }
    }

    // 16 Cloud Pass (gx): hold to rise. a1/b1 bottom/top clouds (h04[]), k1 gap heights, c1 column
    // width, P0 Pou's x, O0 Pou (um2: e = y, i = vy), T0 scroll speed.
    static final class CloudPass extends GapGuide {
        @Override String hint() {
            return "Hold anywhere below the top bar to rise, let go to fall. The tone shows where the gap in the clouds is: "
                    + "higher pitch means the gap is above Pou, so hold; lower means let go. Keep it at the middle pitch. "
                    + "It pulses when Pou is close to a cloud.";
        }

        @Override void frame(Object g) {
            Object[] bottoms = arr(g, "a1");
            float[] gaps = floats(g, "k1");
            float colW = Ref.f(g, "c1", 190), px = Ref.f(g, "P0", width(g) * 0.4f), speed = Ref.f(g, "T0", 12);
            Object pou = Ref.get(g, "O0");
            float y = Ref.f(pou, "e", height(g) / 2), vy = Ref.f(pou, "i", 0);
            float look = px + speed * 14;
            int col = -1;
            for (int i = 0; i < bottoms.length && i < gaps.length; i++) {
                float k = Ref.f(bottoms[i], "k", -1e9f);
                if (k <= look && look < k + colW) { col = i; break; }
            }
            if (col < 0) { stop(); return; }
            float bottom = Ref.f(bottoms[col], "l", 0);
            play(y, vy, bottom - gaps[col], bottom, 10);
        }
    }

    // 25 Jet Pou (ml1): tap to boost. f1 bottom trunks (h04[]), gap of tree = [l - m1, l], h1 trunk
    // width, O0 Pou (um2: d = world x, e = y, i = vy), P0 Pou half width.
    static final class JetPou extends GapGuide {
        @Override String hint() {
            return "Tap below the top bar to fly up; Pou falls otherwise. The tone shows where the gap in the next trees is: "
                    + "higher pitch means the gap is above Pou, so tap; lower means wait. It pulses near a trunk.";
        }

        @Override void frame(Object g) {
            if (Ref.b(g, "T0")) { stop(); return; }
            Object pou = Ref.get(g, "O0");
            float x = Ref.f(pou, "d", 0), y = Ref.f(pou, "e", 0), vy = Ref.f(pou, "i", 0);
            float half = Ref.f(g, "P0", 24), treeW = Ref.f(g, "h1", 190), gap = Ref.f(g, "m1", 292);
            Object next = null;
            float best = Float.MAX_VALUE;
            for (Object t : arr(g, "f1")) {
                float k = Ref.f(t, "k", -1e9f);
                if (k + treeW > x - half && k < best) { best = k; next = t; }
            }
            if (next == null) { stop(); return; }
            float bottom = Ref.f(next, "l", 0);
            play(y, vy, bottom - gap, bottom, 8);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 17 Cliff Jump (ow): tap to jump, hold for higher, tap again in the air to double-jump.
    // i1 platforms (nw: b left, c top, d width), R0 front foot x, S0 back foot x, W0 speed,
    // P0 body (l = foot y, q = vy), e1 airborne, c1 jumps left, r1 rock (h04).
    // ---------------------------------------------------------------------------------------------
    static final class CliffJump extends Guide {
        private Synth.Tone air;
        private long nextTick;
        private Object jumpedFor;

        @Override String hint() {
            return "Tap below the top bar to jump; hold longer to jump higher and further; tap again in the air to double-jump. "
                    + "Ticks speed up as Pou nears the edge of the ledge. Jump at the chime: a high chime means the next ledge is higher, "
                    + "a low chime means lower. In the air, a pulsing warning means Pou is too low to reach the next ledge: double-jump.";
        }

        @Override void stop() { if (air != null) { air.amp = 0; air.pulse = 0; } }

        @Override void reset(Object g) { jumpedFor = null; }

        @Override void frame(Object g) {
            if (air == null) { air = synth.tone(); air.bright = 0.7f; }
            float front = Ref.f(g, "R0", 216), back = Ref.f(g, "S0", 96), speed = Math.max(1, Ref.f(g, "W0", 12));
            Object body = Ref.get(g, "P0");
            float foot = Ref.f(body, "l", 0), vy = Ref.f(body, "q", 0);
            boolean airborne = Ref.b(g, "e1");
            Object cur = null, next = null;
            float nextLeft = Float.MAX_VALUE;
            for (Object p : arr(g, "i1")) {
                if (p == null) continue;
                float b = Ref.f(p, "b", -1e9f), d = Ref.f(p, "d", 0);
                if (b + d < -d) continue;
                if (b < front && b + d > back) cur = p;
                else if (b >= front && b < nextLeft) { nextLeft = b; next = p; }
            }
            // a rock on the current ledge is the next thing to jump onto
            Object rock = Ref.get(g, "r1");
            float rockK = Ref.f(rock, "k", -1e9f);
            boolean rockAhead = rock != null && rockK > front && cur != null
                    && rockK < Ref.f(cur, "b", 0) + Ref.f(cur, "d", 0);
            long now = now();
            if (!airborne && cur != null) {
                air.amp = 0;
                air.pulse = 0;
                float edge = rockAhead ? rockK : Ref.f(cur, "b", 0) + Ref.f(cur, "d", 0);
                float ticks = (edge - front) / speed;
                float nextTop = rockAhead ? Ref.f(rock, "l", 0) : next != null ? Ref.f(next, "c", 0) : Ref.f(cur, "c", 0);
                float rise = Ref.f(cur, "c", 0) - nextTop; // > 0: next is higher
                Object target = rockAhead ? rock : next;
                if (ticks <= 7 && ticks > -4 && target != jumpedFor) {
                    jumpedFor = target;
                    synth.chime(rise > 20 ? 1320 : rise < -20 ? 660 : 990, 0.3f, 0.5f, 0.14f);
                } else if (ticks < 55 && ticks > 7 && now >= nextTick) {
                    synth.bell(1800, 0.3f, 0.12f, 0.03f);
                    nextTick = now + (long) (ticks * 9);
                }
            } else if (airborne && next != null) {
                // can Pou land on the next ledge? It must be no lower than 67 px below its top when it gets there.
                float top = Ref.f(next, "c", 0);
                boolean overIt = nextLeft <= front;
                float below = foot - top; // > 0: feet are below the ledge top
                if (!overIt && below > 30 && vy > 0 && Ref.i(g, "c1", 0) > 0) {
                    air.freq = 260;
                    air.pan = 0;
                    air.pulse = 9;
                    air.amp = 0.14f;
                } else {
                    air.amp = 0;
                    air.pulse = 0;
                }
            } else {
                air.amp = 0;
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 22 Cliff Dash (jw): three lanes (0 top/far .. 2 bottom/near), swipe up or down to change lane.
    // U0 camera (player front world x = -U0), V0 speed, t1 target lane, u1 lane y's, z1 obstacles
    // (h04, world x k, sits on a lane: l + f = lane y), q1 bridges over pits (iw: b x, d width, f lane).
    // ---------------------------------------------------------------------------------------------
    static final class CliffDash extends Guide {
        private long nextCue;

        @Override String hint() {
            return "Swipe up or down below the top bar to change lanes; there are three. When something is in your way, "
                    + "a rising two-note chime means swipe up, a falling one means swipe down. A deep bell means a pit is coming: "
                    + "the chime then leads you to the lane with the bridge, or above it.";
        }

        @Override void frame(Object g) {
            if (Ref.b(g, "e1")) return;
            float pos = -Ref.f(g, "U0", 0), speed = Math.max(1, Ref.f(g, "V0", 24));
            int lane = Ref.i(g, "t1", 1);
            float[] lanes = floats(g, "u1");
            if (lanes.length < 3) return;
            float horizon = speed * 75; // about 1.2 seconds ahead
            boolean[] blocked = new boolean[3];
            float[] blockDist = {1e9f, 1e9f, 1e9f};
            for (Object h : arr(g, "z1")) {
                float k = Ref.f(h, "k", -1e9f);
                float closing = speed + Math.abs(Ref.f(h, "p", 0));
                float dist = (k - pos) * speed / closing;
                if (dist < -20 || dist > horizon) continue;
                float base = Ref.f(h, "l", 0) + Ref.f(h, "f", 0);
                for (int i = 0; i < 3; i++) {
                    if (Math.abs(lanes[i] - base) < 12) { blocked[i] = true; blockDist[i] = Math.min(blockDist[i], dist); }
                }
            }
            // pits: lanes below the bridge lane fall
            int maxLane = 2;
            boolean pit = false;
            for (Object b : arr(g, "q1")) {
                float bx = Ref.f(b, "b", -1e9f), bw = Ref.f(b, "d", 0);
                if (bx + bw < pos || bx - pos > horizon * 1.2f) continue;
                pit = true;
                maxLane = Math.min(maxLane, Ref.i(b, "f", 2));
            }
            boolean laneBad = blocked[lane] || lane > maxLane;
            long now = now();
            if (!laneBad || now < nextCue) return;
            // nearest good lane
            int target = -1;
            for (int d = 1; d <= 2 && target < 0; d++) {
                for (int cand : new int[]{lane - d, lane + d}) {
                    if (cand < 0 || cand > 2 || cand > maxLane || blocked[cand]) continue;
                    target = cand;
                    break;
                }
            }
            if (pit) synth.bell(110, 0, 0.35f, 0.25f);
            if (target < 0) { nextCue = now + 600; return; }
            float urgency = clamp(1 - Math.min(blockDist[lane], horizon) / horizon, 0, 1);
            if (target < lane) { synth.chime(660, 0, 0.4f, 0.09f); synth.chime(990, 0, 0.4f, 0.12f); }
            else { synth.chime(990, 0, 0.4f, 0.09f); synth.chime(520, 0, 0.4f, 0.12f); }
            nextCue = now + (long) (650 - 350 * urgency);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 24 Pet Walk (jj2): next obstacle type x1.get(h1 + 1): 1 cloud = swipe up, 2 tree = right,
    // 3 anthill = down. U0 = time bar.
    // ---------------------------------------------------------------------------------------------
    static final class PetWalk extends Guide {
        private int lastIndex = -1;
        private long nextCue;
        private final GameGuides.TimeBar time = new GameGuides.TimeBar();

        @Override String hint() {
            return "Swipe to clear the next obstacle: a high rising chime means swipe up for a cloud, a chime on the right means "
                    + "swipe right for a tree, a low falling chime means swipe down for an anthill. Wrong swipes cost time.";
        }

        @Override void reset(Object g) { lastIndex = -1; time.reset(); }

        @Override void frame(Object g) {
            int i = GameGuides.counter(Ref.get(g, "h1"));
            Object types = Ref.get(g, "x1");
            long now = now();
            if (i != lastIndex || now >= nextCue) {
                lastIndex = i;
                nextCue = now + 1600;
                int t = types instanceof SparseIntArray ? ((SparseIntArray) types).get(i + 1) : 0;
                switch (t) {
                    case 1: synth.chime(880, 0, 0.4f, 0.08f); synth.chime(1320, 0, 0.35f, 0.14f); break;
                    case 2: synth.chime(880, 0.9f, 0.45f, 0.14f); break;
                    case 3: synth.chime(440, 0, 0.45f, 0.08f); synth.chime(294, 0, 0.45f, 0.16f); break;
                    default: break;
                }
            }
            time.check(this, g, "U0");
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 31 Beach Volley (zl): Box2D, metres, y up. You are on the left. O1 ball (d51, body N),
    // W0 you (tl, body c), E1 court width. Left quarter of the screen = move left, second quarter =
    // move right, right half = jump.
    // ---------------------------------------------------------------------------------------------
    static final class BeachVolley extends Guide {
        private Synth.Tone tone;
        private long nextJump;

        @Override String hint() {
            return "You play on the left. Hold the far left quarter of the screen to move left, the next quarter to move right, "
                    + "and the right half to jump. A tone plays from where the ball will come down, relative to Pou: move toward it until it is centred "
                    + "and bright. Jump at the chime.";
        }

        @Override void stop() { if (tone != null) tone.amp = 0; }

        @Override void frame(Object g) {
            if (tone == null) { tone = synth.tone(); tone.bright = 0.2f; }
            Object ball = Ref.get(Ref.get(g, "O1"), "N");
            Object me = Ref.get(Ref.get(g, "W0"), "c");
            Object bp = Ref.call(ball, "k"), mp = Ref.call(me, "k");
            if (bp == null || mp == null) { stop(); return; }
            float bx = Ref.f(bp, "a", 0), by = Ref.f(bp, "b", 0), mx = Ref.f(mp, "a", 0);
            Object bv = Ref.get(ball, "f");
            float vx = Ref.f(bv, "a", 0), vy = Ref.f(bv, "b", 0);
            float court = Ref.f(g, "E1", 14.25f), net = court / 2;
            float hit = 2.2f; // roughly where Pou meets the ball
            float disc = vy * vy + 2 * 20 * (by - hit);
            float t = disc > 0 ? (vy + (float) Math.sqrt(disc)) / 20 : 0;
            float land = bx + vx * t;
            if (land < 0) land = -land;
            if (land > court) land = 2 * court - land;
            boolean mine = land < net || bx < net;
            if (!mine) { tone.amp = 0.03f; tone.pan = 0.9f; tone.freq = 220; return; }
            float dx = land - mx;
            boolean inPlace = Math.abs(dx) < 0.5f;
            tone.pan = clamp(dx / 3f, -1, 1);
            tone.freq = inPlace ? 660 : 440;
            tone.bright = inPlace ? 0.9f : 0.2f;
            tone.amp = 0.1f;
            // jump when the ball is about half a second from hitting height near Pou
            float disc2 = vy * vy + 2 * 20 * (by - 4.5f);
            float t2 = disc2 > 0 ? (vy + (float) Math.sqrt(disc2)) / 20 : 9;
            long now = now();
            if (bx < net && Math.abs(bx - mx) < 1.6f && t2 < 0.55f && vy < 0 && now >= nextJump) {
                nextJump = now + 900;
                synth.chime(1320, 0.5f, 0.5f, 0.12f);
            }
        }
    }
}
