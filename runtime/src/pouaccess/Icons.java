package pouaccess;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Names buttons that have no caption by recognising their picture: the game loads every icon
 * straight from assets/images without scaling, so the same file always gives the same pixels.
 */
final class Icons {
    private static final String[] DIRS = {"icons", "shop", "coin", "status", "dialog", "account", "guestbook", "lock", "star", "goals", "pou"};
    private static final Map<String, String> BY_SIG = new HashMap<>();
    private static final WeakHashMap<Bitmap, String> CACHE = new WeakHashMap<>();
    private static volatile boolean ready;
    private static boolean started;

    private Icons() {}

    static synchronized void load(AssetManager am) {
        if (started) return;
        started = true;
        new Thread(() -> {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            for (String d : DIRS) scan(am, "images/" + d, o, 0);
            ready = true;
        }, "PouAccessIcons").start();
    }

    private static void scan(AssetManager am, String dir, BitmapFactory.Options o, int depth) {
        String[] names;
        try { names = am.list(dir); } catch (Exception e) { return; }
        if (names == null) return;
        for (String n : names) {
            String path = dir + "/" + n;
            if (n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".webp")) {
                try (InputStream in = am.open(path)) {
                    Bitmap b = BitmapFactory.decodeStream(in, null, o);
                    if (b != null) {
                        String sig = sig(b);
                        synchronized (BY_SIG) { BY_SIG.putIfAbsent(sig, path.substring(7)); }
                        b.recycle();
                    }
                } catch (Throwable ignored) {}
            } else if (depth < 2 && !n.contains(".")) {
                scan(am, path, o, depth + 1);
            }
        }
    }

    private static String sig(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        long sum = 0;
        for (int i = 1; i <= 5; i++) {
            for (int j = 1; j <= 5; j++) {
                int p = b.getPixel(Math.min(w - 1, w * i / 6), Math.min(h - 1, h * j / 6));
                sum = sum * 31 + p;
            }
        }
        return w + "x" + h + ":" + Long.toHexString(sum);
    }

    /** The picture's file path like "icons/next.png", or null. */
    static String path(Bitmap b) {
        if (b == null || !ready) return null;
        synchronized (CACHE) {
            if (CACHE.containsKey(b)) return CACHE.get(b);
        }
        String p = null;
        try {
            if (!b.isRecycled()) synchronized (BY_SIG) { p = BY_SIG.get(sig(b)); }
        } catch (Throwable ignored) {}
        synchronized (CACHE) { CACHE.put(b, p); }
        return p;
    }

    /** Small price and status pictures drawn next to text; never buttons on their own. */
    static boolean decorative(String path) {
        return path.endsWith("_sm.png") || path.startsWith("status/") && path.contains("_icon");
    }

    /** A readable name for the picture: "icons/next.png" becomes "next". */
    static String label(Bitmap b) {
        String p = path(b);
        if (p == null || decorative(p)) return null;
        String n = p.substring(p.lastIndexOf('/') + 1);
        n = n.replaceAll("\\.(png|jpg|webp)$", "").replace('_', ' ').replace('-', ' ');
        n = n.replaceAll("(?<=[a-z])(?=[A-Z])", " ").replaceAll("\\d+$", "").trim();
        return n.isEmpty() ? null : n;
    }
}
