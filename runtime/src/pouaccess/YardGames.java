package pouaccess;

import android.graphics.RectF;

/**
 * Goal (15) and Pool (18), which are played in the yard scene ig2 (l0 == 4, s0 == 1 goal / 2 pool),
 * not as mini-game screens. The shot fires during the flick: its direction is the whole drag and,
 * in Goal, its power is the last move. See notes/aim-tilt-games.md.
 */
final class YardGames {
    private YardGames() {}

    static final float F = 2.25f;

    static boolean active(Object s) { return Ref.is(s, "ig2") && Ref.i(s, "l0", 0) == 4; }

    static String side(float offset, float range) {
        if (Math.abs(offset) < range * 0.15f) return "middle";
        return offset < 0 ? (Math.abs(offset) > range * 0.6f ? "far left" : "left") : (Math.abs(offset) > range * 0.6f ? "far right" : "right");
    }

    static String motion(float speed) {
        if (Math.abs(speed) < 0.01f) return "still";
        return speed < 0 ? "moving left" : "moving right";
    }

    /** Reflect a moving x inside [lo, hi]. */
    static float bounce(float x, float lo, float hi) {
        float w = hi - lo;
        if (w <= 0) return lo;
        float t = (x - lo) % (2 * w);
        if (t < 0) t += 2 * w;
        return lo + (t <= w ? t : 2 * w - t);
    }

    static void items(Object s, Screens sc) {
        int mode = Ref.i(s, "s0", 0);
        boolean ready = Ref.b(s, "m1") && Ref.b(s, "o1");
        String streak = Screens.text(Ref.get(s, "n1"));
        float w = Guide.width(s), h = Guide.height(s);
        if (streak != null) sc.info("streak", "Streak " + streak, Guide.rect(0, 200, w, 80));
        float g = AimGuides.g();
        if (mode == 1) {
            float n1 = Ref.f(s, "N1", 0), o1 = Ref.f(s, "O1", 0), k1 = Ref.f(s, "K1", 0), m1 = Ref.f(s, "M1", w);
            float speed = Ref.f(s, "P1", 0), mid = (k1 + m1) / 2;
            sc.info("target", "Target is " + side((n1 + o1) / 2 - mid, (m1 - k1) / 2) + ", " + motion(speed), Guide.rect(0, 290, w, 80));
            if (!ready) return;
            Object ball = Ref.get(s, "W1");
            RectF br = Screens.rectOf(ball);
            if (br == null) return;
            sc.actionButton("kick", "Kick at the target", br, () -> kick(s, sc));
        } else if (mode == 2) {
            Object ring = Ref.get(s, "j2");
            float rw = Ref.f(s, "t2", 225), r2 = Ref.f(s, "r2", 0), s2 = Ref.f(s, "s2", w);
            float rc = Ref.f(ring, "k", 0) + rw / 2;
            sc.info("target", "Ring is " + side(rc - (r2 + s2) / 2, (s2 - r2) / 2) + ", " + motion(Ref.f(s, "u2", 0)), Guide.rect(0, 290, w, 80));
            if (!ready) return;
            RectF br = Screens.rectOf(Ref.get(s, "z2"));
            if (br == null) return;
            sc.actionButton("throw", "Throw at the ring", br, () -> throwRing(s, sc));
        }
    }

    static void kick(Object s, Screens sc) {
        Object ball = Ref.get(s, "W1");
        RectF br = Screens.rectOf(ball);
        if (br == null) return;
        float g = AimGuides.g();
        float bx = br.centerX(), by = br.centerY();
        float l1 = Ref.f(s, "L1", 0), q1 = Ref.f(s, "Q1", 0), k1 = Ref.f(s, "K1", 0), m1 = Ref.f(s, "M1", 0);
        float n1 = Ref.f(s, "N1", 0), o1 = Ref.f(s, "O1", 0), speed = Ref.f(s, "P1", 0);
        float yt = (l1 + q1) / 2;
        float dy = (yt - q1) * g / (1.1f * F);
        if (dy > -15) dy = -15;
        float half = (o1 - n1) / 2;
        float dx = 0;
        for (int it = 0; it < 3; it++) {
            double a = Math.atan2(dy, dx == 0 ? 0.0001 : dx);
            float frames = (float) Math.ceil((by - yt) / Math.max(0.5, -10 * g * Math.sin(a)));
            float wc = bounce((n1 + o1) / 2 + speed * frames, k1 + half, m1 - half);
            dx = (wc - bx) * dy * g / (F * (yt - by));
        }
        Touch.flick(sc.view(), bx, by, dx, dy);
    }

    static void throwRing(Object s, Screens sc) {
        RectF br = Screens.rectOf(Ref.get(s, "z2"));
        if (br == null) return;
        float g = AimGuides.g();
        float bx = br.centerX(), by = br.centerY();
        float water = Ref.f(s, "C2", by - 600), rw = Ref.f(s, "t2", 225), r2 = Ref.f(s, "r2", 0), s2 = Ref.f(s, "s2", 1080);
        float ringLeft = Ref.f(Ref.get(s, "j2"), "k", 0), speed = Ref.f(s, "u2", 0);
        float dy = -150, dx = 0;
        for (int it = 0; it < 3; it++) {
            double a = Math.atan2(dy, dx == 0 ? 0.0001 : dx);
            float frames = (float) Math.ceil((by - water) / Math.max(0.5, -10 * g * Math.sin(a)));
            float rc = bounce(ringLeft + speed * frames, r2, s2 - rw) + rw / 2;
            dx = (rc - bx) * (-dy) * g / (F * (by - water));
        }
        Touch.flick(sc.view(), bx, by, dx, dy);
    }
}
