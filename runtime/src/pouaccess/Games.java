package pouaccess;

import java.util.HashMap;
import java.util.Map;

/** The guide for each mini-game, by the game's id (s41.f()). */
final class Games {
    private static final Map<Integer, Guide> GUIDES = new HashMap<>();
    private static boolean ready;

    private Games() {}

    static synchronized void init(Access access, Synth synth) {
        if (ready) return;
        ready = true;
        add(21, new HillDrive());
        GameGuides.registerAll();
        for (Guide g : GUIDES.values()) { g.access = access; g.synth = synth; }
    }

    static void add(int id, Guide g) { GUIDES.put(id, g); }

    static Guide get(int id) { return GUIDES.get(id); }
}
