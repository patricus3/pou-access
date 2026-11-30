package pouaccess;

import android.graphics.RectF;

import java.util.ArrayList;
import java.util.List;

/**
 * Grid games normally played by dragging. Cells are virtual buttons; the player picks cells and the
 * guide performs the drag. See notes/grid-drag-games.md for the fields.
 */
final class DragGuides {
    private DragGuides() {}

    static void registerAll() {
        Games.add(4, new ColorMatch());
        Games.add(14, new Connect());
        Games.add(23, new WordFind());
        Games.add(30, new FoodSwap());
        Games.add(32, new Connect2());
    }

    static Object[] arr(Object o, String f) { return ActionGuides.arr(o, f); }

    /** Grid geometry read from the game: cell (r, c) = [left + c*w, top + r*h, w, h]. */
    static final class Grid {
        int rows, cols;
        float left, top, w, h;
        RectF cell(int r, int c) { return Guide.rect(left + c * w, top + r * h, w, h); }
        float[] centre(int i) { RectF r = cell(i / cols, i % cols); return new float[]{r.centerX(), r.centerY()}; }
        boolean adjacent(int a, int b) {
            int ra = a / cols, ca = a % cols, rb = b / cols, cb = b % cols;
            return Math.abs(ra - rb) + Math.abs(ca - cb) == 1;
        }
    }

    static Grid grid(Object g, String rows, String cols, String left, String top, String w, String h, int defRows, int defCols) {
        Grid gr = new Grid();
        gr.rows = Ref.i(g, rows, defRows);
        gr.cols = Ref.i(g, cols, defCols);
        gr.left = Ref.f(g, left, 0);
        gr.top = Ref.f(g, top, 0);
        gr.w = Ref.f(g, w, 100);
        gr.h = Ref.f(g, h, 100);
        return gr;
    }

    /**
     * Picking cells one by one for a path: a cell next to the last one extends the path, the last one
     * again removes it, anything else starts a new path there.
     */
    abstract static class PathGuide extends Guide {
        final List<Integer> path = new ArrayList<>();
        Grid last;

        @Override boolean direct() { return false; }
        @Override void reset(Object g) { path.clear(); }

        abstract Grid grid(Object g);
        abstract String label(Object g, int index);
        /** Whether this cell may follow the previous one in a path (besides being next to it). */
        boolean canFollow(Object g, int prev, int next) { return true; }
        String drawLabel() { return "Draw path"; }

        void pick(Object g, int i) {
            Grid gr = last;
            if (gr == null) return;
            if (!path.isEmpty() && path.get(path.size() - 1) == i) {
                path.remove(path.size() - 1);
                say("Removed. " + path.size() + " picked");
                return;
            }
            if (path.isEmpty() || (gr.adjacent(path.get(path.size() - 1), i) && canFollow(g, path.get(path.size() - 1), i)
                    && (!path.contains(i) || closes(i)))) {
                path.add(i);
                say(path.size() == 1 ? "Start" : path.size() + " picked");
            } else {
                path.clear();
                path.add(i);
                say("Not next to the last one. New path started here");
            }
        }

        /** Whether going back onto an earlier cell is allowed (closing a loop). */
        boolean closes(int i) { return false; }

        void draw(Object g) {
            Grid gr = last;
            if (gr == null || path.isEmpty()) return;
            float[][] pts = new float[path.size()][];
            for (int k = 0; k < path.size(); k++) pts[k] = gr.centre(path.get(k));
            path.clear();
            Touch.path(access == null ? null : viewOf(), pts);
        }

        android.view.View viewOf() { return view; }
        android.view.View view;

