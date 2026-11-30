package pouaccess;

import android.os.SystemClock;
import android.util.SparseBooleanArray;

import java.util.List;

/**
 * Audio guidance for Hill Drive (game 21, screen class rc1).
 *
 *  - Road tone: a soft steady tone whose pitch follows the road ahead. Rising = uphill, falling = downhill.
 *  - Tip warning: a pulsing tone when the car leans too far. Low and on the left = nose up, you are about
 *    to flip backwards, let go of the gas. High and on the right = nose down, ease off or reverse.
 *    It pulses faster the closer you are to flipping.
 *  - Pickups ahead: bright chimes for coins, deep bells for fuel. They get faster as you get close and
 *    move from the right speaker to the centre as you reach them.
 *  - Wind: when the car is in the air.
 *  - Speech: fuel warnings and distance.
 *
 * Physics names (JBox2D): rc1.l1 car (mc1), mc1.m chassis / n, o wheels (fn bodies); fn.k() position
 * (l44 .a x, .b y, metres, y up), fn.d() angle (radians, counter-clockwise), fn.f velocity, fn.p contacts.
 * rc1.G1 ground heights per point, u1 metres between points, I1 coins, J1 fuel clocks (by point),
 * U0 fuel (max = screen width b), d1 game over, q0 round running, X0 timer started.
 */
final class HillDrive extends Guide {
    private Synth.Tone road, tip;
    private Synth.Noise wind;
    private long nextPing, airSince, lastSpoke;
    private int lastDistance;
    private float lastFuel = 1;
    private boolean warnedLow, warnedVeryLow, tipSpoken;

    @Override String hint() {
        return "Hold the right half of the screen to drive, the left half to reverse. "
                + "The road tone rises for uphill and falls for downhill. A pulsing warning means you are tipping over: "
                + "low on the left means nose up, let go. High on the right means nose down. "
                + "Chimes are coins, deep bells are fuel.";
    }

    private void init() {
        if (road != null) return;
        road = synth.tone();
        tip = synth.tone();
        wind = synth.noise();
        road.bright = 0.25f;
        tip.bright = 0.6f;
    }

    @Override void reset(Object g) {
        lastDistance = 0;
        warnedLow = warnedVeryLow = false;
        lastFuel = 1;
    }

    @Override void stop() {
        if (road == null) return;
        road.amp = 0;
        tip.amp = 0;
        tip.pulse = 0;
        wind.amp = 0;
    }

