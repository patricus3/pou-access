package pouaccess;

import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Grid and tap games played by swiping through virtual buttons (no direct touch). See
 * notes/grid-tap-games.md for the fields.
 */
final class GridGuides {
    private GridGuides() {}

    private static final Handler UI = new Handler(Looper.getMainLooper());

    static void registerAll() {
        Games.add(5, new SadTap());
        Games.add(6, new PouSounds());
        Games.add(10, new FindPou());
        Games.add(11, new MatchTap());
        Games.add(12, new ColorTap());
        Games.add(13, new Memory());
        Games.add(28, new Sudoku());
    }

    // helpers ------------------------------------------------------------------------------------
    static Object[] arr(Object o, String f) { return ActionGuides.arr(o, f); }

    /** A readable colour name for an RGB value. */
    static String colorName(int rgb) {
        float[] hsv = new float[3];
        android.graphics.Color.colorToHSV(rgb | 0xFF000000, hsv);
        float h = hsv[0], s = hsv[1], v = hsv[2];
        if (v < 0.2f) return "black";
        if (s < 0.15f) return v > 0.85f ? "white" : "grey";
        String name;
        if (h < 12 || h >= 340) name = s < 0.55f ? "pink" : "red";
        else if (h < 40) name = v < 0.6f ? "brown" : "orange";
        else if (h < 70) name = v < 0.6f ? "olive" : "yellow";
        else if (h < 160) name = "green";
        else if (h < 200) name = "cyan";
        else if (h < 225) name = s < 0.7f ? "light blue" : "blue";
        else if (h < 260) name = "blue";
        else if (h < 300) name = "purple";
        else name = "pink";
        if (v < 0.55f && !name.equals("brown") && !name.equals("olive")) name = "dark " + name;
        return name;
    }

