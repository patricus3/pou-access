package pouaccess;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Null-safe reflection on Pou's obfuscated classes. Every lookup is cached, and anything missing
 * (a renamed field after a game update) quietly gives the default instead of crashing the game.
 */
final class Ref {
    private static final Map<String, Field> FIELDS = new HashMap<>();
    private static final Map<String, Method> METHODS = new HashMap<>();
    private static final Map<String, Class<?>> CLASSES = new HashMap<>();
    private static final Object MISSING_FIELD;
    static {
        Field f = null;
        try { f = Ref.class.getDeclaredField("FIELDS"); } catch (Exception ignored) {}
        MISSING_FIELD = f;
    }
    static ClassLoader loader = Ref.class.getClassLoader();

    private Ref() {}

    static synchronized Class<?> cls(String name) {
        if (CLASSES.containsKey(name)) return CLASSES.get(name);
        Class<?> c = null;
        try { c = Class.forName(name, false, loader); } catch (Throwable ignored) {}
        CLASSES.put(name, c);
        return c;
    }

    static boolean is(Object o, String cls) {
        Class<?> c = cls(cls);
        return o != null && c != null && c.isInstance(o);
    }

    static synchronized Field field(Class<?> c, String name) {
        String key = c.getName() + '#' + name;
        Field f = FIELDS.get(key);
        if (f != null) return f == MISSING_FIELD ? null : f;
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            try {
                f = k.getDeclaredField(name);
                f.setAccessible(true);
                break;
            } catch (Throwable ignored) {}
        }
        FIELDS.put(key, f == null ? (Field) MISSING_FIELD : f);
        return f;
    }

    static Object get(Object o, String name) {
        if (o == null) return null;
        Field f = field(o.getClass(), name);
        try { return f == null ? null : f.get(o); } catch (Throwable e) { return null; }
    }

    static Object sget(String cls, String name) {
        Class<?> c = cls(cls);
        if (c == null) return null;
        Field f = field(c, name);
        try { return f == null ? null : f.get(null); } catch (Throwable e) { return null; }
    }

    static void set(Object o, String name, Object v) {
        if (o == null) return;
        Field f = field(o.getClass(), name);
        try { if (f != null) f.set(o, v); } catch (Throwable ignored) {}
    }

    static float f(Object o, String name, float def) {
        Object v = get(o, name);
        return v instanceof Number ? ((Number) v).floatValue() : def;
    }

    static double d(Object o, String name, double def) {
        Object v = get(o, name);
        return v instanceof Number ? ((Number) v).doubleValue() : def;
    }

    static int i(Object o, String name, int def) {
        Object v = get(o, name);
        return v instanceof Number ? ((Number) v).intValue() : def;
    }

    static boolean b(Object o, String name) {
        Object v = get(o, name);
        return v instanceof Boolean && (Boolean) v;
    }

    static float sf(String cls, String name, float def) {
        Object v = sget(cls, name);
        return v instanceof Number ? ((Number) v).floatValue() : def;
    }

    /** Calls a method by name and argument count (arguments are matched loosely). */
    static Object call(Object target, String name, Object... args) {
        if (target == null) return null;
        return invoke(target.getClass(), target, name, args);
    }

    static Object scall(String cls, String name, Object... args) {
        Class<?> c = cls(cls);
        return c == null ? null : invoke(c, null, name, args);
    }

    private static Object invoke(Class<?> c, Object target, String name, Object[] args) {
        String key = c.getName() + '.' + name + '/' + args.length;
        Method m;
        synchronized (Ref.class) {
            m = METHODS.get(key);
            if (m == null && !METHODS.containsKey(key)) {
                outer:
                for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
                    for (Method x : k.getDeclaredMethods()) {
                        if (x.getName().equals(name) && x.getParameterTypes().length == args.length && accepts(x.getParameterTypes(), args)) {
                            x.setAccessible(true);
                            m = x;
                            break outer;
                        }
                    }
                }
                METHODS.put(key, m);
            }
        }
        if (m == null) return null;
        try { return m.invoke(target, args); } catch (Throwable e) { return null; }
    }

    private static boolean accepts(Class<?>[] types, Object[] args) {
        for (int i = 0; i < types.length; i++) {
            Class<?> t = types[i];
            Object a = args[i];
            if (a == null) { if (t.isPrimitive()) return false; continue; }
            if (t == int.class) { if (!(a instanceof Integer)) return false; }
            else if (t == float.class) { if (!(a instanceof Float)) return false; }
            else if (t == double.class) { if (!(a instanceof Double)) return false; }
            else if (t == boolean.class) { if (!(a instanceof Boolean)) return false; }
            else if (t == long.class) { if (!(a instanceof Long)) return false; }
            else if (t.isPrimitive() || !t.isInstance(a)) return false;
        }
        return true;
    }

    /** Non-static fields of the given type declared between cls (inclusive) and stop (exclusive). */
    static List<Field> fieldsOfType(Class<?> cls, Class<?> type, Class<?> stop) {
        List<Field> out = new ArrayList<>();
        if (type == null) return out;
        for (Class<?> k = cls; k != null && k != Object.class && k != stop; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                if (type.isAssignableFrom(f.getType())) {
                    try { f.setAccessible(true); out.add(f); } catch (Throwable ignored) {}
                }
            }
        }
        return out;
    }
}