    @Override void frame(Object g) {
        init();
        if (Ref.b(g, "d1")) { stop(); return; }
        Object car = Ref.get(g, "l1");
        Object body = Ref.get(car, "m");
        Object pos = Ref.call(body, "k");
        if (pos == null) { stop(); return; }
        float x = Ref.f(pos, "a", 0), y = Ref.f(pos, "b", 0);
        Object a = Ref.call(body, "d");
        float angle = a instanceof Float ? (Float) a : 0;
        float vx = Ref.f(Ref.get(body, "f"), "a", 0);
        float seg = Ref.f(g, "u1", 1);
        Object heights = Ref.get(g, "G1");

        // --- road tone: slope over the next few metres --------------------------------------------
        float h1 = height(heights, seg, x + 1.5f), h2 = height(heights, seg, x + 7f);
        if (!Float.isNaN(h1) && !Float.isNaN(h2)) {
            float slope = Math.max(-1.3f, Math.min(1.3f, (h2 - h1) / 5.5f));
            road.freq = (float) (300 * Math.pow(2, slope * 0.9));
            road.amp = 0.07f + Math.min(0.05f, Math.abs(vx) * 0.004f);
            road.pan = 0;
        } else {
            road.amp = 0;
        }

        // --- tipping ------------------------------------------------------------------------------
        float lean = Math.abs(angle);
        if (lean > 0.55f) {
            boolean noseUp = angle > 0;
            float danger = Math.min(1f, (lean - 0.55f) / 0.9f);
            tip.freq = noseUp ? 190 : 640;
            tip.pan = noseUp ? -0.8f : 0.8f;
            tip.pulse = 3 + danger * 11;
            tip.amp = 0.12f + danger * 0.12f;
            if (lean > 1.05f && !tipSpoken) {
                tipSpoken = true;
                say(noseUp ? "Nose up!" : "Nose down!");
            }
        } else {
            tip.amp = 0;
            tip.pulse = 0;
            if (lean < 0.4f) tipSpoken = false;
        }

        // --- in the air ---------------------------------------------------------------------------
        boolean ground = touching(Ref.get(car, "n")) || touching(Ref.get(car, "o"));
        long now = SystemClock.uptimeMillis();
        if (ground) airSince = 0;
        else if (airSince == 0) airSince = now;
        boolean flying = airSince != 0 && now - airSince > 180;
        wind.amp = flying ? 0.10f : 0;
        wind.cutoff = 500 + Math.min(1500, Math.abs(vx) * 60);

        // --- pickups ahead ------------------------------------------------------------------------
        if (now >= nextPing) {
            int start = (int) Math.floor((x - 0.5f) / seg);
            int end = (int) Math.ceil((x + 25f) / seg);
            SparseBooleanArray coins = (SparseBooleanArray) Ref.get(g, "I1"), clocks = (SparseBooleanArray) Ref.get(g, "J1");
            int coin = first(coins, start, end), clock = first(clocks, start, end);
            boolean isClock = clock >= 0 && (coin < 0 || clock <= coin);
            int idx = isClock ? clock : coin;
            if (idx >= 0) {
                float dist = idx * seg - x;
                float pan = Math.max(-0.2f, Math.min(0.85f, dist / 20f));
                float gain = 0.25f + 0.25f * (1 - Math.min(1, Math.max(0, dist) / 25f));
                if (isClock) synth.bell(392, pan, gain, 0.35f);
                else synth.chime(1046, pan, gain * 0.8f, 0.18f);
                nextPing = now + (long) (180 + Math.max(0, dist) / 25f * 750);
            } else {
                nextPing = now + 400;
            }
        }

        // --- fuel and distance --------------------------------------------------------------------
        float max = Ref.f(g, "b", 1);
        float fuel = max > 0 ? Ref.f(g, "U0", max) / max : 1;
        if (fuel > lastFuel + 0.05f) { warnedLow = fuel < 0.3f && warnedLow; warnedVeryLow = fuel < 0.15f && warnedVeryLow; }
        lastFuel = fuel;
        if (Ref.b(g, "X0")) {
            if (fuel < 0.15f && !warnedVeryLow) { warnedVeryLow = warnedLow = true; say("Fuel very low"); }
            else if (fuel < 0.3f && !warnedLow) { warnedLow = true; say("Fuel low"); }
        }
        int dist = (int) Math.max(0, x - 10);
        if (dist / 100 > lastDistance / 100 && now - lastSpoke > 1500) {
            lastSpoke = now;
            say((dist / 100 * 100) + " metres");
        }
        lastDistance = Math.max(lastDistance, dist);
    }

    /** Ground height at world x, by straight lines between the track's points. */
    @SuppressWarnings("unchecked")
    private static float height(Object heights, float seg, float x) {
        if (!(heights instanceof List) || seg <= 0) return Float.NaN;
        try {
            List<Float> h = (List<Float>) heights;
            int i = (int) Math.floor(x / seg);
            if (i < 0 || i + 1 >= h.size()) return Float.NaN;
            float t = x / seg - i;
            return h.get(i) * (1 - t) + h.get(i + 1) * t;
        } catch (Throwable e) {
            return Float.NaN; // the game thread changed the list mid-read; try again next frame
        }
    }

    private static int first(SparseBooleanArray a, int from, int to) {
        if (a == null) return -1;
        try {
            for (int i = 0; i < a.size(); i++) {
                int k = a.keyAt(i);
                if (k >= from && k <= to && a.valueAt(i)) return k;
            }
        } catch (Throwable ignored) {}
        return -1;
    }

    /** Whether a Box2D body has any touching contact (fn.p contact edges: n40 .b contact, .d next). */
    private static boolean touching(Object body) {
        Object edge = Ref.get(body, "p");
        for (int n = 0; edge != null && n < 16; n++) {
            Object touch = Ref.call(Ref.get(edge, "b"), "k");
            if (touch instanceof Boolean && (Boolean) touch) return true;
            edge = Ref.get(edge, "d");
        }
        return false;
    }
}
