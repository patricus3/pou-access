package pouaccess;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

/**
 * Feeds the game synthetic touches in its own virtual coordinates (1080 units wide in portrait).
 * The game only records touches in onTouchEvent and acts on them in its next 16 ms tick, so taps
 * and drags behave exactly like a finger.
 */
final class Touch {
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static long busyUntil;

    private Touch() {}

    static float scale() { return Ref.sf("me.pou.app.view.AppView", "l", 1f); }

    private static void send(View v, long down, int action, float vx, float vy) {
        float s = scale();
        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, vx * s, vy * s, 0);
        try { v.onTouchEvent(e); } catch (Throwable ignored) {}
        e.recycle();
    }

    static boolean busy() { return SystemClock.uptimeMillis() < busyUntil; }

    /** A quick tap. Down and up go in separate game ticks so every screen sees a press. */
    static void tap(View v, float vx, float vy) {
        if (v == null) return;
        long down = SystemClock.uptimeMillis();
        busyUntil = down + 120;
        send(v, down, MotionEvent.ACTION_DOWN, vx, vy);
        UI.postDelayed(() -> {
            send(v, down, MotionEvent.ACTION_UP, vx, vy);
            Access.get().refreshSoon(45);
        }, 40);
    }

    /**
     * A drag through grid cells for games that check the finger once per 16 ms tick: each point is
     * held for about three ticks so none is skipped.
     */
    static void path(View v, float[][] points) {
        path(v, points, null);
    }

    /** Like path(v, points), and runs onDone shortly after release once the game has processed it. */
    static void path(View v, float[][] points, Runnable onDone) {
        if (v == null || points.length == 0) return;
        long down = SystemClock.uptimeMillis();
        send(v, down, MotionEvent.ACTION_DOWN, points[0][0], points[0][1]);
        long t = 50;
        for (int i = 1; i < points.length; i++) {
            final float x = points[i][0], y = points[i][1];
            UI.postDelayed(() -> send(v, down, MotionEvent.ACTION_MOVE, x, y), t);
            t += 50;
        }
        float[] last = points[points.length - 1];
        UI.postDelayed(() -> {
            send(v, down, MotionEvent.ACTION_UP, last[0], last[1]);
            Access.get().refreshSoon(45);
            if (onDone != null) UI.postDelayed(onDone, 70);
        }, t + 20);
        busyUntil = SystemClock.uptimeMillis() + t + 80;
    }

    /** Press, exactly one move by (dx, dy), then release: a flick whose last move sets its power. */
    static void flick(View v, float x, float y, float dx, float dy) {
        if (v == null) return;
        long down = SystemClock.uptimeMillis();
        send(v, down, MotionEvent.ACTION_DOWN, x, y);
        UI.postDelayed(() -> send(v, down, MotionEvent.ACTION_MOVE, x + dx, y + dy), 40);
        UI.postDelayed(() -> {
            send(v, down, MotionEvent.ACTION_UP, x + dx, y + dy);
            Access.get().refreshSoon(45);
        }, 160);
        busyUntil = down + 220;
    }

    /** Press and hold at one point for a few ticks, then release there. */
    static void press(View v, float x, float y, long holdMs) {
        if (v == null) return;
        long down = SystemClock.uptimeMillis();
        send(v, down, MotionEvent.ACTION_DOWN, x, y);
        UI.postDelayed(() -> {
            send(v, down, MotionEvent.ACTION_UP, x, y);
            Access.get().refreshSoon(45);
        }, holdMs);
        busyUntil = down + holdMs + 50;
    }

    /**
     * Presses at the first point, moves through the others (stepMs apart, with in-between points so
     * the game sees a smooth drag), then lets go after holdMs.
     */
    static void drag(View v, float[][] points, long stepMs, long holdMs) {
        if (v == null || points.length == 0) return;
        long down = SystemClock.uptimeMillis();
        send(v, down, MotionEvent.ACTION_DOWN, points[0][0], points[0][1]);
        long t = 40;
        for (int i = 1; i < points.length; i++) {
            float[] a = points[i - 1], b = points[i];
            int sub = 6;
            for (int k = 1; k <= sub; k++) {
                final float x = a[0] + (b[0] - a[0]) * k / sub, y = a[1] + (b[1] - a[1]) * k / sub;
                UI.postDelayed(() -> send(v, down, MotionEvent.ACTION_MOVE, x, y), t);
                t += Math.max(16, stepMs / sub);
            }
        }
        float[] last = points[points.length - 1];
        // keep "holding" with tiny moves so screens that act on held fingers keep acting
        for (long h = 0; h < holdMs; h += 50) {
            final float jx = last[0] + ((h / 50) % 2 == 0 ? 2 : -2);
            UI.postDelayed(() -> send(v, down, MotionEvent.ACTION_MOVE, jx, last[1]), t + h);
        }
        long end = t + holdMs + 30;
        UI.postDelayed(() -> send(v, down, MotionEvent.ACTION_UP, last[0], last[1]), end);
        busyUntil = SystemClock.uptimeMillis() + end + 50;
    }
}
