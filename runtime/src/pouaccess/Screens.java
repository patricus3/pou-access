package pouaccess;

import android.graphics.Bitmap;
import android.graphics.RectF;
import android.view.View;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Turns the game's current screen into a list of items a screen reader can walk through.
 * All positions are in the game's virtual coordinates.
 *
 * Names below are Pou 1.4.141's obfuscated class and field names:
 * v54 screen, fz2 home rooms, q51 mini-game, vh0/vv3 panel, of2 menu, xh0 menu item,
 * h04 picture button, f04 text button, g04 text, xm3 Pou's stats, um2 Pou's body.
 */
final class Screens {
    static final class Item {
        final String key;
        String label;
        String state;
        final RectF r;
        Runnable action;
        boolean heading;
        /** For a list row scrolled out of view: where to show it (the list's edge) and how to scroll to it. */
        RectF place;
        Runnable reveal;
        Item(String key, String label, RectF r) { this.key = key; this.label = label; this.r = r; }
        int id() { int h = key.hashCode() & 0x3fffffff; return h == 0 ? 1 : h; }
    }

    static final String[] ROOM_NAMES = {"", "Kitchen", "Bathroom", "Lab", "Game Room", "Bedroom", "Hall"};
    static final String[] OUTSIDE_NAMES = {"", "House", "Pet", "Garden", "Playground", "Garage"};

    private final View view;
    final List<Item> items = new ArrayList<>();
    /** One line describing what is on screen, for announcing changes. */
    String title = "";
    /** Changes whenever the set of items changes in a way worth announcing. */
    String signature = "";
    Object screen, panel;
    int room;

    Screens(View view) { this.view = view; }

    static Object current() { return Ref.sget("me.pou.app.view.AppView", "s"); }
    static float vw() { return Ref.sf("me.pou.app.view.AppView", "j", 1080); }
    static float vh() { return Ref.sf("me.pou.app.view.AppView", "k", 1920); }

    // ---------------------------------------------------------------------------------------------
    void rebuild() {
        items.clear();
        screen = current();
        panel = Ref.get(screen, "b0");
        room = 0;
        title = "";
        if (screen == null) { signature = "none"; return; }
        if (panel != null) {
            buildPanel(panel);
            signature = "panel:" + System.identityHashCode(panel) + ":" + title;
            return;
        }
        if (Ref.is(screen, "fz2")) {
            buildRoom(screen);
        } else if (Ref.is(screen, "ig2")) {
            buildOutside(screen);
        } else if (Ref.is(screen, "q51")) {
            buildGame(screen);
        } else {
            buildGeneric(screen);
        }
        addTopBar(screen);
        signature = "screen:" + System.identityHashCode(screen) + ":" + room + ":" + title;
    }

    // ---------------------------------------------------------------------------------------------
    // Widgets
    // ---------------------------------------------------------------------------------------------
    static RectF rectOf(Object w) {
        if (w == null) return null;
        if (Ref.is(w, "h04")) {
            float x = Ref.f(w, "k", 0), y = Ref.f(w, "l", 0), ww = Ref.f(w, "e", 0), hh = Ref.f(w, "f", 0);
            return new RectF(x, y, x + ww, y + hh);
        }
        if (Ref.is(w, "f04")) {
            Object r = Ref.get(w, "h");
            return r instanceof RectF ? new RectF((RectF) r) : null;
        }
        return null;
    }

    static String text(Object g04) {
        Object s = Ref.get(g04, "a");
        if (!(s instanceof String) && Ref.is(g04, "i04")) { // wrapped text: the string is in its StaticLayout
            Object layout = Ref.get(g04, "f");
            if (layout instanceof android.text.Layout) s = ((android.text.Layout) layout).getText().toString();
        }
        if (!(s instanceof String)) return null;
        String t = ((String) s).replace('\n', ' ').trim();
        return t.isEmpty() ? null : t;
    }

    /** Where a text (g04: anchor b,c on the baseline; i04: top-left a,b) sits, as its centre-bottom. */
    static float textX(Object g) {
        if (Ref.is(g, "i04")) {
            Object layout = Ref.get(g, "f");
            float w = layout instanceof android.text.Layout ? ((android.text.Layout) layout).getWidth() : 0;
            return Ref.f(g, "a", 0) + w / 2;
        }
        return Ref.f(g, "b", 0);
    }

