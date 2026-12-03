package pouaccess;

import android.content.Context;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Translates what the accessibility layer says into the game's language, at the point of speech.
 * The code speaks English; runtime/i18n/LANG.tsv files hold "English template TAB translation"
 * lines, where {0}, {1}... stand for parts that vary (numbers, the game's own texts). A text is
 * matched whole, then sentence by sentence, then part by part between commas, so the game's own
 * (already translated) texts pass through unchanged. Anything not found stays English.
 */
final class T {
    private static String lang = "en";
    private static Map<String, String> exact = new HashMap<>();
    private static List<Object[]> patterns = new ArrayList<>(); // {Pattern, translation}
    private static final Map<String, String> cache = new LinkedHashMap<String, String>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> e) { return size() > 3000; }
    };
    private static final Pattern SENTENCE = Pattern.compile("(?<=[.!?:])\\s+");
    private static final Pattern COMMA = Pattern.compile(",\\s+");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\d)\\}");

    private T() {}

    /** Picks the game's current language (Pou sets it on its activity). */
    static synchronized void use(Context c) {
        String code = "en";
        try {
            Locale l = c.getResources().getConfiguration().getLocales().get(0);
            code = l.getLanguage();
            if (code.equals("pt")) code = "BR".equalsIgnoreCase(l.getCountry()) || l.getCountry().isEmpty() ? "pt-BR" : "pt-PT";
            if (code.equals("uk")) code = "ua";
            if (code.equals("tl")) code = "fil";
            if (code.equals("in")) code = "id";
        } catch (Throwable ignored) {}
        load(code);
    }

    /** Loads a language's phrases (package-private for tests). */
    static synchronized void load(String code) {
        if (code.equals(lang)) return;
        lang = code;
        exact = new HashMap<>();
        patterns = new ArrayList<>();
        cache.clear();
        String data = I18nData.get(code);
        if (data == null) return;
        for (String line : data.split("\n")) {
            int tab = line.indexOf('\t');
            if (tab <= 0) continue;
            String en = line.substring(0, tab), tr = line.substring(tab + 1);
            if (tr.isEmpty()) continue;
            if (en.indexOf('{') < 0) { exact.put(norm(en), tr); continue; }
            StringBuilder re = new StringBuilder("(?i)");
            Matcher m = PLACEHOLDER.matcher(en);
            int last = 0;
            List<Integer> order = new ArrayList<>();
            while (m.find()) {
                re.append(Pattern.quote(en.substring(last, m.start()))).append("(.+?)");
                order.add(Integer.parseInt(m.group(1)));
                last = m.end();
            }
            re.append(Pattern.quote(en.substring(last)));
            int[] o = new int[order.size()];
            for (int i = 0; i < o.length; i++) o[i] = order.get(i);
            patterns.add(new Object[]{Pattern.compile(re.toString(), Pattern.DOTALL), tr, o, en.length(), en.startsWith("{")});
        }
        // most specific (longest) templates first
        patterns.sort((a, b) -> Integer.compare((Integer) b[3], (Integer) a[3]));
    }

    static String lang() { return lang; }

    private static String norm(String s) { return s.trim().toLowerCase(Locale.ROOT); }

    /** End punctuation the language's way (Chinese and Japanese full stop). */
    private static String stop(String end) {
        if (("ja".equals(lang) || "zh".equals(lang)) && end.equals(".")) return "。";
        return end;
    }

    /** The text in the game's language (as far as there are translations). */
    static synchronized String tr(String s) {
        if (s == null || s.isEmpty() || "en".equals(lang) || (exact.isEmpty() && patterns.isEmpty())) return s;
        String c = cache.get(s);
        if (c != null) return c;
        String out = whole(s, 0);
        cache.put(s, out);
        return out;
    }

    private static String whole(String s, int depth) {
        String t = one(s, depth);
        if (t != null) return t;
        // sentence by sentence, then between commas
        String[] parts = SENTENCE.split(s);
        if (parts.length > 1) return joinTranslated(s, SENTENCE, depth);
        if (COMMA.matcher(s).find()) return joinTranslated(s, COMMA, depth);
        return s;
    }

    private static String joinTranslated(String s, Pattern sep, int depth) {
        StringBuilder out = new StringBuilder();
        Matcher m = sep.matcher(s);
        int last = 0;
        while (m.find()) {
            out.append(piece(s.substring(last, m.start()), sep, depth)).append(m.group());
            last = m.end();
        }
        out.append(piece(s.substring(last), sep, depth));
        return out.toString();
    }

    private static String piece(String p, Pattern sep, int depth) {
        String t = one(p, depth);
        if (t != null) return t;
        if (sep == SENTENCE && COMMA.matcher(p).find()) return joinTranslated(p, COMMA, depth);
        return p;
    }

    /** One piece as a whole: an exact phrase or a template, ignoring a trailing full stop. */
    private static String one(String s, int depth) {
        String core = s.trim();
        String end = "";
        while (!core.isEmpty() && ".!?:".indexOf(core.charAt(core.length() - 1)) >= 0) {
            end = core.charAt(core.length() - 1) + end;
            core = core.substring(0, core.length() - 1);
        }
        if (core.isEmpty()) return null;
        String e = exact.get(norm(core));
        if (e != null) return e + stop(end);
        if (depth > 2) return null;
        for (Object[] p : patterns) {
            Matcher m = ((Pattern) p[0]).matcher(core);
            if (!m.matches()) continue;
            boolean noComma = (Boolean) p[4];
            boolean spans = false; // a placeholder never covers several sentences (or commas for leading-placeholder templates)
            for (int i = 1; i <= m.groupCount() && !spans; i++) {
                String g = m.group(i);
                spans = SENTENCE.matcher(g).find() || (noComma && COMMA.matcher(g).find());
            }
            if (spans) continue;
            String tr = (String) p[1];
            int[] order = (int[]) p[2];
            for (int i = 0; i < order.length; i++) {
                String g = m.group(i + 1);
                tr = tr.replace("{" + order[i] + "}", whole(g, depth + 1));
            }
            return tr + stop(end);
        }
        return null;
    }
}
