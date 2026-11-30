package pouaccess;

import android.graphics.RectF;

/**
 * Accessibility for one mini-game: what to say when it starts, whether BackTalk direct touch is on
 * while it runs, audio cues every frame, and virtual buttons (for grid games played by swiping).
 */
abstract class Guide {
    Access access;
    Synth synth;

    /** Extra instructions for screen reader players, read after the game's own description. */
    String hint() { return null; }

    /** Whether raw touches go to the game while a round runs (BackTalk direct touch). */
    boolean direct() { return true; }

    /** Called every frame while the round runs (no dialog open). */
    void frame(Object game) {}

    /** Adds virtual buttons while the round runs. Only used when direct() is false. */
    void items(Object game, Screens s) {}

    /** The round stopped or the game was left: silence any sounds. */
    void stop() {}

    /** A new round started (also called the first time a round is seen). */
    void reset(Object game) {}

    // helpers ----------------------------------------------------------------------------------
    void say(String s) { access.say(s); }

    static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    /** Pan for a horizontal position in a screen of the given width: -1 left .. 1 right. */
    static float pan(float x, float width) { return width <= 0 ? 0 : clamp(x / width * 2 - 1, -1, 1); }

    static RectF rect(float x, float y, float w, float h) { return new RectF(x, y, x + w, y + h); }

    static float width(Object game) { return Ref.f(game, "b", 1080); }
    static float height(Object game) { return Ref.f(game, "c", 1920); }

    static int score(Object game) {
        Object v = Ref.call(Ref.get(game, "v0"), "d");
        return v instanceof Integer ? (Integer) v : 0;
    }
}
