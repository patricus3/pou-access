package live.posix.pouaccess;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Pou Access: downloads the official Pou from APKPure, checks the developer's signature, adds the
 * screen reader accessibility layer, signs it with this phone's own key and installs it. Later runs
 * update the game in place, which keeps progress. No game files are shipped with this app.
 */
public class MainActivity extends Activity {
    static final String ACTION_INSTALL = "live.posix.pouaccess.INSTALL_STATUS";
    static final int REQ_EXPORT = 1, REQ_IMPORT = 2;
    static final int NONE = 0, OFFICIAL = 1, MINE = 2, OTHER = 3;

    final Handler ui = new Handler(Looper.getMainLooper());
    TextView status, info;
    Button gameBtn, openBtn, checkBtn, exportBtn, importBtn;
    volatile boolean busy;
    Keys keys;
    Patcher.Latest latest;
    boolean installAfterUninstall;
    String installingVersion;
    boolean firstInstall;

    // ---------------------------------------------------------------------------------------------
    // Layout (built in code; plain native views, so screen readers read everything)
    // ---------------------------------------------------------------------------------------------
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Pou Access");
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        col.setPadding(pad, pad, pad, pad);

        TextView h = text("Pou accessibility", 22);
        h.setAccessibilityHeading(true);
        col.addView(h);
        status = text("Starting…", 18);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        col.addView(status);
        info = text("", 16);
        col.addView(info);

        gameBtn = button("Install Pou", v -> onGameButton());
        openBtn = button("Open Pou", v -> openGame());
        checkBtn = button("Check for updates", v -> checkAll());
        col.addView(gameBtn);
        col.addView(openBtn);
        col.addView(checkBtn);

        TextView hh = text("How to play", 20);
        hh.setAccessibilityHeading(true);
        col.addView(hh);
        col.addView(text("Explore the screen or swipe through the buttons. Double tap food or soap to feed or wash Pou. "
                + "Touch games turn on BackTalk direct touch while they run; the pause button at the top stays reachable. "
                + "In Hill Drive, hold the right half to drive and the left half to reverse. The road tone rises for uphill and "
                + "falls for downhill, a pulsing warning means you are tipping over, chimes are coins and deep bells are fuel.", 16));

        TextView kh = text("Your signing key", 20);
        kh.setAccessibilityHeading(true);
        col.addView(kh);
        col.addView(text("The game is signed with a key made on this phone. Updates only install over the game "
                + "(keeping your progress) when they are signed with the same key. Android backs it up with this app's data, "
                + "but you can also save it to a file, for example to move to a new phone.", 16));
        exportBtn = button("Save key backup to a file", v -> exportKey());
        importBtn = button("Restore key from a backup file", v -> importKey());
        col.addView(exportBtn);
        col.addView(importBtn);

        TextView ah = text("About", 20);
        ah.setAccessibilityHeading(true);
        col.addView(ah);
        col.addView(text("Version " + BuildInfo.VERSION + ", made for Pou " + Patcher.TESTED_GAME_VERSION + ". The game is downloaded "
                + "from APKPure and only used when it carries the developer's own signature. Because it is re-signed, "
                + "Google sign-in and in-app purchases will not work in the accessible version; log in to a Pou account to keep "
                + "your Pou safe. Pou belongs to its developer; this app only adds accessibility to your own copy.", 16));

        ScrollView sv = new ScrollView(this);
        sv.setFitsSystemWindows(true);
        sv.addView(col);
        setContentView(sv);

