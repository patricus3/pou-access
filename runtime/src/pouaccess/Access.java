package pouaccess;

import android.app.Activity;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The accessibility layer for Pou. It gives the game's single drawing surface (AppView) a tree of
 * virtual buttons for the screen reader, speaks what changes, adds audio guidance to games, and
 * marks the play area of touch games for BackTalk's direct touch.
 */
final class Access {
    private static final Access INSTANCE = new Access();
    static Access get() { return INSTANCE; }

    /** Games that need fingers on the screen: BackTalk direct touch is turned on while they run. */
    private static final Set<Integer> DIRECT_TOUCH_GAMES = new HashSet<>();
    static {
        for (int id : new int[]{1, 4, 5, 6, 7, 10, 11, 12, 13, 14, 16, 17, 19, 20, 21, 22, 23, 24, 25, 26, 28, 29, 30, 31, 32})
            DIRECT_TOUCH_GAMES.add(id);
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Activity activity;
    private View host;
    private View marker;
    private Screens screens;
    private final Map<Integer, Screens.Item> byId = new HashMap<>();
    private List<Screens.Item> shown = new ArrayList<>();
    private int focused = Integer.MIN_VALUE, hovered = Integer.MIN_VALUE;
    private String lastSignature = "", lastItemsKey = "";
    private long nextRefresh;
    private boolean running;
    private final Synth synth = new Synth();
    private Guide activeGuide;
    private boolean guideRunning;
    private Object lastScreen;
    private boolean lastDirect;
    // alerts
    private Object alertPou;
    private boolean wasHungry, wasSick, wasDirty, wasTired, wasSleeping;

    // ---------------------------------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------------------------------
    void attach(Activity a) {
        activity = a;
        T.use(a); // speak in the game's language
        Icons.load(a.getAssets());
        View v = (View) Ref.sget("me.pou.app.view.AppView", "r");
        if (v == null || v.getParent() == null) {
            ui.postDelayed(() -> { if (activity == a) attach(a); }, 300);
            return;
        }
        if (host != v) {
            host = v;
            screens = new Screens(v);
            v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            v.setAccessibilityDelegate(new Delegate());
            v.setOnHoverListener(this::onHover);
            v.setContentDescription(T.tr("Pou"));
            addMarker(a);
            Log.i(Init.TAG, "attached to AppView");
        }
        Games.init(this, synth);
        synth.start();
        if (!running) {
            running = true;
            Choreographer.getInstance().postFrameCallback(frame);
        }
    }

    void pause() {
        running = false;
        if (activeGuide != null) activeGuide.stop();
        guideRunning = false;
        synth.silence();
        synth.stop();
    }

    void detach(Activity a) {
        if (activity == a) {
            pause();
            activity = null;
            host = null;
            marker = null;
        }
    }

    private final Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
        @Override public void doFrame(long t) {
            if (!running) return;
            try { tick(); } catch (Throwable e) { Log.w(Init.TAG, "tick", e); }
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    private void tick() {
        Object s = Screens.current();
        boolean screenChanged = s != lastScreen;
        lastScreen = s;
        Guide g = guideFor(s);
        if (g != activeGuide) {
            if (activeGuide != null) activeGuide.stop();
            activeGuide = g;
            guideRunning = false;
        }
        boolean run = g != null && roundRunning(s);
        if (run) {
            try {
                if (!guideRunning) g.reset(s);
                g.frame(s);
            } catch (Throwable e) {
                Log.w(Init.TAG, "guide", e);
            }
        } else if (guideRunning && g != null) {
            g.stop();
        }
        guideRunning = run;

        long now = SystemClock.uptimeMillis();
        if (now < nextRefresh && !screenChanged) return;
        nextRefresh = now + 250;
        updateMarker(s);
        if (!enabled()) return;
        refresh();
        alerts(s);
    }

    private boolean enabled() {
        AccessibilityManager am = (AccessibilityManager) host.getContext().getSystemService(android.content.Context.ACCESSIBILITY_SERVICE);
        return am != null && am.isEnabled();
    }

    // ---------------------------------------------------------------------------------------------
    // Items
    // ---------------------------------------------------------------------------------------------
    private void refresh() {
        if (host == null || screens == null) return;
        screens.rebuild();
        List<Screens.Item> list = new ArrayList<>(screens.items);
        StringBuilder key = new StringBuilder();
        Map<Integer, Screens.Item> map = new HashMap<>();
        for (Screens.Item it : list) {
            int id = it.id();
            while (map.containsKey(id)) id++;
            map.put(id, it);
            key.append(id).append(':').append(it.label).append(':').append(it.state)
                    .append(':').append(Math.round(it.r.left)).append(',').append(Math.round(it.r.top)).append(';');
        }
        byId.clear();
        byId.putAll(map);
        shown = list;
        String k = key.toString();
        if (!k.equals(lastItemsKey)) {
            lastItemsKey = k;
            sendContentChanged();
        }
        String sig = screens.signature;
        if (!sig.equals(lastSignature)) {
            boolean first = lastSignature.isEmpty();
            lastSignature = sig;
            if (!first && !Touch.busy()) announceScreen();
            else if (!first) ui.postDelayed(this::announceScreen, 400);
        }
    }

    private void announceScreen() {
        if (screens == null) return;
        if (screens.panel != null && Ref.is(screens.panel, "w41") && !Ref.b(screens.panel, "H") && Ref.is(screens.screen, "q51")) {
            say(intro(screens.screen)); // a game's start screen
        } else if (screens.panel != null) {
            // read a dialog's texts, e.g. a game's result: "Pou fell! Score: 12"
            StringBuilder sb = new StringBuilder();
            int n = 0;
            for (Screens.Item it : screens.items) {
                if (it.action != null) continue;
                if (sb.length() > 0) sb.append(". ");
                sb.append(it.label);
                if (++n >= 6) break;
            }
            say(sb.length() > 0 ? sb.toString() : "Menu");
        } else if (Ref.is(screens.screen, "q51")) {
            boolean direct = isDirect(screens.screen);
            say(screens.title + (direct ? ". Direct touch." : ""));
        } else if (!screens.title.isEmpty()) {
            say(screens.title);
        }
    }

    void refreshSoon(long delayMs) {
        if (host == null) return;
        ui.postDelayed(() -> nextRefresh = 0, delayMs);
    }

    void say(String text) {
        if (host == null || text == null || text.isEmpty()) return;
        ui.post(() -> {
            if (host == null) return;
            AccessibilityManager am = (AccessibilityManager) host.getContext().getSystemService(android.content.Context.ACCESSIBILITY_SERVICE);
            if (am == null || !am.isEnabled()) return;
            AccessibilityEvent e = new AccessibilityEvent(AccessibilityEvent.TYPE_ANNOUNCEMENT);
            e.setPackageName(host.getContext().getPackageName());
            e.setClassName(getClass().getName());
            e.getText().add(T.tr(text));
            am.sendAccessibilityEvent(e);
        });
    }

    // ---------------------------------------------------------------------------------------------
    // Spoken alerts from Pou's state (xm3: m hungry, q sick, t dirty, z tired, y sleeping)
    // ---------------------------------------------------------------------------------------------
    private void alerts(Object s) {
        if (!Ref.b(s, "k")) return; // only for your own Pou
        Object p = Ref.get(s, "j");
        if (p == null) return;
        boolean hungry = Ref.b(p, "m"), sick = Ref.b(p, "q"), dirty = Ref.b(p, "t"), tired = Ref.b(p, "z"), sleeping = Ref.b(p, "y");
        if (p == alertPou) {
            if (hungry && !wasHungry) say("Pou is hungry!");
            if (sick && !wasSick) say("Pou is sick! Give it a health potion.");
            if (dirty && !wasDirty) say("Pou is dirty!");
            if (tired && !wasTired) say("Pou is sleepy! Turn off the light.");
            if (!sleeping && wasSleeping) say("Pou is awake!");
        }
        alertPou = p;
        wasHungry = hungry; wasSick = sick; wasDirty = dirty; wasTired = tired; wasSleeping = sleeping;
    }

    // ---------------------------------------------------------------------------------------------
    // Direct touch marker for BackTalk (dev.nvgt.capability.DIRECT_TOUCH_REGIONS)
    // ---------------------------------------------------------------------------------------------
    private void addMarker(Activity a) {
        int id = a.getResources().getIdentifier("dev_nvgt_direct_touch_region", "id", a.getPackageName());
        ViewGroup content = a.findViewById(android.R.id.content);
        if (content == null) return;
        if (marker != null && marker.getParent() instanceof ViewGroup) ((ViewGroup) marker.getParent()).removeView(marker);
        View m = new View(a) {
            @Override public boolean onTouchEvent(MotionEvent e) { return false; }
            @Override public boolean dispatchHoverEvent(MotionEvent e) { return false; }
        };
        if (id != 0) m.setId(id);
        m.setContentDescription(T.tr("Game area"));
        m.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        m.setClickable(false);
        m.setFocusable(false);
        m.setVisibility(View.GONE);
        content.addView(m, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        marker = m;
        if (id == 0) Log.w(Init.TAG, "no dev_nvgt_direct_touch_region id resource; direct touch unavailable");
    }

    static Guide guideFor(Object s) {
        return Ref.is(s, "q51") ? Games.get(Screens.gameId(s)) : null;
    }

    static boolean roundRunning(Object s) {
        return Ref.is(s, "q51") && Ref.b(s, "q0") && Ref.get(s, "b0") == null;
    }

    static boolean isDirect(Object s) {
        if (!roundRunning(s)) return false;
        Guide g = guideFor(s);
        return g != null ? g.direct() : DIRECT_TOUCH_GAMES.contains(Screens.gameId(s));
    }

    /** The game's description and the accessible instructions, for its start screen. */
    private String intro(Object game) {
        int id = Screens.gameId(game);
        StringBuilder sb = new StringBuilder(Screens.gameTitle(game));
        try {
            android.content.res.Resources r = host.getResources();
            int res = r.getIdentifier("game" + id + "_desc", "string", host.getContext().getPackageName());
            if (res != 0) sb.append(". ").append(r.getString(res));
        } catch (Throwable ignored) {}
        Guide g = Games.get(id);
        String hint = g == null ? null : g.hint();
        if (hint != null) sb.append(" ").append(hint);
        return sb.toString();
    }

    private void updateMarker(Object s) {
        if (marker == null || host == null) return;
        boolean direct = isDirect(s);
        if (direct) {
            // leave the pause button above the play area for the screen reader
            float scale = Touch.scale();
            float top = 0;
            Object pause = Ref.get(s, "r0");
            RectF pr = Screens.rectOf(pause);
            if (pr != null) top = pr.bottom;
            top = Math.max(top, Ref.f(s, "o", 0));
            int topPx = Math.round(top * scale) + 4;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) marker.getLayoutParams();
            if (lp.topMargin != topPx) {
                lp.topMargin = topPx;
                marker.setLayoutParams(lp);
            }
        }
        if (direct != lastDirect) {
            lastDirect = direct;
            marker.setVisibility(direct ? View.VISIBLE : View.GONE);
            marker.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Virtual view tree
    // ---------------------------------------------------------------------------------------------
    private final class Delegate extends View.AccessibilityDelegate {
        final Provider provider = new Provider();
        @Override public AccessibilityNodeProvider getAccessibilityNodeProvider(View v) { return provider; }
    }

    private Rect screenRect(RectF r) {
        int[] loc = new int[2];
        host.getLocationOnScreen(loc);
        float s = Touch.scale();
        Rect out = new Rect(Math.round(loc[0] + r.left * s), Math.round(loc[1] + r.top * s),
                Math.round(loc[0] + r.right * s), Math.round(loc[1] + r.bottom * s));
        Rect hostRect = new Rect(loc[0], loc[1], loc[0] + host.getWidth(), loc[1] + host.getHeight());
        if (!out.intersect(hostRect)) out.setEmpty();
        return out;
    }

    private final class Provider extends AccessibilityNodeProvider {
        @Override
        public AccessibilityNodeInfo createAccessibilityNodeInfo(int id) {
            if (host == null) return null;
            if (id == View.NO_ID) {
                AccessibilityNodeInfo info = new AccessibilityNodeInfo(host);
                host.onInitializeAccessibilityNodeInfo(info);
                info.setContentDescription(null);
                if (screens != null && screens.scrollable()) {
                    info.setScrollable(true);
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
                }
                for (Screens.Item it : shown) {
                    Integer vid = idOf(it);
                    if (vid != null) info.addChild(host, vid);
                }
                return info;
            }
            Screens.Item it = byId.get(id);
            if (it == null) return null;
            AccessibilityNodeInfo info = new AccessibilityNodeInfo(host, id);
            info.setParent(host);
            info.setPackageName(host.getContext().getPackageName());
            info.setClassName(it.action != null ? "android.widget.Button" : "android.widget.TextView");
            String label = T.tr(it.label);
            if (it.state != null) {
                String state = T.tr(it.state);
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    info.setText(label);
                    info.setStateDescription(state);
                } else {
                    info.setText(label + ", " + state);
                }
            } else {
                info.setText(label);
            }
            info.setHeading(it.heading);
            info.setEnabled(true);
            info.setImportantForAccessibility(true);
            info.setScreenReaderFocusable(true);
            Rect r = screenRect(it.r);
            if (r.isEmpty() && it.place != null) r = screenRect(it.place); // a list row scrolled out of view
            info.setBoundsInScreen(r);
            info.setVisibleToUser(!r.isEmpty());
            if (it.action != null) {
                info.setClickable(true);
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
            }
            if (focused == id) {
                info.setAccessibilityFocused(true);
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS);
            } else {
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS);
            }
            return info;
        }

        @Override
        public boolean performAction(int id, int action, Bundle args) {
            if (host == null) return false;
            if (id == View.NO_ID) {
                if ((action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                        && screens != null && screens.scrollPage(action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                    nextRefresh = 0;
                    return true;
                }
                return host.performAccessibilityAction(action, args);
            }
            Screens.Item it = byId.get(id);
            if (it == null) return false;
            switch (action) {
                case AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS:
                    if (it.reveal != null) { // scroll the list so this row is on screen
                        try { it.reveal.run(); } catch (Throwable e) { Log.w(Init.TAG, "reveal", e); }
                        nextRefresh = 0;
                    }
                    if (focused != id) {
                        int old = focused;
                        focused = id;
                        if (old != Integer.MIN_VALUE) send(old, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED);
                        send(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED);
                    }
                    return true;
                case AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS:
                    if (focused == id) {
                        focused = Integer.MIN_VALUE;
                        send(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED);
                    }
                    return true;
                case AccessibilityNodeInfo.ACTION_CLICK:
                    if (it.action == null) return false;
                    try { it.action.run(); } catch (Throwable e) { Log.w(Init.TAG, "click", e); }
                    send(id, AccessibilityEvent.TYPE_VIEW_CLICKED);
                    nextRefresh = 0;
                    return true;
                default:
                    return false;
            }
        }

        @Override
        public AccessibilityNodeInfo findFocus(int focus) {
            if (focus == AccessibilityNodeInfo.FOCUS_ACCESSIBILITY && focused != Integer.MIN_VALUE && byId.containsKey(focused))
                return createAccessibilityNodeInfo(focused);
            return null;
        }
    }

    private Integer idOf(Screens.Item it) {
        for (Map.Entry<Integer, Screens.Item> e : byId.entrySet()) if (e.getValue() == it) return e.getKey();
        return null;
    }

    private void send(int id, int type) {
        if (host == null) return;
        ViewParent parent = host.getParent();
        if (parent == null) return;
        AccessibilityEvent e = new AccessibilityEvent(type);
        e.setSource(host, id);
        e.setPackageName(host.getContext().getPackageName());
        Screens.Item it = byId.get(id);
        if (it != null) {
            e.setClassName(it.action != null ? "android.widget.Button" : "android.widget.TextView");
            String text = T.tr(it.label);
            if (it.state != null) text += ", " + T.tr(it.state);
            e.getText().add(text);
        }
        parent.requestSendAccessibilityEvent(host, e);
    }

    private void sendContentChanged() {
        if (host == null || host.getParent() == null) return;
        AccessibilityEvent e = new AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        e.setContentChangeTypes(AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE);
        e.setSource(host);
        e.setPackageName(host.getContext().getPackageName());
        host.getParent().requestSendAccessibilityEvent(host, e);
        if (focused != Integer.MIN_VALUE && !byId.containsKey(focused)) focused = Integer.MIN_VALUE;
    }

    /** Explore by touch: the item under the finger gets announced. */
    private boolean onHover(View v, MotionEvent e) {
        if (shown.isEmpty()) return false;
        float s = Touch.scale();
        float x = e.getX() / s, y = e.getY() / s;
        int hit = Integer.MIN_VALUE;
        float bestArea = Float.MAX_VALUE;
        for (Map.Entry<Integer, Screens.Item> en : byId.entrySet()) {
            RectF r = en.getValue().r;
            if (r.contains(x, y)) {
                float area = r.width() * r.height();
                if (area < bestArea) { bestArea = area; hit = en.getKey(); }
            }
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_HOVER_ENTER:
            case MotionEvent.ACTION_HOVER_MOVE:
                if (hit != hovered) {
                    int old = hovered;
                    hovered = hit;
                    if (hit != Integer.MIN_VALUE) send(hit, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER);
                    if (old != Integer.MIN_VALUE) send(old, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT);
                }
                return true;
            case MotionEvent.ACTION_HOVER_EXIT:
                if (hovered != Integer.MIN_VALUE) send(hovered, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT);
                hovered = Integer.MIN_VALUE;
                return true;
            default:
                return true;
        }
    }
}
