package pouaccess;

import android.app.Activity;
import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

/**
 * Started by Android before the game's activity (declared as a provider in the patched manifest),
 * so the accessibility layer needs no changes to the game's own code.
 */
public final class Init extends ContentProvider {
    static final String TAG = "PouAccess";

    @Override
    public boolean onCreate() {
        try {
            Application app = (Application) getContext().getApplicationContext();
            Ref.loader = app.getClassLoader();
            app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                @Override public void onActivityResumed(Activity a) {
                    if (a.getClass().getName().equals("me.pou.app.App")) Access.get().attach(a);
                }
                @Override public void onActivityPaused(Activity a) {
                    if (a.getClass().getName().equals("me.pou.app.App")) Access.get().pause();
                }
                @Override public void onActivityCreated(Activity a, Bundle b) {}
                @Override public void onActivityStarted(Activity a) {}
                @Override public void onActivityStopped(Activity a) {}
                @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
                @Override public void onActivityDestroyed(Activity a) {
                    if (a.getClass().getName().equals("me.pou.app.App")) Access.get().detach(a);
                }
            });
            Log.i(TAG, "Pou Access " + Version.NAME + " loaded");
        } catch (Throwable t) {
            Log.e(TAG, "init failed", t);
        }
        return true;
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