        IntentFilter f = new IntentFilter(ACTION_INSTALL);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(installReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(installReceiver, f);

        checkAll();
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(installReceiver); } catch (Exception ignored) {}
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (installAfterUninstall && !busy) {
            installAfterUninstall = false;
            if (gameState() == NONE) startPatch();
            else say("Pou is still installed, so nothing was changed.");
        } else if (!busy && keys != null) {
            refreshInfo();
        }
    }

    TextView text(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setPadding(0, dp(6), 0, dp(6));
        return t;
    }

    Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        b.setLayoutParams(lp);
        return b;
    }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    void say(String s) { ui.post(() -> status.setText(s)); }

    void setBusy(boolean b) {
        busy = b;
        ui.post(() -> {
            for (Button x : new Button[]{gameBtn, checkBtn, exportBtn, importBtn}) x.setEnabled(!b);
        });
    }

    // ---------------------------------------------------------------------------------------------
    // What is installed
    // ---------------------------------------------------------------------------------------------
    PackageInfo gameInfo() {
        try {
            return getPackageManager().getPackageInfo(Patcher.GAME, PackageManager.GET_SIGNING_CERTIFICATES);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    int gameState() {
        PackageInfo pi = gameInfo();
        if (pi == null) return NONE;
        Signature[] s = pi.signingInfo == null ? null : pi.signingInfo.getApkContentsSigners();
        if (s == null || s.length == 0) return OTHER;
        String fp = Patcher.sha256(s[0].toByteArray());
        if (fp.equals(Patcher.OFFICIAL_CERT)) return OFFICIAL;
        if (keys != null && fp.equals(keys.fingerprint())) return MINE;
        return OTHER;
    }

    void refreshInfo() {
        ui.post(() -> {
            PackageInfo pi = gameInfo();
            int st = gameState();
            String have = pi == null ? null : pi.versionName;
            StringBuilder sb = new StringBuilder();
            switch (st) {
                case NONE: sb.append("Pou is not installed."); break;
                case OFFICIAL: sb.append("Pou ").append(have).append(" is installed: the official version, without accessibility."); break;
                case MINE: sb.append("Pou ").append(have).append(" is installed with accessibility."); break;
                default: sb.append("Pou ").append(have).append(" is installed, but signed with a different key (another phone, the PC patcher, or a lost key)."); break;
            }
            if (latest != null && latest.version != null) sb.append("\nLatest game version: ").append(latest.version).append('.');
            info.setText(sb.toString());
            boolean newer = latest != null && Patcher.newer(latest.version, have);
            switch (st) {
                case NONE: gameBtn.setText("Install Pou with accessibility"); break;
                case OFFICIAL:
                case OTHER: gameBtn.setText("Replace it with the accessible version"); break;
                default: gameBtn.setText(newer ? "Update Pou to " + latest.version : "Reinstall with this app's accessibility"); break;
            }
            openBtn.setVisibility(pi == null ? View.GONE : View.VISIBLE);
        });
    }

    // ---------------------------------------------------------------------------------------------
    // Checking for updates
    // ---------------------------------------------------------------------------------------------
    void checkAll() {
        if (busy) return;
        setBusy(true);
        say("Checking for updates…");
        new Thread(() -> {
            List<String> problems = new ArrayList<>();
            try {
                if (keys == null) keys = Keys.loadOrCreate(getFilesDir());
            } catch (Exception e) {
                problems.add("Could not create the signing key: " + e.getMessage());
            }
            try {
                latest = Patcher.apkpureLatest();
            } catch (Exception e) {
                problems.add("Could not reach APKPure: " + e.getMessage());
            }
            setBusy(false);
            refreshInfo();
            ui.post(() -> {
                PackageInfo pi = gameInfo();
                String msg;
                if (!problems.isEmpty()) msg = String.join(" ", problems);
                else if (pi == null) msg = "Ready. Press Install to get Pou with accessibility.";
                else if (latest != null && Patcher.newer(latest.version, pi.versionName) && gameState() == MINE)
                    msg = "A game update is available: " + latest.version + ".";
                else msg = "Everything is up to date.";
                status.setText(msg);
            });
        }).start();
    }

    byte[] accessDex() throws Exception {
        try (InputStream in = getAssets().open("pou-access.dex")) { return Patcher.readAll(in); }
    }

    // ---------------------------------------------------------------------------------------------
    // Installing the game
    // ---------------------------------------------------------------------------------------------
    void onGameButton() {
        if (busy) return;
        int st = gameState();
        if (st == OFFICIAL || st == OTHER) {
            String why = st == OFFICIAL
                    ? "Pou is installed from Google Play. Android only lets the accessible version replace it after it is uninstalled."
                    : "The installed Pou is signed with a different key, so Android only lets this version replace it after it is uninstalled. "
                      + "If you have a key backup from the phone or PC that installed it, restore that instead to keep your progress.";
            new AlertDialog.Builder(this)
                    .setTitle("Uninstall the current game first?")
                    .setMessage(why + "\n\nUninstalling DELETES THE POU SAVED ON THIS PHONE unless you are logged in to a Pou "
                            + "account (in Pou: Menu, then Account). Log in or register first, then log in again after installing. "
                            + "This is only needed once: later updates keep your progress.")
                    .setPositiveButton("Uninstall and continue", (d, w) -> {
                        installAfterUninstall = true;
                        startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + Patcher.GAME)));
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }
        startPatch();
    }

    boolean canInstall() {
        if (getPackageManager().canRequestPackageInstalls()) return true;
        new AlertDialog.Builder(this)
                .setTitle("Allow installing")
                .setMessage("To install the game, Android needs you to allow this app to install apps. "
                        + "On the next screen, turn on \"Allow from this source\", then come back and press the button again.")
                .setPositiveButton("Open settings", (d, w) -> startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()))))
                .setNegativeButton("Cancel", null)
                .show();
        return false;
    }

    void startPatch() {
        if (busy || !canInstall()) return;
        setBusy(true);
        firstInstall = gameState() == NONE;
        new Thread(() -> {
            File work = new File(getCacheDir(), "work");
            try {
                Patcher.deleteTree(work);
                work.mkdirs();
                if (keys == null) keys = Keys.loadOrCreate(getFilesDir());
                byte[] dex = accessDex();
                say("Finding the latest game version…");
                latest = Patcher.apkpureLatest();
                installingVersion = latest.version;
                File bundle = new File(work, "download");
                Patcher.download(latest.url, bundle, "Pou " + (latest.version == null ? "" : latest.version), this::say);
                say("Unpacking…");
                List<File> apks = Patcher.extractApks(bundle, work, Build.SUPPORTED_ABIS);
                bundle.delete();
                say("Checking the developer's signature…");
                for (File f : apks) Patcher.verifyOfficial(f);
                List<File> out = new ArrayList<>();
                int i = 0;
                for (File f : apks) {
                    i++;
                    say("Adding accessibility and signing, part " + i + " of " + apks.size() + "…");
                    File unsigned = new File(work, "unsigned-" + f.getName());
                    File signed = new File(work, "signed-" + f.getName());
                    Patcher.rewrite(f, unsigned, Patcher.isBase(f), dex);
                    f.delete();
                    Patcher.sign(unsigned, signed, keys.key, keys.cert);
                    unsigned.delete();
                    out.add(signed);
                }
                say("Installing. Android will ask you to confirm.");
                install(Patcher.GAME, out);
            } catch (SecurityException e) {
                Patcher.deleteTree(work);
                say("Stopped for safety: " + e.getMessage());
                setBusy(false);
            } catch (Throwable e) {
                Patcher.deleteTree(work);
                say("Something went wrong: " + e);
                setBusy(false);
            }
        }).start();
    }

    void install(String pkg, List<File> apks) throws Exception {
        PackageInstaller pi = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(pkg);
        int id = pi.createSession(p);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            for (File f : apks) {
                try (InputStream in = new FileInputStream(f); OutputStream o = s.openWrite(f.getName(), 0, f.length())) {
                    Patcher.copy(in, o);
                    s.fsync(o);
                }
            }
            Intent i = new Intent(ACTION_INSTALL).setPackage(getPackageName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            s.commit(PendingIntent.getBroadcast(this, id, i, flags).getIntentSender());
        }
    }

    final BroadcastReceiver installReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent intent) {
            int st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(confirm);
                }
                return;
            }
            Patcher.deleteTree(new File(getCacheDir(), "work"));
            setBusy(false);
            if (st == PackageInstaller.STATUS_SUCCESS) {
                say("Done. Pou " + (installingVersion == null ? "" : installingVersion + " ")
                        + "is installed with accessibility." + (firstInstall ? "" : " Your progress was kept."));
                refreshInfo();
            } else if (st == PackageInstaller.STATUS_FAILURE_ABORTED) {
                say("Installation was cancelled.");
            } else if (st == PackageInstaller.STATUS_FAILURE_CONFLICT || (msg != null && msg.contains("UPDATE_INCOMPATIBLE"))) {
                say("Android refused: the installed game has a different signature. Press the button again to replace it.");
                refreshInfo();
            } else if (st == PackageInstaller.STATUS_FAILURE_STORAGE) {
                say("Not enough storage space. About 400 megabytes are needed while installing.");
            } else {
                say("Installation failed: " + (msg == null ? "unknown reason" : msg));
            }
        }
    };

    void openGame() {
        Intent i = getPackageManager().getLaunchIntentForPackage(Patcher.GAME);
        if (i != null) startActivity(i);
        else say("Pou is not installed.");
    }

    // ---------------------------------------------------------------------------------------------
    // Key backup
    // ---------------------------------------------------------------------------------------------
    void exportKey() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "pou-access-key.pouakey");
        startActivityForResult(i, REQ_EXPORT);
    }

    void importKey() {
        new AlertDialog.Builder(this)
                .setTitle("Restore a key backup?")
                .setMessage("This replaces the key on this phone. Use it when moving to a new phone, or to keep updating a game "
                        + "that was installed with that key.")
                .setPositiveButton("Choose file", (d, w) -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_IMPORT))
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            if (req == REQ_EXPORT) {
                if (keys == null) keys = Keys.loadOrCreate(getFilesDir());
                try (OutputStream o = getContentResolver().openOutputStream(uri)) { o.write(Keys.exportBackup(getFilesDir())); }
                say("Key backup saved. Keep it private: anyone with it could make updates for your game.");
            } else if (req == REQ_IMPORT) {
                byte[] bytes;
                try (InputStream in = getContentResolver().openInputStream(uri)) { bytes = Patcher.readAll(in); }
                keys = Keys.importBackup(getFilesDir(), bytes);
                say("Key restored." + (gameState() == MINE ? " It matches the installed game, so updates will keep your progress." : ""));
                refreshInfo();
            }
        } catch (Exception e) {
            say((req == REQ_EXPORT ? "Could not save the backup: " : "Could not restore the key: ") + e.getMessage());
        }
    }
}