    static float textY(Object g) {
        if (Ref.is(g, "i04")) {
            Object layout = Ref.get(g, "f");
            float h = layout instanceof android.text.Layout ? ((android.text.Layout) layout).getHeight() : 0;
            return Ref.f(g, "b", 0) + h;
        }
        return Ref.f(g, "c", 0);
    }

    /** Text fields of obj's class (both kinds of text widget), down to stop. */
    static List<Field> textFields(Class<?> c, Class<?> stop) {
        List<Field> l = new ArrayList<>(Ref.fieldsOfType(c, Ref.cls("g04"), stop));
        Class<?> i04 = Ref.cls("i04");
        if (i04 != null) l.addAll(Ref.fieldsOfType(c, i04, stop));
        return l;
    }

    private static boolean usable(RectF r) {
        return r != null && r.width() > 2 && r.height() > 2 && r.right > 0 && r.bottom > 0 && r.left < vw() && r.top < vh();
    }

    private void tapItem(Item it) {
        final RectF r = it.r;
        it.action = () -> Touch.tap(view, r.centerX(), r.centerY());
    }

    private Item button(String key, String label, Object w) {
        RectF r = rectOf(w);
        if (!usable(r)) return null;
        if (Ref.is(w, "f04") && Ref.b(w, "q")) return null; // disabled
        Item it = new Item(key, label, r);
        tapItem(it);
        items.add(it);
        return it;
    }

    private Item textItem(String key, String label, RectF r) {
        if (label == null) return null;
        Item it = new Item(key, label, r);
        items.add(it);
        return it;
    }

    /** Caption text drawn on or just below a button. */
    private static Object captionFor(RectF r, List<Object> texts) {
        Object best = null;
        float bestD = Float.MAX_VALUE;
        for (Object g : texts) {
            float gx = textX(g), gy = textY(g);
            if (gx < r.left - r.width() * 0.15f || gx > r.right + r.width() * 0.15f) continue;
            if (gy < r.top || gy > r.bottom + Math.max(r.height() * 0.8f, 90)) continue;
            float d = Math.abs(gx - r.centerX()) + Math.abs(gy - r.bottom) * 0.5f;
            if (d < bestD) { bestD = d; best = g; }
        }
        return best;
    }

    /**
     * Every picture/text button and every text held in fields of obj's class, down to (not including)
     * stopClass. Buttons are named by known labels, their caption, or their picture.
     */
    private void scanWidgets(Object obj, String stopClass, String keyPrefix, java.util.Map<String, String> known, Set<String> skip) {
        Class<?> stop = Ref.cls(stopClass);
        Class<?> h04 = Ref.cls("h04"), f04 = Ref.cls("f04"), g04 = Ref.cls("g04");
        List<Object> texts = new ArrayList<>();
        List<String> textNames = new ArrayList<>();
        for (Field f : textFields(obj.getClass(), stop)) {
            try {
                Object g = f.get(obj);
                if (g != null && text(g) != null && !skip.contains(f.getName())) { texts.add(g); textNames.add(f.getName()); }
            } catch (Throwable ignored) {}
        }
        Set<Object> usedTexts = new HashSet<>();
        float area = vw() * vh();
        for (Class<?> type : new Class<?>[]{f04, h04}) {
            for (Field f : Ref.fieldsOfType(obj.getClass(), type, stop)) {
                if (skip.contains(f.getName())) continue;
                Object w;
                try { w = f.get(obj); } catch (Throwable e) { continue; }
                if (w == null) continue;
                RectF r = rectOf(w);
                if (!usable(r)) continue;
                String label = known == null ? null : known.get(f.getName());
                if (type == f04) {
                    if (Ref.b(w, "q")) continue;
                    String t = text(Ref.get(w, "k"));
                    if (label == null) label = t;
                } else {
                    Bitmap bm = (Bitmap) Ref.get(w, "a");
                    if (bm == null && label == null) continue;
                    if (Ref.i(w, "C", 255) == 0) continue; // invisible
                    if (label == null && r.width() * r.height() > area * 0.35f) continue; // background picture
                    String pic = label == null ? Icons.path(bm) : null;
                    if (pic != null && Icons.decorative(pic)) continue; // a price coin or status icon
                    Object cap = captionFor(r, texts);
                    if (cap != null) { usedTexts.add(cap); if (label == null) label = text(cap); }
                    if (label == null) label = Icons.label(bm);
                }
                if (label == null) label = "Button";
                Item it = new Item(keyPrefix + f.getName(), label, r);
                tapItem(it);
                items.add(it);
            }
        }
        for (int i = 0; i < texts.size(); i++) {
            Object g = texts.get(i);
            if (usedTexts.contains(g)) continue;
            float gx = textX(g), gy = textY(g);
            textItem(keyPrefix + "t:" + textNames.get(i), text(g), new RectF(gx - 200, gy - 60, gx + 200, gy + 10));
        }
    }