    /** The game's colour palette: an int[] RGB array held by a k41 field of the game. */
    static int[] palette(Object game) {
        Class<?> k41 = Ref.cls("k41");
        if (k41 == null) return null;
        for (Field f : Ref.fieldsOfType(game.getClass(), k41, Ref.cls("q51"))) {
            try {
                Object k = f.get(game);
                Object b = Ref.get(k, "b");
                if (b instanceof int[]) return (int[]) b;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    static String colour(int[] pal, int index) {
        if (pal == null || index < 0 || index >= pal.length) return "colour " + (index + 1);
        return colorName(pal[index]);
    }

    static String pos(int r, int c) { return "row " + (r + 1) + ", column " + (c + 1); }

    /** A cell button: taps the cell, then says what it shows afterwards. */
    static Runnable tapThenSay(Screens s, Guide g, RectF r, java.util.function.Supplier<String> after) {
        return () -> {
            Touch.tap(s.view(), r.centerX(), r.centerY());
            if (after != null) UI.postDelayed(() -> {
                String t = after.get();
                if (t != null) g.say(t);
            }, 220);
        };
    }

    /** Speaks a time bar that fills up toward the end (R0 grows to b). */
    static final class RisingTime {
        private boolean low, veryLow;
        void reset() { low = veryLow = false; }
        void check(Guide g, Object game, String field, boolean rising) {
            float max = Guide.width(game);
            if (max <= 0) return;
            float v = Ref.f(game, field, rising ? 0 : max) / max;
            float left = rising ? 1 - v : v;
            if (left > 0.4f) { low = false; veryLow = false; }
            if (left < 0.12f && !veryLow) { veryLow = low = true; g.say("Time almost up"); }
            else if (left < 0.3f && !low) { low = true; g.say("Time low"); }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Sad Tap (l03): s1 l41[36] 6x6, active rows v1..w1 cols x1..y1, origin f1/h1, cell o1 x p1,
    // l41.h0 = sad. Time bar R0 rising to b.
    // ---------------------------------------------------------------------------------------------
    static final class SadTap extends Guide {
        final RisingTime time = new RisingTime();
        @Override String hint() {
            return "Swipe through the Pous and double tap the sad ones. Each is labelled sad or happy. Tapping a happy Pou costs time.";
        }
        @Override boolean direct() { return false; }
        @Override void reset(Object g) { time.reset(); }
        @Override void frame(Object g) { time.check(this, g, "R0", true); }

        @Override void items(Object g, Screens s) {
            Object[] cells = arr(g, "s1");
            int cols = Ref.i(g, "d1", 6);
            int r0 = Ref.i(g, "v1", 0), r1 = Ref.i(g, "w1", 5), c0 = Ref.i(g, "x1", 0), c1 = Ref.i(g, "y1", 5);
            float left = Ref.f(g, "f1", 0), top = Ref.f(g, "h1", 0), w = Ref.f(g, "o1", 180), h = Ref.f(g, "p1", 180);
            int sad = 0;
            for (int r = r0; r <= r1; r++) for (int c = c0; c <= c1; c++) {
                int i = r * cols + c;
                if (i >= cells.length) continue;
                boolean isSad = Ref.b(cells[i], "h0");
                if (isSad) sad++;
                RectF rect = rect(left + c * w, top + r * h, w, h);
                Screens.Item it = s.actionButton("cell" + i, isSad ? "Sad" : "happy", rect, tapThenSay(s, this, rect, null));
                it.state = pos(r - r0, c - c0);
            }
            s.info("left", sad + " sad left", rect(0, top - 80, width(g), 60));
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Pou Sounds (dn2): X0 um2[4] (0 top-left red, 1 top-right green, 2 bottom-left blue,
    // 3 bottom-right yellow), Q0 sequence, R0 index, S0 = the game is playing it.
    // ---------------------------------------------------------------------------------------------
    static final class PouSounds extends Guide {
        static final String[] NAMES = {"Red", "Green", "Blue", "Yellow"};
        private boolean wasPlaying;
        private int lastIndex = -1;

        @Override String hint() {
            return "Listen: each colour is spoken as the game plays it. When it says your turn, double tap the colours in the same order. "
                    + "Red is top left, green top right, blue bottom left, yellow bottom right.";
        }
        @Override boolean direct() { return false; }
        @Override void reset(Object g) { wasPlaying = false; lastIndex = -1; }

        @Override void frame(Object g) {
            boolean playing = Ref.b(g, "S0");
            int idx = Ref.i(g, "R0", 0);
            Object seq = Ref.get(g, "Q0");
            if (playing && idx != lastIndex && idx > 0 && seq instanceof List) {
                try {
                    Object v = ((List<?>) seq).get(idx - 1);
                    if (v instanceof Integer && (Integer) v >= 0 && (Integer) v < 4) say(NAMES[(Integer) v]);
                } catch (Throwable ignored) {}
            }
            if (wasPlaying && !playing && seq instanceof List) say("Your turn. " + ((List<?>) seq).size() + " colours.");
            lastIndex = idx;
            wasPlaying = playing;
        }

        @Override void items(Object g, Screens s) {
            Object[] pous = arr(g, "X0");
            float halfW = width(g) / 4, halfH = 258;
            boolean playing = Ref.b(g, "S0");
            for (int i = 0; i < pous.length && i < 4; i++) {
                float x = Ref.f(pous[i], "d", 0), y = Ref.f(pous[i], "e", 0);
                RectF r = new RectF(x - halfW, y - halfH, x + halfW, y + halfH);
                Screens.Item it = s.tapButton("pad" + i, NAMES[i], r);
                if (playing) it.state = "listen";
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Find Pou (mw0): T0 h04 cups, V0 cups in play, b1 = cup hiding Pou, N0 phase (0 your tap,
    // 2 showing Pou, 3 shuffling). Tap y = W0 + Z0, slot centre x = (b / V0) * (i + 0.5).
    // ---------------------------------------------------------------------------------------------
    static final class FindPou extends Guide {
        private Synth.Tone follow;
        private int lastPhase = -1;

        @Override String hint() {
            return "Pou hides under a cup and the cups are shuffled. While they move, a tone follows the cup with Pou in it, "
                    + "from left to right. When the tone stops, double tap that cup. Cups are numbered from the left.";
        }
        @Override boolean direct() { return false; }
        @Override void reset(Object g) { lastPhase = -1; }
        @Override void stop() { if (follow != null) follow.amp = 0; }

        @Override void frame(Object g) {
            if (follow == null) { follow = synth.tone(); follow.bright = 0.4f; follow.freq = 523; }
            int phase = Ref.i(g, "N0", 0);
            Object[] cups = arr(g, "T0");
            int pou = Ref.i(g, "b1", 0);
            if ((phase == 2 || phase == 3) && pou >= 0 && pou < cups.length) {
                follow.pan = pan(ActionGuides.cx(cups[pou]), width(g));
                follow.amp = 0.1f;
            } else {
                follow.amp = 0;
            }
            if (phase != lastPhase) {
                int n = Ref.i(g, "V0", 3);
                if (phase == 2) say("Pou is under cup " + (pou + 1) + " of " + n);
                else if (phase == 3) say("Shuffling");
                else if (phase == 0 && lastPhase == 3) say("Which cup?");
                lastPhase = phase;
            }
        }

        @Override void items(Object g, Screens s) {
            if (Ref.i(g, "N0", 0) != 0) return;
            int n = Ref.i(g, "V0", 3);
            float slot = width(g) / Math.max(1, n), y = Ref.f(g, "W0", 0) + Ref.f(g, "Z0", 0);
            for (int i = 0; i < n; i++) {
                RectF r = new RectF(slot * i, y - 150, slot * (i + 1), y + 150);
                s.tapButton("cup" + i, "Cup " + (i + 1), r);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Match Tap (tx1): r1 l41[42] 7 rows (b1) x 6 cols (c1), origin e1/g1, cell n1 x o1, X colour.
    // Groups of 3+ same-coloured neighbours vanish. Time bar R0 rising to b.
    // ---------------------------------------------------------------------------------------------
    static final class MatchTap extends Guide {
        final RisingTime time = new RisingTime();
        @Override String hint() {
            return "Each Pou is labelled with its colour and the size of its group of touching same-coloured Pous. "
                    + "Double tap any Pou in a group of 3 or more. Smaller groups cost time.";
        }
        @Override boolean direct() { return false; }
        @Override void reset(Object g) { time.reset(); }
        @Override void frame(Object g) { time.check(this, g, "R0", true); }

        @Override void items(Object g, Screens s) {
            Object[] cells = arr(g, "r1");
            int rows = Ref.i(g, "b1", 7), cols = Ref.i(g, "c1", 6);
            float left = Ref.f(g, "e1", 0), top = Ref.f(g, "g1", 0), w = Ref.f(g, "n1", 180), h = Ref.f(g, "o1", 162);
            int[] pal = palette(g);
            int[] colours = new int[rows * cols];
            for (int i = 0; i < colours.length; i++) colours[i] = i < cells.length ? Ref.i(cells[i], "X", -1) : -1;
            int[] group = groups(colours, rows, cols);
            for (int r = 0; r < rows; r++) for (int c = 0; c < cols; c++) {
                int i = r * cols + c;
                if (colours[i] < 0) continue;
                RectF rect = rect(left + c * w, top + r * h, w, h);
                String label = colour(pal, colours[i]) + (group[i] >= 3 ? ", group of " + group[i] : "");
                Screens.Item it = s.actionButton("cell" + i, label, rect, tapThenSay(s, this, rect, null));
                it.state = pos(r, c);
            }
        }

        static int[] groups(int[] col, int rows, int cols) {
            int[] size = new int[col.length];
            int[] seen = new int[col.length];
            int mark = 0;
            int[] stack = new int[col.length];
            List<Integer> members = new ArrayList<>();
            for (int i = 0; i < col.length; i++) {
                if (size[i] != 0 || col[i] < 0) continue;
                mark++;
                members.clear();
                int sp = 0;
                stack[sp++] = i;
                seen[i] = mark;
                while (sp > 0) {
                    int k = stack[--sp];
                    members.add(k);
                    int r = k / cols, c = k % cols;
                    int[] nb = {r > 0 ? k - cols : -1, r < rows - 1 ? k + cols : -1, c > 0 ? k - 1 : -1, c < cols - 1 ? k + 1 : -1};
                    for (int n : nb) if (n >= 0 && seen[n] != mark && col[n] == col[k]) { seen[n] = mark; stack[sp++] = n; }
                }
                for (int k : members) size[k] = members.size();
            }
            return size;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Color Tap (sz): t1 l41[36], 6 cols (a1), active rows c1..e1 cols d1..f1, origin g1/i1,
    // cell p1 x q1. A tap swaps a Pou between the two colours x1 and y1.
    // ---------------------------------------------------------------------------------------------
    static final class ColorTap extends Guide {
        final RisingTime time = new RisingTime();
        @Override String hint() {
            return "Make all Pous the same colour. Double tapping a Pou switches it between the two colours. "
                    + "The first item says how many of each colour there are: flip the smaller group.";
        }
        @Override boolean direct() { return false; }
        @Override void reset(Object g) { time.reset(); }
        @Override void frame(Object g) { time.check(this, g, "R0", true); }

        @Override void items(Object g, Screens s) {
            Object[] cells = arr(g, "t1");
            int cols = Ref.i(g, "a1", 6);
            int r0 = Ref.i(g, "c1", 0), r1 = Ref.i(g, "e1", 5), c0 = Ref.i(g, "d1", 0), c1 = Ref.i(g, "f1", 5);
            float left = Ref.f(g, "g1", 0), top = Ref.f(g, "i1", 0), w = Ref.f(g, "p1", 180), h = Ref.f(g, "q1", 180);
            int[] pal = palette(g);
            int a = Ref.i(g, "x1", 0), b = Ref.i(g, "y1", 1), na = 0, nb = 0;
            List<Runnable> later = new ArrayList<>();
            for (int r = r0; r <= r1; r++) for (int c = c0; c <= c1; c++) {
                final int i = r * cols + c;
                if (i >= cells.length) continue;
                int x = Ref.i(cells[i], "X", -1);
                if (x == a) na++; else nb++;
                final RectF rect = rect(left + c * w, top + r * h, w, h);
                final Object cell = cells[i];
                Screens.Item it = s.actionButton("cell" + i, colour(pal, x), rect,
                        tapThenSay(s, this, rect, () -> colour(pal, Ref.i(cell, "X", -1))));
                it.state = pos(r - r0, c - c0);
            }
            s.info("count", na + " " + colour(pal, a) + ", " + nb + " " + colour(pal, b), rect(0, top - 80, width(g), 60));
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Memory (a32): u1 y22[36], 6 cols (b1), active rows d1..f1 cols e1..g1, origin h1/j1, cell
    // s1 x t1. y22: O face up, T matched, S shown in the preview, R food (name via s()).
    // D1 = preview running, C1 = input allowed.
    // ---------------------------------------------------------------------------------------------
    static final class Memory extends Guide {
        private final java.util.Set<Object> previewed = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        private boolean wasPreview;
        @Override String hint() {
            return "At the start of each level the cards are shown one by one and spoken with their position. "
                    + "Then double tap two cards to turn them over; matching pairs stay open.";
        }
        @Override boolean direct() { return false; }
        @Override void reset(Object g) { previewed.clear(); wasPreview = false; }

        static String food(Object card) {
            Object name = Ref.call(Ref.get(card, "R"), "s");
            return name instanceof String ? (String) name : "card";
        }

        @Override void frame(Object g) {
            boolean preview = Ref.b(g, "D1");
            if (preview && !wasPreview) previewed.clear();
            wasPreview = preview;
            if (!preview) return;
            Object[] cells = arr(g, "u1");
            int cols = Ref.i(g, "b1", 6), r0 = Ref.i(g, "d1", 0), c0 = Ref.i(g, "e1", 0);
            for (int i = 0; i < cells.length; i++) {
                Object c = cells[i];
                if (c == null || !Ref.b(c, "O") || previewed.contains(c)) continue;
                previewed.add(c);
                say(food(c) + ", " + pos(i / cols - r0, i % cols - c0));
            }
        }

        @Override void items(Object g, Screens s) {
            Object[] cells = arr(g, "u1");
            int cols = Ref.i(g, "b1", 6);
            int r0 = Ref.i(g, "d1", 0), r1 = Ref.i(g, "f1", 5), c0 = Ref.i(g, "e1", 0), c1 = Ref.i(g, "g1", 5);
            float left = Ref.f(g, "h1", 0), top = Ref.f(g, "j1", 0), w = Ref.f(g, "s1", 180), h = Ref.f(g, "t1", 180);
            for (int r = r0; r <= r1; r++) for (int c = c0; c <= c1; c++) {
                int i = r * cols + c;
                if (i >= cells.length || cells[i] == null) continue;
                final Object card = cells[i];
                final RectF rect = rect(left + c * w, top + r * h, w, h);
                String label = Ref.b(card, "T") ? "Matched " + food(card) : Ref.b(card, "O") ? food(card) : "Hidden";
                Screens.Item it = s.actionButton("card" + i, label, rect,
                        tapThenSay(s, this, rect, () -> Ref.b(card, "O") ? food(card) : null));
                it.state = pos(r - r0, c - c0);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Sudoku (qq3): f1 lq3[81] (b g04[9] digits present, j given, m conflict), board left S0, top U0,
    // column pitch c1, row pitch d1, board height e1, bottom V0; palette h1 pq3[9], selected i1.
    // ---------------------------------------------------------------------------------------------
    static final class Sudoku extends Guide {
        @Override String hint() {
            return "First pick a number from the number buttons below the board, then double tap empty cells to write it. "
                    + "Double tap a cell that has the selected number to erase it. Writing a second number into a cell adds a note.";
        }
        @Override boolean direct() { return false; }

        static String digits(Object cell) {
            Object[] b = arr(cell, "b");
            StringBuilder sb = new StringBuilder();
            for (int d = 0; d < b.length; d++) if (b[d] != null) { if (sb.length() > 0) sb.append(' '); sb.append(d + 1); }
            return sb.toString();
        }

        static String describe(Object cell) {
            String d = digits(cell);
            String v;
            if (d.isEmpty()) v = "empty";
            else if (Ref.b(cell, "j")) v = d + ", given";
            else if (d.contains(" ")) v = "notes " + d;
            else v = d;
            if (Ref.b(cell, "m")) v += ", conflict";
            return v;
        }

        @Override void items(Object g, Screens s) {
            Object[] cells = arr(g, "f1");
            float left = Ref.f(g, "S0", 0), top = Ref.f(g, "U0", 0), cw = Ref.f(g, "c1", 100), ch = Ref.f(g, "d1", 100);
            float boardH = Ref.f(g, "e1", ch * 9), bottom = Ref.f(g, "V0", top + boardH + 200);
            Object selected = Ref.get(g, "i1");
            Object[] pal = arr(g, "h1");
            for (int i = 0; i < pal.length && i < 9; i++) {
                RectF r = rect(left + i * cw, top + boardH, cw, bottom - top - boardH);
                Screens.Item it = s.tapButton("num" + i, "Number " + (i + 1), r);
                if (pal[i] == selected) it.state = "selected";
            }
            for (int i = 0; i < cells.length && i < 81; i++) {
                final Object cell = cells[i];
                int r = i / 9, c = i % 9;
                final RectF rect = rect(left + c * cw, top + r * ch, cw, ch);
                Screens.Item it = s.actionButton("c" + i, describe(cell), rect, tapThenSay(s, this, rect, () -> describe(cell)));
                it.state = pos(r, c) + ", block " + (r / 3 * 3 + c / 3 + 1);
            }
        }
    }

    /** Label for a Tic Tac Pou / Four Pous board cell (wu3: n row, o column, p 0 empty / 1 / 2). */
    static String boardCell(Object cell, Object panel) {
        int me = Ref.i(Ref.get(panel, "U"), "d", 1);
        int v = Ref.i(cell, "p", 0);
        String who = v == 0 ? "empty" : v == me ? "you" : "opponent";
        return String.format(Locale.US, "%s, row %d, column %d", who, Ref.i(cell, "n", 0) + 1, Ref.i(cell, "o", 0) + 1);
    }
}
