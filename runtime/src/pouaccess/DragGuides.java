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
        /** Whether this cell may start a new path. */
        boolean canStart(Object g, int index) { return true; }
        /** Spoken message when starting on a disallowed cell. */
        String badStartMessage() { return "Can't start here"; }
        /** Whether this cell may follow the previous one in a path (besides being next to it). */
        boolean canFollow(Object g, int prev, int next) { return true; }
        /** Optional custom speech when a cell is successfully added to the path (null = default). */
        String pickedMessage(Object g, int index) { return null; }
        /** Called shortly after Touch.path finishes releasing. */
        void onPathDone(Object g, int beforeScore, int startCell) {}
        String drawLabel() { return "Draw path"; }

        void pick(Object g, int i) {
            Grid gr = last;
            if (gr == null) return;
            if (!path.isEmpty() && path.get(path.size() - 1) == i) {
                path.remove(path.size() - 1);
                say("Removed. " + path.size() + " picked");
                return;
            }
            if (path.isEmpty()) {
                if (!canStart(g, i)) {
                    say(badStartMessage());
                    return;
                }
                path.add(i);
                String custom = pickedMessage(g, i);
                say(custom != null ? custom : "Start");
                return;
            }
            int prev = path.get(path.size() - 1);
            if (gr.adjacent(prev, i) && canFollow(g, prev, i) && (!path.contains(i) || closes(i))) {
                path.add(i);
                String custom = pickedMessage(g, i);
                say(custom != null ? custom : path.size() + " picked");
            } else if (!canStart(g, i)) {
                say(badStartMessage());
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
            final int beforeScore = score(g);
            final int startCell = path.get(0);
            float[][] pts = new float[path.size()][];
            for (int k = 0; k < path.size(); k++) pts[k] = gr.centre(path.get(k));
            path.clear();
            Touch.path(access == null ? null : viewOf(), pts, () -> onPathDone(g, beforeScore, startCell));
        }

        android.view.View viewOf() { return view; }
        android.view.View view;

        @Override void items(Object g, Screens s) {
            view = s.view();
            Grid gr = grid(g);
            last = gr;
            if (gr.rows <= 0 || gr.cols <= 0) return;
            int n = gr.rows * gr.cols;
            float barY = Math.max(175, gr.top - 120);
            if (!path.isEmpty()) {
                s.actionButton("draw", drawLabel() + " through " + path.size() + " cells", Guide.rect(0, barY, width(g) / 2, 110), () -> draw(g));
                s.actionButton("clearpath", "Clear picked cells", Guide.rect(width(g) / 2, barY, width(g) / 2, 110), () -> { path.clear(); say("Cleared"); });
            }
            for (int i = 0; i < n; i++) {
                final int idx = i;
                String l = label(g, i);
                if (l == null) continue;
                RectF r = gr.cell(i / gr.cols, i % gr.cols);
                Screens.Item it = s.actionButton("cell" + i, l + ", " + GridGuides.pos(i / gr.cols, i % gr.cols), r, () -> pick(g, idx));
                int p = path.indexOf(i);
                if (p >= 0) it.state = "picked " + (p + 1);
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

        static final class SlideMove {
            final boolean isRow;
            final int line; // row or col index
            final int shift; // positive = right/down, negative = left/up
            final int matched;
            final int colour; // primary matched colour index, or -1
            final boolean coin;
            SlideMove(boolean isRow, int line, int shift, int matched, int colour, boolean coin) {
                this.isRow = isRow; this.line = line; this.shift = shift; this.matched = matched; this.colour = colour; this.coin = coin;
            }
            String label(int[] pal) {
                String dir = isRow ? (shift > 0 ? "right" : "left") : (shift > 0 ? "down" : "up");
                int steps = Math.abs(shift);
                String base = isRow
                        ? ("Slide row " + (line + 1) + " " + dir + (steps > 1 ? " " + steps : ""))
                        : ("Slide column " + (line + 1) + " " + dir + (steps > 1 ? " " + steps : ""));
                if (matched > 0) {
                    base += colour >= 0 ? (", matches " + matched + " " + GridGuides.colour(pal, colour)) : (", matches " + matched);
                }
                if (coin) base += ", coin";
                return base;
            }
        }

        @Override String hint() {
            return "Matching slides are listed at the top, best first: double tap one to slide that row or column. "
                    + "You can also double tap any Pou below to pick it, then use the slide buttons at the top to move its row or column. "
                    + "Rows and columns wrap around. A move only counts if it lines up 3 or more touching Pous of one colour.";
        }
        @Override boolean direct() { return false; }
        @Override void reset(Object g) { selected = -1; time.reset(); }
        @Override void frame(Object g) { time.check(this, g, "R0", true); }

        static int[] simulateShift(int[] col, int rows, int cols, boolean isRow, int line, int shift) {
            int[] out = col.clone();
            if (isRow) {
                int base = line * cols;
                for (int c = 0; c < cols; c++) {
                    int src = ((c - shift) % cols + cols) % cols;
                    out[base + c] = col[base + src];
                }
            } else {
                for (int r = 0; r < rows; r++) {
                    int src = ((r - shift) % rows + rows) % rows;
                    out[r * cols + line] = col[src * cols + line];
                }
            }
            return out;
        }

        static boolean[] simulateCoins(boolean[] coins, int rows, int cols, boolean isRow, int line, int shift) {
            boolean[] out = coins.clone();
            if (isRow) {
                int base = line * cols;
                for (int c = 0; c < cols; c++) {
                    int src = ((c - shift) % cols + cols) % cols;
                    out[base + c] = coins[base + src];
                }
            } else {
                for (int r = 0; r < rows; r++) {
                    int src = ((r - shift) % rows + rows) % rows;
                    out[r * cols + line] = coins[src * cols + line];
                }
            }
            return out;
        }

        static SlideMove evaluate(int[] col, boolean[] coins, int rows, int cols, boolean isRow, int line, int shift) {
            int[] shifted = simulateShift(col, rows, cols, isRow, line, shift);
            int[] groups = GridGuides.MatchTap.groups(shifted, rows, cols);
            int matched = 0;
            int bestCol = -1, bestGroup = 0;
            boolean coin = false;
            boolean[] sCoins = null;
            for (int i = 0; i < groups.length; i++) {
                if (groups[i] >= 3) {
                    matched++;
                    if (groups[i] > bestGroup) { bestGroup = groups[i]; bestCol = shifted[i]; }
                    if (!coin) {
                        if (sCoins == null) sCoins = simulateCoins(coins, rows, cols, isRow, line, shift);
                        if (sCoins[i]) coin = true;
                    }
                }
            }
            return new SlideMove(isRow, line, shift, matched, bestCol, coin);
        }

        static List<SlideMove> findMoves(int[] col, boolean[] coins, int rows, int cols) {
            List<SlideMove> out = new ArrayList<>();
            int[] rowShifts = {1, -1, 2, -2, 3};
            for (int r = 0; r < rows; r++) {
                for (int sh : rowShifts) {
                    if (Math.abs(sh) >= cols) continue;
                    SlideMove m = evaluate(col, coins, rows, cols, true, r, sh);
                    if (m.matched > 0) out.add(m);
                }
            }
            int[] colShifts = {1, -1, 2, -2, 3, -3};
            for (int c = 0; c < cols; c++) {
                for (int sh : colShifts) {
                    if (Math.abs(sh) >= rows) continue;
                    SlideMove m = evaluate(col, coins, rows, cols, false, c, sh);
                    if (m.matched > 0) out.add(m);
                }
            }
            out.sort((a, b) -> {
                if (b.matched != a.matched) return b.matched - a.matched;
                if (b.coin != a.coin) return b.coin ? 1 : -1;
                return Integer.compare(Math.abs(a.shift), Math.abs(b.shift));
            });
            return out;
        }

        @Override void items(Object g, Screens s) {
            Grid gr = grid(g, "b1", "c1", "e1", "g1", "n1", "o1", 7, 6);
            Object[] cells = arr(g, "r1");
            int[] pal = GridGuides.palette(g);
            int[] col = new int[gr.rows * gr.cols];
            boolean[] coins = new boolean[gr.rows * gr.cols];
            for (int i = 0; i < col.length; i++) {
                col[i] = i < cells.length ? Ref.i(cells[i], "X", -1) : -1;
                coins[i] = i < cells.length && Ref.b(cells[i], "c0");
            }
            int[] group = GridGuides.MatchTap.groups(col, gr.rows, gr.cols);
            boolean locked = Ref.b(g, "C1");
            float barY = Math.max(175, gr.top - 120);
            if (locked) s.info("busy", "Wait, Pous are falling", Guide.rect(0, barY, width(g), 70));

            List<SlideMove> bestMoves = locked ? new ArrayList<>() : findMoves(col, coins, gr.rows, gr.cols);

            if (selected >= 0 && selected < col.length) {
                final int r = selected / gr.cols, c = selected % gr.cols;
                List<SlideMove> selMoves = new ArrayList<>();
                selMoves.add(evaluate(col, coins, gr.rows, gr.cols, true, r, -1));
                selMoves.add(evaluate(col, coins, gr.rows, gr.cols, true, r, 1));
                for (int sh : new int[]{-2, 2, 3}) {
                    SlideMove m = evaluate(col, coins, gr.rows, gr.cols, true, r, sh);
                    if (m.matched > 0) selMoves.add(m);
                }
                selMoves.add(evaluate(col, coins, gr.rows, gr.cols, false, c, -1));
                selMoves.add(evaluate(col, coins, gr.rows, gr.cols, false, c, 1));
                for (int sh : new int[]{-2, 2, -3, 3}) {
                    SlideMove m = evaluate(col, coins, gr.rows, gr.cols, false, c, sh);
                    if (m.matched > 0) selMoves.add(m);
                }
                float q = width(g) / Math.max(1, selMoves.size());
                for (int k = 0; k < selMoves.size(); k++) {
                    final SlideMove m = selMoves.get(k);
                    s.actionButton("sel_" + (m.isRow ? "r" : "c") + m.line + "_" + m.shift, m.label(pal),
                            Guide.rect(k * q, barY, q, 100),
                            () -> slide(g, s, gr, m.isRow ? m.line : 0, m.isRow ? 0 : m.line, m.isRow ? 0 : m.shift, m.isRow ? m.shift : 0));
                }
            } else if (!locked) {
                int show = Math.min(bestMoves.size(), 6);
                if (show == 0) {
                    s.info("nomoves", "No matching moves", Guide.rect(0, barY, width(g), 70));
                } else {
                    float q = width(g) / show;
                    for (int k = 0; k < show; k++) {
                        final SlideMove m = bestMoves.get(k);
                        s.actionButton("mv" + k + "_" + (m.isRow ? "r" : "c") + m.line + "_" + m.shift, m.label(pal),
                                Guide.rect(k * q, barY, q, 100),
                                () -> slide(g, s, gr, m.isRow ? m.line : 0, m.isRow ? 0 : m.line, m.isRow ? 0 : m.shift, m.isRow ? m.shift : 0));
                    }
                }
            }

            Object refresh = Ref.get(g, "I1");
            int uses = Ref.i(g, "K1", 0);
            if (uses > 0) {
                RectF rr = Screens.rectOf(refresh);
                if (rr != null && rr.width() > 1) s.tapButton("refresh", "Shuffle, " + uses + " left", rr);
            }

            for (int i = 0; i < col.length; i++) {
                if (col[i] < 0) continue;
                final int idx = i;
                final int cr = i / gr.cols, cc = i % gr.cols;
                final String cName = GridGuides.colour(pal, col[i]);
                RectF r = gr.cell(cr, cc);
                String label = cName
                        + (group[i] >= 2 ? ", group of " + group[i] : "")
                        + (coins[i] ? ", coin" : "")
                        + ", " + GridGuides.pos(cr, cc);
                Screens.Item it = s.actionButton("cell" + i, label, r, () -> {
                    if (selected == idx) {
                        selected = -1;
                        say("Cleared");
                    } else {
                        selected = idx;
                        say("Picked " + cName + ", " + GridGuides.pos(cr, cc) + ". Slide buttons are at the top");
                    }
                });
                if (i == selected) it.state = "picked";
            }
        }

        /** Slides a row (dc != 0) or column (dr != 0) by dc/dr cells: press, drag straight, release. */
        void slide(Object g, Screens s, Grid gr, int r, int c, int dr, int dc) {
            if (Ref.b(g, "C1")) {
                say("Wait, Pous are falling");
                return;
            }
            final int beforeScore = score(g);
            int sr = dr == 0 ? r : (dr > 0 ? 0 : gr.rows - 1);
            int sc = dc == 0 ? c : (dc > 0 ? 0 : gr.cols - 1);
            RectF start = gr.cell(sr, sc);
            float x = start.centerX(), y = start.centerY();
            float tx = x + dc * gr.w, ty = y + dr * gr.h;
            float[][] pts = {
                {x, y},
                {x + dc * gr.w * 0.4f, y + dr * gr.h * 0.4f},
                {tx, ty},
                {tx, ty}
            };
            selected = -1;
            Touch.path(s.view(), pts, () -> {
                int delta = score(g) - beforeScore;
                int matchedGroups = Ref.i(g, "E1", 0);
                if (delta > 0) say("Matched " + delta);
                else if (matchedGroups > 0) say("Matched");
                else say("No match");
            });
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 14 Connect (u20): t1 s20[], d1 rows, e1 cols, left g1 top i1 cell p1 x q1. s20.X colour or -1,
    // b0 = endpoint, g0 = connected happy face. Join the two endpoints of each colour; fill every cell.
    // ---------------------------------------------------------------------------------------------
    static final class Connect extends PathGuide {
        private int lastLevel = -1;

        @Override String hint() {
            return "Connect the two Pous of each colour with a line, and fill every square. Double tap a Pou to start, then double tap "
                    + "the squares next to each other along the way, ending on the other Pou of that colour, and choose Draw line. "
                    + "Squares are labelled with their colour: Pou means an end, line means part of a line.";
        }
        @Override String drawLabel() { return "Draw line"; }
        final GridGuides.RisingTime time = new GridGuides.RisingTime();
        @Override void reset(Object g) { super.reset(g); time.reset(); lastLevel = -1; }

        @Override void frame(Object g) {
            time.check(this, g, "R0", false);
            if (Ref.b(g, "Z0")) return;
            int level = GameGuides.counter(Ref.get(g, "b1"));
            int rows = Ref.i(g, "d1", 0), cols = Ref.i(g, "e1", 0);
            if (level > 0 && rows > 0 && level != lastLevel) {
                boolean next = lastLevel > 0;
                lastLevel = level;
                path.clear();
                say((next ? "Level " + level + ", " : "") + rows + " by " + cols);
            }
        }

        @Override Grid grid(Object g) { return DragGuides.grid(g, "d1", "e1", "g1", "i1", "p1", "q1", 5, 5); }

        @Override boolean canStart(Object g, int i) {
            Object[] cells = arr(g, "t1");
            return i >= 0 && i < cells.length && Ref.i(cells[i], "X", -1) >= 0;
        }

        @Override String badStartMessage() { return "Start on a Pou or line"; }

        @Override boolean canFollow(Object g, int prev, int next) {
            Object[] cells = arr(g, "t1");
            if (path.isEmpty() || next < 0 || next >= cells.length) return false;
            int start = path.get(0);
            if (start >= cells.length) return false;
            int startCol = Ref.i(cells[start], "X", -1);
            // Stop extending once we have already reached the other endpoint of this colour.
            if (path.size() > 1 && Ref.b(cells[prev], "b0")) return false;
            if (Ref.b(cells[next], "b0") && Ref.i(cells[next], "X", -1) != startCol) return false;
            return true;
        }

        @Override String pickedMessage(Object g, int index) {
            Object[] cells = arr(g, "t1");
            if (path.size() > 1 && index < cells.length && Ref.b(cells[index], "b0")) {
                int col = Ref.i(cells[index], "X", -1);
                return "Reached " + GridGuides.colour(GridGuides.palette(g), col) + " Pou. Choose Draw line";
            }
            return null;
        }

        @Override void onPathDone(Object g, int beforeScore, int startCell) {
            if (score(g) > beforeScore) return; // level solved; frame() announces the new level
            Object[] cells = arr(g, "t1");
            if (startCell >= 0 && startCell < cells.length && Ref.b(cells[startCell], "g0")) {
                say("Connected");
            }
        }

        @Override String label(Object g, int i) {
            Object[] cells = arr(g, "t1");
            if (i >= cells.length) return null;
            int x = Ref.i(cells[i], "X", -1);
            if (x < 0) return "empty";
            String c = GridGuides.colour(GridGuides.palette(g), x);
            if (Ref.b(cells[i], "b0")) return Ref.b(cells[i], "g0") ? c + " Pou, connected" : c + " Pou";
            return c + " line";
        }

        @Override void items(Object g, Screens s) {
            if (Ref.b(g, "Z0")) return;
            Grid gr = grid(g);
            if (gr.rows <= 0 || gr.cols <= 0) return;
            Object[] cells = arr(g, "t1");
            int endpoints = 0, connectedEnds = 0, empty = 0;
            for (int i = 0; i < cells.length && i < gr.rows * gr.cols; i++) {
                int x = Ref.i(cells[i], "X", -1);
                if (x < 0) empty++;
                else if (Ref.b(cells[i], "b0")) {
                    endpoints++;
                    if (Ref.b(cells[i], "g0")) connectedEnds++;
                }
            }
            int pairs = endpoints / 2, done = connectedEnds / 2;
            s.info("progress", done + " of " + pairs + " connected, " + empty + " empty",
                    Guide.rect(0, Math.max(175, gr.top - 190), width(g), 60));
            super.items(g, s);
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
        static final class ChainMove {
            final List<Integer> cells;
            final int colour;
            final int clears;
            final boolean loop;
            final boolean coin;
            ChainMove(List<Integer> cells, int colour, int clears, boolean loop, boolean coin) {
                this.cells = cells; this.colour = colour; this.clears = clears; this.loop = loop; this.coin = coin;
            }
        }

        @Override String hint() {
            return "Loops and best chains are listed at the top: double tap one to connect it. "
                    + "You can also build your own path by double tapping touching Pous of the same colour below, then choosing Connect. "
                    + "Closing a loop clears every Pou of that colour.";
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

        private boolean hasLoop() {
            for (int a = 0; a < path.size(); a++) {
                for (int b = a + 1; b < path.size(); b++) if (path.get(a).equals(path.get(b))) return true;
            }
            return false;
        }

        @Override boolean canFollow(Object g, int prev, int next) { return colourAt(g, prev) == colourAt(g, next); }

        @Override boolean closes(int i) { return !hasLoop() && path.size() >= 4 && i != path.get(path.size() - 2); }

        @Override String pickedMessage(Object g, int index) {
            if (path.size() >= 5 && path.indexOf(index) != path.size() - 1) return "Loop closed. Choose Connect";
            return null;
        }

        @Override void onPathDone(Object g, int beforeScore, int startCell) {
            int delta = score(g) - beforeScore;
            if (delta > 0) say("Cleared " + delta);
        }

        @Override String label(Object g, int i) {
            Grid gr = last;
            Object[] cells = arr(g, "v1");
            int x = i < cells.length ? Ref.i(cells[i], "X", -1) : -1;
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
            boolean coin = i < cells.length && Ref.b(cells[i], "c0");
            return GridGuides.colour(GridGuides.palette(g), x)
                    + (same > 0 ? ", " + same + " touching" : "")
                    + (coin ? ", coin" : "");
        }

        static List<ChainMove> findMoves(int[] col, boolean[] coins, int rows, int cols) {
            int n = rows * cols;
            int[] totalOfCol = new int[8];
            boolean[] coinOfCol = new boolean[8];
            for (int i = 0; i < n; i++) {
                if (col[i] >= 0 && col[i] < totalOfCol.length) {
                    totalOfCol[col[i]]++;
                    if (coins[i]) coinOfCol[col[i]] = true;
                }
            }
            boolean[] seen = new boolean[n];
            List<ChainMove> out = new ArrayList<>();
            boolean[] loopFoundForCol = new boolean[8];
            for (int start = 0; start < n; start++) {
                if (seen[start] || col[start] < 0) continue;
                int cVal = col[start];
                // Gather connected component
                List<Integer> comp = new ArrayList<>();
                int[] q = new int[n];
                int qh = 0, qt = 0;
                q[qt++] = start;
                seen[start] = true;
                while (qh < qt) {
                    int u = q[qh++];
                    comp.add(u);
                    int r = u / cols, c = u % cols;
                    int[] nb = {r > 0 ? u - cols : -1, r < rows - 1 ? u + cols : -1, c > 0 ? u - 1 : -1, c < cols - 1 ? u + 1 : -1};
                    for (int v : nb) if (v >= 0 && !seen[v] && col[v] == cVal) { seen[v] = true; q[qt++] = v; }
                }
                if (comp.size() < 2) continue;
                // Check for a cycle (loop) in this component via DFS
                if (comp.size() >= 4 && cVal < loopFoundForCol.length && !loopFoundForCol[cVal]) {
                    List<Integer> loop = findCycle(comp, col, rows, cols, cVal);
                    if (loop != null) {
                        loopFoundForCol[cVal] = true;
                        out.add(new ChainMove(loop, cVal, totalOfCol[cVal], true, coinOfCol[cVal]));
                        continue;
                    }
                }
                // Find a good long simple path in this component
                List<Integer> bestPath = findLongestChain(comp, col, rows, cols, cVal);
                if (bestPath.size() >= 2) {
                    boolean hasCoin = false;
                    for (int k : bestPath) if (coins[k]) { hasCoin = true; break; }
                    out.add(new ChainMove(bestPath, cVal, bestPath.size(), false, hasCoin));
                }
            }
            out.sort((a, b) -> {
                if (b.clears != a.clears) return b.clears - a.clears;
                if (b.loop != a.loop) return b.loop ? 1 : -1;
                return b.coin == a.coin ? 0 : (b.coin ? 1 : -1);
            });
            return out;
        }

        private static List<Integer> findCycle(List<Integer> comp, int[] col, int rows, int cols, int cVal) {
            int n = rows * cols;
            int[] state = new int[n]; // 0 unvisited, 1 on stack, 2 done
            List<Integer> stack = new ArrayList<>();
            for (int u : comp) {
                if (state[u] == 0) {
                    List<Integer> cyc = dfsCycle(u, -1, col, rows, cols, cVal, state, stack);
                    if (cyc != null) return cyc;
                }
            }
            return null;
        }

        private static List<Integer> dfsCycle(int u, int parent, int[] col, int rows, int cols, int cVal, int[] state, List<Integer> stack) {
            state[u] = 1;
            stack.add(u);
            int r = u / cols, c = u % cols;
            int[] nb = {r > 0 ? u - cols : -1, r < rows - 1 ? u + cols : -1, c > 0 ? u - 1 : -1, c < cols - 1 ? u + 1 : -1};
            for (int v : nb) {
                if (v < 0 || v == parent || col[v] != cVal) continue;
                if (state[v] == 1) {
                    int idx = stack.indexOf(v);
                    if (idx >= 0 && stack.size() - idx >= 4) {
                        List<Integer> cyc = new ArrayList<>(stack.subList(idx, stack.size()));
                        cyc.add(v); // close the loop back onto v
                        return cyc;
                    }
                } else if (state[v] == 0) {
                    List<Integer> cyc = dfsCycle(v, u, col, rows, cols, cVal, state, stack);
                    if (cyc != null) return cyc;
                }
            }
            stack.remove(stack.size() - 1);
            state[u] = 2;
            return null;
        }

        private static List<Integer> findLongestChain(List<Integer> comp, int[] col, int rows, int cols, int cVal) {
            List<Integer> best = new ArrayList<>();
            boolean[] used = new boolean[rows * cols];
            List<Integer> cur = new ArrayList<>();
            int[] budget = {200}; // keep search instantaneous even on large components
            for (int u : comp) {
                if (budget[0] <= 0) break;
                dfsLongest(u, col, rows, cols, cVal, used, cur, best, budget);
            }
            return best;
        }

        private static void dfsLongest(int u, int[] col, int rows, int cols, int cVal, boolean[] used,
                                       List<Integer> cur, List<Integer> best, int[] budget) {
            if (budget[0]-- <= 0) return;
            used[u] = true;
            cur.add(u);
            if (cur.size() > best.size()) {
                best.clear();
                best.addAll(cur);
            }
            if (cur.size() < 12) {
                int r = u / cols, c = u % cols;
                int[] nb = {r > 0 ? u - cols : -1, r < rows - 1 ? u + cols : -1, c > 0 ? u - 1 : -1, c < cols - 1 ? u + 1 : -1};
                for (int v : nb) {
                    if (v >= 0 && !used[v] && col[v] == cVal) {
                        dfsLongest(v, col, rows, cols, cVal, used, cur, best, budget);
                        if (budget[0] <= 0) break;
                    }
                }
            }
            cur.remove(cur.size() - 1);
            used[u] = false;
        }

        @Override void items(Object g, Screens s) {
            view = s.view();
            Grid gr = grid(g);
            last = gr;
            if (gr.rows <= 0 || gr.cols <= 0) return;
            Object[] cells = arr(g, "v1");
            int n = gr.rows * gr.cols;
            int[] col = new int[n];
            boolean[] coins = new boolean[n];
            for (int i = 0; i < n; i++) {
                col[i] = i < cells.length ? Ref.i(cells[i], "X", -1) : -1;
                coins[i] = i < cells.length && Ref.b(cells[i], "c0");
            }
            if (path.isEmpty() && Ref.i(g, "Z0", 1) == Ref.i(g, "a1", 1)) {
                int[] pal = GridGuides.palette(g);
                List<ChainMove> moves = findMoves(col, coins, gr.rows, gr.cols);
                int show = Math.min(moves.size(), 5);
                float barY = Math.max(175, gr.top - 120);
                float q = show > 0 ? width(g) / show : width(g);
                for (int k = 0; k < show; k++) {
                    final ChainMove m = moves.get(k);
                    String cName = GridGuides.colour(pal, m.colour);
                    String label = m.loop
                            ? ("Loop, clears all " + m.clears + " " + cName + (m.coin ? ", coin" : ""))
                            : ("Chain of " + m.clears + " " + cName + (m.coin ? ", coin" : ""));
                    s.actionButton("ch" + k + "_" + m.cells.get(0), label, Guide.rect(k * q, barY, q, 100), () -> {
                        final int beforeScore = score(g);
                        float[][] pts = new float[m.cells.size()][];
                        for (int j = 0; j < m.cells.size(); j++) pts[j] = gr.centre(m.cells.get(j));
                        Touch.path(s.view(), pts, () -> {
                            int delta = score(g) - beforeScore;
                            if (delta > 0) say("Cleared " + delta);
                        });
                    });
                }
            }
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
                Screens.Item it = s.actionButton("cell" + i, describe(cell) + ", " + GridGuides.pos(i / gr.cols, i % gr.cols), r, GridGuides.tapThenSay(s, this, r,
                        () -> Ref.get(g, "K1") == cell ? "Selected" : null));
                if (cell == selected) it.state = "selected";
            }
        }
    }
}