    private static java.util.Map<String, String> map(String... kv) {
        java.util.Map<String, String> m = new java.util.HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    // ---------------------------------------------------------------------------------------------
    // Panels: menus, dialogs, shops
    // ---------------------------------------------------------------------------------------------
    private void buildPanel(Object p) {
        String t = text(Ref.get(p, "x"));
        title = t != null ? t : "";
        if (t != null) {
            Item h = textItem("ptitle", t, new RectF(Ref.f(p, "n", 0), Ref.f(p, "o", 0), Ref.f(p, "p", vw()), Ref.f(p, "o", 0) + 120));
            if (h != null) h.heading = true;
        }
        if (Ref.is(p, "of2")) menuItems(p);
        Set<String> skip = new HashSet<>();
        skip.add("x");
        java.util.Map<String, String> known = map("z", "Close", "A", "Back", "B", "Get coins", "G", "Next", "H", "Previous", "K", "Help");
        if (Ref.is(p, "vu3")) { known.put("l0", "Confirm move"); known.put("k0", "Surrender"); }
        if (Ref.is(p, "e3")) {
            // the shop's one-item view: J/K are price coins, I is buy/use, P its price, R a lock reason
            skip.add("J"); skip.add("K"); skip.add("P"); skip.add("Q"); skip.add("R");
            String price = text(Ref.get(p, "P")), why = text(Ref.get(p, "R"));
            String bitmap = Icons.path((Bitmap) Ref.get(Ref.get(p, "I"), "a"));
            String buy;
            if (bitmap != null && bitmap.contains("ok")) buy = price == null ? "OK" : price;
            else if (Ref.b(p, "N")) buy = "Locked" + (why != null ? ", " + why : "");
            else buy = "Buy" + (price != null ? " for " + price + (bitmap != null && bitmap.contains("cash") ? "" : " coins") : "");
            known.put("I", buy);
        }
        if (Ref.is(p, "p2")) { // achievement: its reward is a number next to a coin picture
            skip.add("F"); skip.add("J");
        }
        scanWidgets(p, "vh0", "p:", known, skip);
        if (Ref.is(p, "p2")) {
            String coins = text(Ref.get(p, "F"));
            Object coinIcon = Ref.get(p, "J");
            if (coins != null) textItem("p:reward", "Reward: " + coins + " coins",
                    coinIcon != null && rectOf(coinIcon) != null ? rectOf(coinIcon) : new RectF(0, 0, 10, 10));
        }
        if (title.isEmpty()) {
            for (Item it : items) if (it.action == null) { title = it.label; break; }
        }
    }

    @SuppressWarnings("unchecked")
    private void menuItems(Object of2) {
        Object list = Ref.get(of2, "F");
        if (!(list instanceof List)) return;
        List<Object> l;
        try { l = new ArrayList<>((List<Object>) list); } catch (Throwable e) { return; }
        float H = Ref.f(of2, "H", 0), I = Ref.f(of2, "I", 0), R = Ref.f(of2, "R", 0);
        float top = Ref.f(of2, "o", 0), bottom = Ref.f(of2, "q", vh());
        int n = l.size();
        for (int i = 0; i < n; i++) {
            final Object x = l.get(i);
            if (x == null) continue;
            float left = H + Ref.f(x, "f", 0), y = I + R + Ref.f(x, "g", 0);
            RectF r = new RectF(left, y, left + Ref.f(x, "h", 100), y + Ref.f(x, "i", 100));
            String label = Ref.is(x, "wu3") ? GridGuides.boardCell(x, of2) : menuLabel(x);
            Item it = new Item("m:" + i + ":" + x.getClass().getName(), label == null ? "Item " + (i + 1) : label, r);
            it.state = (i + 1) + " of " + n;
            boolean onScreen = r.top >= top && r.bottom <= bottom + 1;
            if (!onScreen) {
                final float g = Ref.f(x, "g", 0), h = Ref.f(x, "i", 100);
                final boolean below = r.top >= top;
                final float lTop = top, lBottom = bottom;
                it.place = below ? new RectF(r.left, bottom - 4, r.right, bottom) : new RectF(r.left, top, r.right, top + 4);
                it.reveal = () -> scrollMenu(of2, below ? lBottom - h - Ref.f(of2, "I", 0) - g : lTop - Ref.f(of2, "I", 0) - g);
            }
            // rows with their own button (e.g. Buy in the shop) only react to that button
            Object own = ownButton(x);
            RectF br = own == null ? null : rectOf(own);
            // Click the row the way the menu does after its own hit test (of2.n): row.c(local x, local y).
            // No screen coordinates, so it works whether the row is on screen, half visible or scrolled away.
            final float lx, ly;
            if (br != null) {
                lx = br.centerX(); ly = br.centerY(); // the row's own button (e.g. Buy)
                String b = text(Ref.get(own, "k"));
                if (b != null && !it.label.contains(b)) it.label += ". " + b;
            } else {
                lx = Ref.f(x, "h", 100) / 2; ly = Ref.f(x, "i", 100) / 2;
            }
            it.action = () -> Ref.call(x, "c", lx, ly);
            items.add(it);
        }
    }

    /** Sets a menu's (of2) scroll: R runs from P (scrolled to the end) to 0 (the top); T is its fling speed. */
    static void scrollMenu(Object of2, float want) {
        float min = Ref.f(of2, "P", 0);
        Ref.set(of2, "R", Math.min(0f, Math.max(want, min)));
        Ref.set(of2, "Q", Math.min(0f, Math.max(want, min)));
        Ref.set(of2, "T", 0f);
    }

    /** Scrolls the open menu by about a page; false if there is none or it can't move that way. */
    boolean scrollPage(boolean forward) {
        if (panel == null || !Ref.is(panel, "of2")) return false;
        float R = Ref.f(panel, "R", 0), P = Ref.f(panel, "P", 0);
        float page = (Ref.f(panel, "q", vh()) - Ref.f(panel, "o", 0)) * 0.8f;
        float want = forward ? R - page : R + page;
        if ((forward && R <= P + 0.5f) || (!forward && R >= -0.5f)) return false;
        scrollMenu(panel, want);
        return true;
    }

    boolean scrollable() {
        return panel != null && Ref.is(panel, "of2") && Ref.f(panel, "P", 0) < -1;
    }

    /** The first enabled text button (f04) a menu row has, in row-local coordinates. */
    private static Object ownButton(Object x) {
        for (Field f : Ref.fieldsOfType(x.getClass(), Ref.cls("f04"), Ref.cls("xh0"))) {
            try {
                Object b = f.get(x);
                RectF r = rectOf(b);
                if (b != null && r != null && r.width() > 1 && !Ref.b(b, "q")) return b;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    /** A food in the shop (nz0): name, how many you have, what it gives and its price. */
    private static String shopFood(Object x) {
        StringBuilder sb = new StringBuilder();
        String name = text(Ref.get(x, "t"));
        sb.append(name == null ? "Food" : name);
        String have = text(Ref.get(x, "x"));
        if (have != null) sb.append(", you have ").append(have.replace("x", ""));
        String food = text(Ref.get(x, "v"));
        if (food != null) sb.append(". Food ").append(food);
        String other = text(Ref.get(x, "w"));
        if (other != null) {
            Object hz = Ref.call(Ref.get(x, "n"), "v");
            Object health = Ref.call(hz, "r");
            boolean isHealth = health instanceof Integer && (Integer) health != 0;
            sb.append(isHealth ? ", health " : ", fun ").append(other);
        }
        String price = text(Ref.get(x, "u"));
        Object icon = Ref.get(x, "p");
        String path = Icons.path((Bitmap) Ref.get(icon, "a"));
        if (price != null) {
            if (path != null && path.contains("lock")) sb.append(". Locked, ").append(price);
            else sb.append(". ").append(price).append(path != null && path.contains("cash") ? "" : " coins");
        }
        return sb.toString();
    }

    private static String menuLabel(Object x) {
        if (Ref.is(x, "nz0")) return shopFood(x);
        Object n = Ref.get(x, "n");
        String s = text(n);
        if (s != null) return s;
        if (Ref.is(x, "o21") && n != null) { // fridge food: name and count
            Object food = Ref.call(Ref.get(n, "a"), "get");
            Object name = Ref.call(Ref.call(food, "v"), "s");
            Object count = Ref.get(n, "b");
            if (name instanceof String) return name + (count != null ? ", " + numberOf(count) : "");
        }
        // all the row's texts, top to bottom
        List<Object> texts = new ArrayList<>();
        for (Field f : textFields(x.getClass(), Ref.cls("xh0"))) {
            try { Object g = f.get(x); if (text(g) != null) texts.add(g); } catch (Throwable ignored) {}
        }
        if (!texts.isEmpty()) {
            texts.sort((a, b) -> {
                float ya = textY(a), yb = textY(b);
                return Math.abs(ya - yb) > 10 ? Float.compare(ya, yb) : Float.compare(textX(a), textX(b));
            });
            StringBuilder sb = new StringBuilder();
            for (Object g : texts) { if (sb.length() > 0) sb.append(", "); sb.append(text(g)); }
            return sb.toString();
        }
        for (String f : new String[]{"o", "n", "p", "m"}) {
            Object w = Ref.get(x, f);
            if (Ref.is(w, "h04")) {
                String l = Icons.label((Bitmap) Ref.get(w, "a"));
                if (l != null) return l;
            }
        }
        return null;
    }

    private static String numberOf(Object counter) {
        if (counter instanceof Number) return counter.toString();
        Object v = Ref.call(counter, "d");
        return v == null ? "" : v.toString();
    }

    // ---------------------------------------------------------------------------------------------
    // Home rooms
    // ---------------------------------------------------------------------------------------------
    static String roomName(int room) {
        Object n = Ref.scall("fz2", "c0", room);
        if (n instanceof String && !((String) n).isEmpty()) return (String) n;
        return room > 0 && room < ROOM_NAMES.length ? ROOM_NAMES[room] : "Room " + room;
    }

    private void buildRoom(Object s) {
        room = Ref.i(s, "l0", 0);
        String name = roomName(room);
        title = name;
        RectF top = new RectF(vw() * 0.3f, 0, vw() * 0.7f, 200);
        Object rt = Ref.get(s, "s0");
        RectF rr = rt == null ? top : new RectF(Ref.f(rt, "b", 540) - 220, Ref.f(rt, "c", 150) - 80, Ref.f(rt, "b", 540) + 220, Ref.f(rt, "c", 150) + 15);
        Item h = textItem("room", name, rr);
        h.heading = true;

        Object pou = Ref.get(s, "x0");
        Object stats = Ref.get(s, "j");
        float px = Ref.f(pou, "d", vw() / 2), py = Ref.f(pou, "e", vh() / 2);
        float mouthX = px, mouthY = py;

        switch (room) {
            case 1: {
                button("fridge", "Fridge", Ref.get(s, "F0"));
                Object food = Ref.get(s, "I0");
                String foodName = text(Ref.get(s, "L0"));
                Item f = button("food", foodName == null ? "Food" : foodName, food);
                if (f != null) {
                    f.state = "Double tap to feed Pou";
                    RectF r = f.r;
                    f.action = () -> Touch.drag(view, new float[][]{{r.centerX(), r.centerY()}, {mouthX, mouthY}}, 260, 150);
                }
                button("nextfood", "Next food", Ref.get(s, "M0"));
                button("prevfood", "Previous food", Ref.get(s, "N0"));
                break;
            }
            case 2: {
                Item soap = button("soap", "Soap", Ref.get(s, "Y0"));
                if (soap != null) {
                    soap.state = "Double tap to wash Pou";
                    RectF r = soap.r;
                    soap.action = () -> {
                        float[][] path = new float[14][];
                        path[0] = new float[]{r.centerX(), r.centerY()};
                        for (int i = 1; i < path.length; i++) path[i] = new float[]{px + (i % 2 == 0 ? -170 : 170), py + (i % 3 - 1) * 90};
                        Touch.drag(view, path, 140, 100);
                    };
                }
                Item shower = button("shower", "Shower", Ref.get(s, "P0"));
                if (shower != null) {
                    shower.state = "Double tap to rinse Pou";
                    RectF r = shower.r;
                    shower.action = () -> Touch.drag(view, new float[][]{{r.centerX(), r.centerY()}, {px, py - 380}, {px - 120, py - 380}, {px + 120, py - 380}}, 300, 2200);
                }
                Object poops = Ref.get(s, "T1");
                if (poops instanceof List) {
                    List<?> l;
                    try { l = new ArrayList<>((List<?>) poops); } catch (Throwable e) { l = new ArrayList<>(); }
                    int i = 0;
                    for (Object p : l) {
                        Item it = button("poop" + (i++), "Poop", p);
                        if (it != null) it.state = "Double tap to clean";
                    }
                }
                break;
            }
            case 3: {
                button("shelf", "Shelf", Ref.get(s, "j1"));
                String potion = text(Ref.get(s, "p1"));
                Item p = button("potion", potion == null ? "Potion" : potion, Ref.get(s, "m1"));
                if (p != null) {
                    p.state = "Double tap to give it to Pou";
                    RectF r = p.r;
                    p.action = () -> Touch.drag(view, new float[][]{{r.centerX(), r.centerY()}, {mouthX, mouthY}}, 260, 150);
                }
                button("nextpotion", "Next potion", Ref.get(s, "q1"));
                button("prevpotion", "Previous potion", Ref.get(s, "r1"));
                break;
            }
            case 4:
                button("games", "Games", Ref.get(s, "t1"));
                button("ball", "Ball", Ref.get(s, "u1"));
                break;
            case 5: {
                Item lamp = button("lamp", "Lamp", Ref.get(s, "E1"));
                if (lamp != null) lamp.state = Ref.b(stats, "w") ? "Light on" : "Light off";
                button("closet", "Closet", Ref.get(s, "K1"));
                break;
            }
            case 6:
                button("door", "Go outside", Ref.get(s, "O1"));
                String mic = text(Ref.get(s, "P1"));
                button("micro", mic == null ? "Microphone" : "Microphone: " + mic, Ref.get(s, "N1"));
                break;
            default:
                break;
        }

        // Pou itself
        Item p = new Item("pou", "Pou", new RectF(px - 230, py - 230, px + 230, py + 230));
        p.state = mood(stats);
        tapItem(p);
        items.add(p);

        int prev = room <= 1 ? 6 : room - 1, next = room >= 6 ? 1 : room + 1;
        button("prevroom", "Previous room: " + roomName(prev), Ref.get(s, "u0"));
        button("nextroom", "Next room: " + roomName(next), Ref.get(s, "t0"));
        button("shop", "Shop", Ref.get(s, "R1"));
        button("camera", "Camera", Ref.get(s, "v0"));
        button("help", "Help", Ref.get(s, "w0"));
    }

    static String mood(Object xm3) {
        if (xm3 == null) return null;
        List<String> s = new ArrayList<>();
        if (Ref.b(xm3, "y")) s.add("sleeping");
        if (Ref.b(xm3, "m")) s.add("hungry");
        if (Ref.b(xm3, "q")) s.add("sick");
        if (Ref.b(xm3, "t")) s.add("dirty");
        if (Ref.b(xm3, "z")) s.add("tired");
        if (Ref.d(xm3, "u", 100) < 30) s.add("bored");
        return s.isEmpty() ? "happy" : String.join(", ", s);
    }

    static String stats(Object xm3) {
        if (xm3 == null) return null;
        return String.format(Locale.US, "Food %d%%, Health %d%%, Fun %d%%, Energy %d%%",
                Math.round(Ref.d(xm3, "k", 0)), Math.round(Ref.d(xm3, "p", 0)), Math.round(Ref.d(xm3, "u", 0)), Math.round(Ref.d(xm3, "x", 0)));
    }

    static String coins(Object xm3) {
        Object c = Ref.call(Ref.get(xm3, "D"), "N");
        return c == null ? null : c.toString();
    }

    // ---------------------------------------------------------------------------------------------
    // Top bar (own Pou): stats, coins, menu
    // ---------------------------------------------------------------------------------------------
    private void addTopBar(Object s) {
        if (!Ref.b(s, "k") || !Ref.b(s, "p")) return;
        Object xm3 = Ref.get(s, "j");
        float l = Ref.f(s, "O", 0), r = Ref.f(s, "R", 0), t = Ref.f(s, "w", 0), b = Ref.f(s, "x", 0);
        if (r > l && b > t) {
            Item st = new Item("stats", "Status", new RectF(l, t, r, b));
            String lvl = String.valueOf(Ref.call(xm3, "i"));
            st.state = stats(xm3) + ". Level " + lvl + ". Pou is " + mood(xm3);
            tapItem(st);
            items.add(0, st);
        }
        Item c = button("coins", "Coins: " + coins(xm3) + ". Get more", Ref.get(s, "r"));
        button("menu", "Menu", Ref.get(s, "s"));
        if (c != null) { items.remove(c); items.add(Math.min(1, items.size()), c); }
    }

    // ---------------------------------------------------------------------------------------------
    // Mini-games and other screens
    // ---------------------------------------------------------------------------------------------
    static int gameId(Object q51) {
        Object id = Ref.call(Ref.get(q51, "l0"), "f");
        return id instanceof Integer ? (Integer) id : 0;
    }

    static String gameTitle(Object q51) {
        Object t = Ref.call(Ref.get(q51, "l0"), "w");
        return t instanceof String ? (String) t : "Game";
    }

    private void buildGame(Object g) {
        title = gameTitle(g);
        Item h = textItem("gtitle", title, new RectF(vw() * 0.3f, 0, vw() * 0.7f, 100));
        h.heading = true;
        String score = text(Ref.get(g, "y0"));
        if (score != null) textItem("score", score, new RectF(vw() * 0.3f, 100, vw() * 0.7f, 180));
        button("pause", "Pause", Ref.get(g, "r0"));
        button("gcamera", "Camera", Ref.get(g, "u0"));
        Guide guide = Access.guideFor(g);
        if (guide != null && Access.roundRunning(g) && !guide.direct()) {
            try { guide.items(g, this); } catch (Throwable e) { android.util.Log.w(Init.TAG, "guide items", e); }
        }
    }

    // helpers for guides -------------------------------------------------------------------------
    /** A button that taps its own centre when activated. */
    Item tapButton(String key, String label, RectF r) {
        Item it = new Item(key, label, r);
        tapItem(it);
        items.add(it);
        return it;
    }

    /** A button that runs the given action when activated. */
    Item actionButton(String key, String label, RectF r, Runnable action) {
        Item it = new Item(key, label, r);
        it.action = action;
        items.add(it);
        return it;
    }

    /** Plain text. */
    Item info(String key, String label, RectF r) {
        return textItem(key, label, r);
    }

    View view() { return view; }

    static String outsideName(int area) {
        Object n = Ref.scall("ig2", "j0", area);
        if (n instanceof String && !((String) n).isEmpty()) return (String) n;
        return area > 0 && area < OUTSIDE_NAMES.length ? OUTSIDE_NAMES[area] : "Outside";
    }

    private static String textOr(Object obj, String field, String fallback) {
        String t = text(Ref.get(obj, field));
        return t != null ? t : fallback;
    }

    private void buildOutside(Object s) {
        int area = Ref.i(s, "l0", 1);
        int sub = Ref.i(s, "s0", 0);
        room = area * 10 + sub;
        String name = outsideName(area);
        if (area == 4) title = name + ", " + (sub == 1 ? "Goal" : "Pool");
        else if (area == 5) title = name + ", " + (sub == 3 ? "Car" : "Skateboard");
        else title = name;

        RectF top = new RectF(vw() * 0.3f, 0, vw() * 0.7f, 200);
        Object rt = Ref.get(s, "z0");
        RectF rr = rt == null ? top : new RectF(Ref.f(rt, "b", 540) - 220, Ref.f(rt, "c", 150) - 80, Ref.f(rt, "b", 540) + 220, Ref.f(rt, "c", 150) + 15);
        Item h = textItem("room", title, rr);
        if (h != null) h.heading = true;

        Object pou = Ref.get(s, "G0");
        Object stats = Ref.get(s, "j");
        float px = Ref.f(pou, "d", vw() * 0.8f), py = Ref.f(pou, "e", vh() * 0.7f);

        switch (area) {
            case 1:
                button("door", textOr(s, "Y0", "Go inside"), Ref.get(s, "X0"));
                break;
            case 2:
                button("walk", textOr(s, "N2", "Walk"), Ref.get(s, "M2"));
                break;
            case 3: {
                Item cloud = button("cloud", textOr(s, "e1", "Cloud"), Ref.get(s, "d1"));
                if (cloud != null) {
                    boolean needsWater = Ref.b(stats, "B");
                    boolean dirty = Ref.b(stats, "t");
                    cloud.state = needsWater ? "Double tap to water flowers"
                            : (dirty ? "Double tap to wash Pou" : "Flowers are watered");
                    final RectF cr = cloud.r;
                    final float rainY = Math.max(220, Ref.f(s, "l1", vh() * 0.6f) - 120);
                    final float w = vw();
                    cloud.action = () -> {
                        float[][] path = dirty && !needsWater
                                ? new float[][]{{cr.centerX(), cr.centerY()}, {px, rainY}, {px - 80, rainY}, {px + 80, rainY}}
                                : new float[][]{{cr.centerX(), cr.centerY()}, {w * 0.15f, rainY}, {w * 0.4f, rainY}, {w * 0.6f, rainY}, {w * 0.25f, rainY}, {w * 0.5f, rainY}};
                        Touch.drag(view, path, 220, 800);
                    };
                }
                break;
            }
            case 4:
                if (Ref.b(s, "m1")) {
                    try { YardGames.items(s, this); } catch (Throwable e) { android.util.Log.w(Init.TAG, "yard", e); }
                } else {
                    button("sleep", textOr(s, "E2", "Go to sleep"), Ref.get(s, "X0"));
                }
                if (Ref.b(s, "r0")) {
                    String other = sub == 1 ? "Pool" : "Goal";
                    button("prevsub", "Previous: " + other, Ref.get(s, "F0"));
                    button("nextsub", "Next: " + other, Ref.get(s, "E0"));
                }
                break;
            case 5:
                button("go", textOr(s, "K2", sub == 3 ? "Drive" : "Skate"), Ref.get(s, "J2"));
                if (Ref.b(s, "r0")) {
                    String other = sub == 3 ? "Skateboard" : "Car";
                    button("prevsub", "Previous: " + other, Ref.get(s, "F0"));
                    button("nextsub", "Next: " + other, Ref.get(s, "E0"));
                }
                break;
            default:
                break;
        }

        if (area != 4 || !Ref.b(s, "m1")) {
            Item p = new Item("pou", "Pou", new RectF(px - 180, py - 180, px + 180, py + 180));
            p.state = mood(stats);
            tapItem(p);
            items.add(p);
        }

        button("phone", textOr(s, "T0", "Phone"), Ref.get(s, "S0"));
        button("shop", textOr(s, "V0", "Shop"), Ref.get(s, "U0"));
        int prev = area <= 1 ? 5 : area - 1, next = area >= 5 ? 1 : area + 1;
        button("prevarea", "Previous area: " + outsideName(prev), Ref.get(s, "D0"));
        button("nextarea", "Next area: " + outsideName(next), Ref.get(s, "C0"));
        button("camera", "Camera", Ref.get(s, "A0"));
        button("help", "Help", Ref.get(s, "B0"));
    }

    private void buildGeneric(Object s) {
        title = "";
        scanWidgets(s, "v54", "s:", null, new HashSet<>());
    }
}
