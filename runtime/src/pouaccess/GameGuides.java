package pouaccess;

import android.os.SystemClock;
import android.util.SparseBooleanArray;

/** Registers the guides for all mini-games other than Hill Drive. */
final class GameGuides {
    private GameGuides() {}

    static void registerAll() {
        Games.add(19, new WaterHop());
        Games.add(20, new SkyHop());
        ActionGuides.registerAll();
        GridGuides.registerAll();
        DragGuides.registerAll();
        AimGuides.registerAll();
    }

    static boolean has(Object sparse, int key) {
        if (!(sparse instanceof SparseBooleanArray)) return false;
        try { return ((SparseBooleanArray) sparse).get(key); } catch (Throwable e) { return false; }
    }

    static int counter(Object v03) {
        Object v = Ref.call(v03, "d");
        return v instanceof Integer ? (Integer) v : 0;
    }

    /** Spoken time warnings from a q51 time bar: U0 = time left, b = full bar. */
    static final class TimeBar {
        private boolean low, veryLow;
        private float last = 1;
        void reset() { low = veryLow = false; last = 1; }
        void check(Guide g, Object game, String field) {
            float max = Guide.width(game);
            if (max <= 0) return;
            float t = Ref.f(game, field, max) / max;
            if (t > last + 0.05f) { if (t > 0.3f) low = false; if (t > 0.15f) veryLow = false; }
            last = t;
            if (t < 0.15f && !veryLow) { veryLow = low = true; g.say("Time almost up"); }
            else if (t < 0.3f && !low) { low = true; g.say("Time low"); }
        }
    }

    /**
     * A cue that plays when the player can act again (e.g. Pou landed), and repeats while they wait.
     */
    abstract static class TurnGuide extends Guide {
        private boolean wasReady;
        private long nextRepeat;
        final TimeBar time = new TimeBar();

        @Override void reset(Object g) { wasReady = false; time.reset(); }

        abstract boolean ready(Object g);

        abstract void cue(Object g);

        @Override void frame(Object g) {
            boolean r = ready(g);
            long now = SystemClock.uptimeMillis();
            if (r && (!wasReady || now >= nextRepeat)) {
                cue(g);
                nextRepeat = now + 1500;
            }
            wasReady = r;
            time.check(this, g, "U0");
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 19 Water Hop (v74): left half hops 1 cell, right half hops 2. p1 = water by cell, a1 = cell.
    // ---------------------------------------------------------------------------------------------
    static final class WaterHop extends TurnGuide {
        @Override String hint() {
            return "Each time Pou lands, a chime plays on the side to tap. Left hops one step, right hops two and jumps over water. "
                    + "A brighter chime means a coin.";
        }

        @Override boolean ready(Object g) { return Ref.b(g, "b1") && !Ref.b(g, "e1"); }

        @Override void cue(Object g) {
            int a = counter(Ref.get(g, "a1"));
            Object water = Ref.get(g, "p1"), coins = Ref.get(g, "q1"), clocks = Ref.get(g, "r1");
            boolean oneSafe = !has(water, a + 1);
            int target = oneSafe ? a + 1 : a + 2;
            boolean bonus = has(coins, target) || has(clocks, target);
            synth.chime(bonus ? 1175 : 880, oneSafe ? -0.85f : 0.85f, 0.45f, 0.16f);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 20 Sky Hop (qj3): left half hops up-left (cell + 3), right half up-right (cell + 4).
    // Rows alternate 3 and 4 cells; row r starts at cell (int)(r * 3.5). u1 = real platform.
    // ---------------------------------------------------------------------------------------------
    static final class SkyHop extends TurnGuide {
        @Override String hint() {
            return "Each time Pou lands, a chime plays on the side with a real platform: tap that half of the screen. "
                    + "A low buzz means neither side is safe. A brighter chime means a coin.";
        }

        @Override boolean ready(Object g) { return Ref.b(g, "l1") && !Ref.b(g, "n1"); }

        static int row(int cell) { return (int) ((cell + 0.5f) / 3.5f); }

        static boolean ok(Object platforms, int from, int target) {
            int r = row(from) + 1;
            int col = target - (int) (r * 3.5f);
            boolean three = r % 2 == 0;
            if (col < 0 || (three && col >= 3) || col >= 4) return false;
            return has(platforms, target);
        }

        @Override void cue(Object g) {
            int h = counter(Ref.get(g, "h1"));
            Object p = Ref.get(g, "u1"), coins = Ref.get(g, "v1");
            boolean left = ok(p, h, h + 3), right = ok(p, h, h + 4);
            if (left && right) {
                // look one hop further: prefer the side that keeps a way up
                boolean leftOn = ok(p, h + 3, h + 6) || ok(p, h + 3, h + 7);
                boolean rightOn = ok(p, h + 4, h + 7) || ok(p, h + 4, h + 8);
                if (leftOn != rightOn) { left = leftOn; right = rightOn; }
                else if (has(coins, h + 4) && !has(coins, h + 3)) left = false;
                else right = false;
            }
            if (!left && !right) {
                synth.bell(150, 0, 0.4f, 0.3f);
                return;
            }
            int target = left ? h + 3 : h + 4;
            synth.chime(has(coins, target) ? 1175 : 880, left ? -0.85f : 0.85f, 0.45f, 0.16f);
        }
    }
}