        @Override void items(Object g, Screens s) {
            view = s.view();
            Grid gr = grid(g);
            last = gr;
            int n = gr.rows * gr.cols;
            if (!path.isEmpty()) {
                s.actionButton("draw", drawLabel() + " through " + path.size() + " cells", Guide.rect(0, gr.top - 120, width(g) / 2, 110), () -> draw(g));
                s.actionButton("clearpath", "Clear picked cells", Guide.rect(width(g) / 2, gr.top - 120, width(g) / 2, 110), () -> { path.clear(); say("Cleared"); });
            }
            for (int i = 0; i < n; i++) {
                final int idx = i;
                String l = label(g, i);
                if (l == null) continue;
                RectF r = gr.cell(i / gr.cols, i % gr.cols);
                Screens.Item it = s.actionButton("cell" + i, l, r, () -> pick(g, idx));
                int p = path.indexOf(i);
                it.state = (p >= 0 ? "picked " + (p + 1) + ", " : "") + GridGuides.pos(i / gr.cols, i % gr.cols);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 4 Color Match (oz): r1 l41[] 7 x 6, left e1 top g1 cell n1 x o1. Drag a row or column; it
    // shifts cyclically. C1 = resolving (input locked). I1 = refresh button. R0 fills to b = lost.
    // ---------------------------------------------------------------------------------------------
    static final class ColorMatch extends Guide {
        int selected = -1;
        final GridGuides.RisingTime time = new GridGuides.RisingTime();

        @Override String hint() {
            return "Double tap a Pou to pick it; then use the slide buttons to move its row or column by one step. "
                    + "Rows and columns wrap around. A move only counts if it lines up 3 or more touching Pous of one colour. "
                    + "Each Pou is labelled with its colour and the size of its group.";
        }
        @Override boolean direct() { return false; }
        @Override void reset(Object g) { selected = -1; time.reset(); }
        @Override void frame(Object g) { time.check(this, g, "R0", true); }

        @Override void items(Object g, Screens s) {
            Grid gr = grid(g, "b1", "c1", "e1", "g1", "n1", "o1", 7, 6);
            Object[] cells = arr(g, "r1");
            int[] pal = GridGuides.palette(g);
            int[] col = new int[gr.rows * gr.cols];
            for (int i = 0; i < col.length; i++) col[i] = i < cells.length ? Ref.i(cells[i], "X", -1) : -1;
            int[] group = GridGuides.MatchTap.groups(col, gr.rows, gr.cols);
            boolean locked = Ref.b(g, "C1");
            if (selected >= 0 && selected < col.length) {
                final int r = selected / gr.cols, c = selected % gr.cols;
                float y = gr.top - 120;
                float q = width(g) / 4;
                s.actionButton("rowleft", "Slide row " + (r + 1) + " left", Guide.rect(0, y, q, 110), () -> slide(s, gr, r, c, 0, -1));
                s.actionButton("rowright", "Slide row " + (r + 1) + " right", Guide.rect(q, y, q, 110), () -> slide(s, gr, r, c, 0, 1));
                s.actionButton("colup", "Slide column " + (c + 1) + " up", Guide.rect(2 * q, y, q, 110), () -> slide(s, gr, r, c, -1, 0));
                s.actionButton("coldown", "Slide column " + (c + 1) + " down", Guide.rect(3 * q, y, q, 110), () -> slide(s, gr, r, c, 1, 0));
            }
            if (locked) s.info("busy", "Wait, Pous are falling", Guide.rect(0, gr.top - 230, width(g), 100));
            for (int i = 0; i < col.length; i++) {
                if (col[i] < 0) continue;
                final int idx = i;
                RectF r = gr.cell(i / gr.cols, i % gr.cols);
                String label = GridGuides.colour(pal, col[i]) + (group[i] >= 2 ? ", group of " + group[i] : "");
                Screens.Item it = s.actionButton("cell" + i, label, r, () -> { selected = idx; say("Picked. Slide buttons are at the top"); });
                it.state = (i == selected ? "picked, " : "") + GridGuides.pos(i / gr.cols, i % gr.cols);
            }
            Object refresh = Ref.get(g, "I1");
            int uses = Ref.i(g, "K1", 0);
            if (uses > 0) {
                RectF rr = Screens.rectOf(refresh);
                if (rr != null && rr.width() > 1) s.tapButton("refresh", "Shuffle, " + uses + " left", rr);
            }
        }

        /** Slides a row (dc = +-1) or column (dr = +-1) by one cell: press, move one cell straight, release. */
        void slide(Screens s, Grid gr, int r, int c, int dr, int dc) {
            int sr = dr == 0 ? r : (dr > 0 ? 0 : gr.rows - 1);
            int sc = dc == 0 ? c : (dc > 0 ? 0 : gr.cols - 1);
            RectF start = gr.cell(sr, sc);
            float x = start.centerX(), y = start.centerY();
            float[][] pts = {{x, y}, {x + dc * gr.w * 0.5f, y + dr * gr.h * 0.5f}, {x + dc * gr.w, y + dr * gr.h}, {x + dc * gr.w, y + dr * gr.h}};
            Touch.path(s.view(), pts);
            selected = -1;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 14 Connect (u20): t1 s20[], d1 rows, e1 cols, left g1 top i1 cell p1 x q1. s20.X colour or -1,
    // b0 = endpoint. Join the two endpoints of each colour; fill every cell.
    // ---------------------------------------------------------------------------------------------
    static final class Connect extends PathGuide {
        @Override String hint() {
            return "Connect the two Pous of each colour with a line, and fill every square. Double tap a Pou to start, then double tap "
                    + "the squares next to each other along the way, ending on the other Pou of that colour, and choose Draw line. "
                    + "Squares are labelled with their colour: Pou means an end, line means part of a line.";
        }
        @Override String drawLabel() { return "Draw line"; }
        final GridGuides.RisingTime time = new GridGuides.RisingTime();
        @Override void reset(Object g) { super.reset(g); time.reset(); }
        @Override void frame(Object g) { time.check(this, g, "R0", false); }

        @Override Grid grid(Object g) { return DragGuides.grid(g, "d1", "e1", "g1", "i1", "p1", "q1", 5, 5); }

        @Override String label(Object g, int i) {
            Object[] cells = arr(g, "t1");
            if (i >= cells.length) return null;
            int x = Ref.i(cells[i], "X", -1);
            if (x < 0) return "empty";
            String c = GridGuides.colour(GridGuides.palette(g), x);
            return Ref.b(cells[i], "b0") ? c + " Pou" : c + " line";
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 23 Word Find (zc4): t1 yc4[] c1 rows x d1 cols, left f1, grid top i1, cell p1 x q1, letter j0.
    // B1 = the word's letters. Trace touching letters (no diagonals).
    // ---------------------------------------------------------------------------------------------
    static final class WordFind extends PathGuide {
        private String lastWord;
        final GridGuides.RisingTime time = new GridGuides.RisingTime();

        @Override String hint() {
            return "Find the word in the grid of letters. Double tap its letters in order, each one next to the last, up, down, left or right, "
                    + "then choose Trace word. The word is the first item.";
        }
        @Override String drawLabel() { return "Trace word"; }
        @Override void reset(Object g) { super.reset(g); lastWord = null; time.reset(); }

        static String word(Object g) {
            Object[] l = arr(g, "B1");
            StringBuilder sb = new StringBuilder();
            for (Object o : l) if (o instanceof String) sb.append(o);
            return sb.toString();
        }

        @Override void frame(Object g) {
            String w = word(g);
            if (!w.isEmpty() && !w.equals(lastWord)) {
                lastWord = w;
                path.clear();
                say("Find " + w + ", spelled " + String.join(" ", w.split("")));
            }
            time.check(this, g, "R0", false);
        }

        @Override Grid grid(Object g) { return DragGuides.grid(g, "c1", "d1", "f1", "i1", "p1", "q1", 5, 5); }

        @Override String label(Object g, int i) {
            Object[] cells = arr(g, "t1");
            if (i >= cells.length) return null;
            Object l = Ref.get(cells[i], "j0");
            return l instanceof String ? (String) l : "?";
        }

        @Override void items(Object g, Screens s) {
            String w = word(g);
            if (!w.isEmpty()) {
                Screens.Item it = s.info("word", "Word: " + w + ", " + String.join(" ", w.split("")), Guide.rect(0, Ref.f(g, "h1", 200), width(g), 100));
                it.heading = true;
            }
            super.items(g, s);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 32 Connect 2 (q20): v1 p20[] 6 x 6, left i1 top k1 cell r1 x s1, X colour. Chain touching Pous
    // of one colour; going back to a picked Pou closes a loop, which clears that whole colour.
    // ---------------------------------------------------------------------------------------------
    static final class Connect2 extends PathGuide {
        @Override String hint() {
            return "Connect two or more touching Pous of the same colour to clear them. Double tap them one after another, up, down, left or right, "
                    + "then choose Connect. End on a Pou you already picked to close a loop: that clears every Pou of that colour. "
                    + "Each Pou is labelled with its colour and how many same-coloured Pous touch it.";
        }
        @Override String drawLabel() { return "Connect"; }
        final GridGuides.RisingTime time = new GridGuides.RisingTime();
        @Override void reset(Object g) { super.reset(g); time.reset(); }
        @Override void frame(Object g) { time.check(this, g, "R0", false); }

        @Override Grid grid(Object g) { return DragGuides.grid(g, "d1", "e1", "i1", "k1", "r1", "s1", 6, 6); }

        int colourAt(Object g, int i) {
            Object[] cells = arr(g, "v1");
            return i < cells.length ? Ref.i(cells[i], "X", -1) : -1;
        }

        @Override boolean canFollow(Object g, int prev, int next) { return colourAt(g, prev) == colourAt(g, next); }

        @Override boolean closes(int i) { return path.size() >= 4 && i != path.get(path.size() - 2); }

        @Override String label(Object g, int i) {
            Grid gr = last;
            int x = colourAt(g, i);
            if (x < 0) return null;
            int same = 0;
            if (gr != null) {
                int r = i / gr.cols, c = i % gr.cols;
                int[][] nb = {{r - 1, c}, {r + 1, c}, {r, c - 1}, {r, c + 1}};
                for (int[] p : nb) {
                    if (p[0] < 0 || p[1] < 0 || p[0] >= gr.rows || p[1] >= gr.cols) continue;
                    if (colourAt(g, p[0] * gr.cols + p[1]) == x) same++;
                }
            }
            return GridGuides.colour(GridGuides.palette(g), x) + (same > 0 ? ", " + same + " touching" : "");
        }

        @Override void items(Object g, Screens s) {
            last = grid(g);
            super.items(g, s);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 30 Food Swap (yz0): x1 uz0[] 9 x 9, left f1 top h1 cell t1 x u1. uz0.Q food type, R piece
    // (wz0: P/Q striped, R bomb, U colour bomb, V lollipop), S empty, V lock, W ice, T/U rings.
    // The game swaps by tapping one food then a neighbour. K1 = tapped food, H1 = hint pair.
    // ---------------------------------------------------------------------------------------------
    static final class FoodSwap extends Guide {
        static final String[] FOODS = {"tomato", "water", "broccoli", "burger", "cupcake", "corn", "jelly beans", "lollipop"};
        final GameGuides.TimeBar time = new GameGuides.TimeBar();

        @Override String hint() {
            return "Swap two neighbouring foods to make a line of 3 or more of the same food. Double tap one food, then a food next to it. "
                    + "Ring levels: clear the foods on rings. Lollipop levels: bring lollipops down to the bottom row. "
                    + "The Hint item names a good swap.";
        }
        @Override boolean direct() { return false; }
        @Override void reset(Object g) { time.reset(); }
        @Override void frame(Object g) { time.check(this, g, "U0"); }

        static String describe(Object cell) {
            if (Ref.b(cell, "S")) return "empty";
            Object piece = Ref.get(cell, "R");
            int type = GameGuides.counter(Ref.get(cell, "Q"));
            StringBuilder sb = new StringBuilder();
            if (Ref.b(piece, "U")) sb.append("colour bomb");
            else if (Ref.b(piece, "V")) sb.append("lollipop");
            else {
                sb.append(type >= 0 && type < FOODS.length ? FOODS[type] : "food");
                if (Ref.b(piece, "P")) sb.append(", striped, clears row");
                if (Ref.b(piece, "Q")) sb.append(", striped, clears column");
                if (Ref.b(piece, "R")) sb.append(", bomb");
            }
            if (Ref.b(cell, "W")) sb.insert(0, "ice over ");
            if (Ref.b(cell, "V")) sb.append(", locked");
            if (Ref.b(cell, "U")) sb.append(", double ring");
            else if (Ref.b(cell, "T")) sb.append(", ring");
            if (Ref.b(piece, "a0")) sb.append(", coin");
            return sb.toString();
        }

        @Override void items(Object g, Screens s) {
            Grid gr = grid(g, "b1", "c1", "f1", "h1", "t1", "u1", 9, 9);
            Object[] cells = arr(g, "x1");
            Object selected = Ref.get(g, "K1");
            boolean idle = Ref.i(g, "M1", 1) == Ref.i(g, "N1", 1);
            String goal = Screens.text(Ref.get(g, "g2"));
            if (goal != null) s.info("goal", (Ref.b(g, "j2") ? "Rings " : "Lollipops ") + goal, Guide.rect(0, gr.top - 120, width(g) / 2, 110));
            Object[] hint = arr(g, "H1");
            if (hint.length == 2 && hint[0] != null && hint[1] != null) {
                final String h = "Swap " + describe(hint[0]) + " at " + GridGuides.pos(Ref.i(hint[0], "O", 0), Ref.i(hint[0], "P", 0))
                        + " with " + describe(hint[1]) + " at " + GridGuides.pos(Ref.i(hint[1], "O", 0), Ref.i(hint[1], "P", 0));
                s.actionButton("hint", "Hint", Guide.rect(width(g) / 2, gr.top - 120, width(g) / 2, 110), () -> say(h));
            }
            if (!idle) s.info("busy", "Wait, foods are moving", Guide.rect(0, gr.top - 230, width(g), 100));
            for (int i = 0; i < cells.length && i < gr.rows * gr.cols; i++) {
                final Object cell = cells[i];
                final RectF r = gr.cell(i / gr.cols, i % gr.cols);
                Screens.Item it = s.actionButton("cell" + i, describe(cell), r, GridGuides.tapThenSay(s, this, r,
                        () -> Ref.get(g, "K1") == cell ? "Selected" : null));
                it.state = (cell == selected ? "selected, " : "") + GridGuides.pos(i / gr.cols, i % gr.cols);
            }
        }
    }
}
