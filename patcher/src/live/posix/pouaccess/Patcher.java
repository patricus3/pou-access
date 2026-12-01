package live.posix.pouaccess;

import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;
import com.reandroid.arsc.chunk.PackageBlock;
import com.reandroid.arsc.chunk.TableBlock;
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock;
import com.reandroid.arsc.chunk.xml.ResXmlElement;
import com.reandroid.arsc.value.Entry;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Everything that doesn't need Android: finding and downloading the official Pou, checking that it
 * really is the developer's, adding the accessibility layer and re-signing. Plain Java, so the same
 * code also runs on a PC (see PcPatch).
 *
 * The game's own code is not changed. The patch adds:
 *  - classesN.dex with the accessibility layer (package pouaccess),
 *  - a provider in the manifest that starts it, and BackTalk's direct-touch capability flag,
 *  - the id resource "dev_nvgt_direct_touch_region" that BackTalk looks for.
 */
public final class Patcher {
    public static final String GAME = "me.pou.app";
    /** SHA-256 of the developer's (Paul Salameh, "CN=Paul") signing certificate, from the Google Play APK. */
    public static final String OFFICIAL_CERT = "184058684847b151d09a3e08449a23b48c67f1614ef95cab211fc080dd26e248";
    public static final String APKPURE = "https://d.apkpure.com/b/XAPK/" + GAME + "?version=latest";
    /** The game version the accessibility layer was written for; other versions may lose some labels. */
    public static final String TESTED_GAME_VERSION = "1.4.141";
    static final String PROVIDER = "pouaccess.Init";
    static final String AUTHORITY = GAME + ".pouaccess";
    static final String DIRECT_TOUCH_REGIONS = "dev.nvgt.capability.DIRECT_TOUCH_REGIONS";
    static final String REGION_ID = "dev_nvgt_direct_touch_region";
    static final int ATTR_NAME = 0x01010003, ATTR_EXPORTED = 0x01010010, ATTR_AUTHORITIES = 0x01010018, ATTR_VALUE = 0x01010024,
            ATTR_GRANT_URI = 0x0101001b;
    static final Pattern SIG = Pattern.compile("^META-INF/([^/]+\\.(SF|RSA|DSA|EC)|MANIFEST\\.MF)$", Pattern.CASE_INSENSITIVE);
    static final Pattern DEX = Pattern.compile("^classes(\\d*)\\.dex$");

    public interface Progress { void update(String message); }

    private Patcher() {}

    static String userAgent() { return "pou-access/" + BuildInfo.VERSION; }

    // ---------------------------------------------------------------------------------------------
    // Network
    // ---------------------------------------------------------------------------------------------
    public static final class Latest {
        public String version, url;
    }

    /** Newest game version on APKPure without downloading it: the download link redirects to a file
     *  named like "Pou_1.4.141_APKPure.xapk". */
    public static Latest apkpureLatest() throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(APKPURE).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("User-Agent", userAgent());
        c.setConnectTimeout(20000);
        c.setReadTimeout(20000);
        int code = c.getResponseCode();
        String loc = c.getHeaderField("Location");
        c.disconnect();
        if (code / 100 != 3 || loc == null) throw new IOException("APKPure answered " + code);
        Latest l = new Latest();
        l.url = loc;
        String query = new URL(loc).getQuery();
        if (query != null) {
            for (String part : query.split("&")) {
                if (part.startsWith("filename=")) {
                    String name = URLDecoder.decode(part.substring(9), "UTF-8");
                    Matcher m = Pattern.compile("_(\\d+(?:\\.\\d+)+)_").matcher(name);
                    if (m.find()) l.version = m.group(1);
                }
            }
        }
        return l;
    }

    public static void download(String url, File dest, String what, Progress p) throws IOException {
        HttpURLConnection c = open(url);
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(dest)) {
            long total = c.getContentLengthLong(), got = 0;
            int shown = -1;
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                got += n;
                if (total > 0 && (int) (got * 10 / total) != shown) {
                    shown = (int) (got * 10 / total);
                    p.update("Downloading " + what + ": " + (shown * 10) + " percent");
                }
            }
            if (total > 0 && got != total) throw new IOException("Download was cut off. Try again.");
        } finally {
            c.disconnect();
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", userAgent());
        c.setRequestProperty("Cache-Control", "no-cache");
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        int code = c.getResponseCode();
        if (code != 200) {
            c.disconnect();
            throw new IOException(url.replaceAll("\\?.*", "") + " answered " + code);
        }
        return c;
    }

    // ---------------------------------------------------------------------------------------------
    // Game files
    // ---------------------------------------------------------------------------------------------
    /** The processor type a split like "config.armeabi_v7a.apk" is for, or null if it isn't one. */
    static String splitAbi(String fileName) {
        Matcher m = Pattern.compile("(?:^|[._])config\\.(arm64_v8a|armeabi_v7a|armeabi|x86_64|x86)\\.apk$").matcher(fileName);
        return m.find() ? m.group(1).replace('_', '-').replace("x86-64", "x86_64") : null;
    }

    /**
     * The game's APKs from a download: a plain .apk is used as it is; from an .xapk/.apks bundle the
     * .apk files are extracted, leaving out processor-specific parts this phone can't run.
     */
    public static List<File> extractApks(File download, File dir, String[] supportedAbis) throws IOException {
        List<File> out = new ArrayList<>();
        List<String> abis = supportedAbis == null ? null : java.util.Arrays.asList(supportedAbis);
        boolean plain;
        try (ZipFile z = new ZipFile(download)) { plain = z.getEntry("AndroidManifest.xml") != null; }
        if (plain) {
            File f = new File(dir, "base.apk");
            if (!download.renameTo(f)) throw new IOException("Could not move the download.");
            out.add(f);
            return out;
        }
        try (ZipFile z = new ZipFile(download)) {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String name = e.getName();
                if (name.equals("manifest.json")) {
                    String json;
                    try (InputStream in = z.getInputStream(e)) { json = new String(readAll(in), StandardCharsets.UTF_8); }
                    Matcher m = Pattern.compile("\"package_name\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
                    if (m.find() && !GAME.equals(m.group(1)))
                        throw new IOException("The download is not Pou but " + m.group(1));
                    continue;
                }
                if (!name.toLowerCase().endsWith(".apk")) continue;
                String abi = splitAbi(new File(name).getName());
                if (abi != null && abis != null && !abis.contains(abi)) continue;
                File f = new File(dir, new File(name).getName());
                try (InputStream in = z.getInputStream(e); OutputStream o = new FileOutputStream(f)) { copy(in, o); }
                out.add(f);
            }
        }
        if (out.isEmpty()) throw new IOException("No game files found in the download.");
        return out;
    }

    /** Refuses anything not signed by the game's developer, so a tampered mirror file is never used. */
    public static void verifyOfficial(File apk) throws Exception {
        ApkVerifier.Result r = new ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(28).build().verify();
        List<X509Certificate> certs = r.getSignerCertificates();
        if (!r.isVerified() || certs.size() != 1 || !OFFICIAL_CERT.equals(sha256(certs.get(0).getEncoded())))
            throw new SecurityException(apk.getName() + " is not signed by the developer of Pou. Not using it.");
    }

    public static boolean isBase(File apk) throws IOException {
        try (ZipFile z = new ZipFile(apk)) { return z.getEntry("classes.dex") != null; }
    }

    /** The game's version name from its manifest. */
    public static String versionOf(File apk) {
        try (ZipFile z = new ZipFile(apk); InputStream in = z.getInputStream(z.getEntry("AndroidManifest.xml"))) {
            return AndroidManifestBlock.load(in).getVersionName();
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Patching
    // ---------------------------------------------------------------------------------------------
    /** Adds the provider that starts the accessibility layer and BackTalk's direct touch flag. */
    static byte[] patchManifest(byte[] in) throws IOException {
        AndroidManifestBlock m = AndroidManifestBlock.load(new ByteArrayInputStream(in));
        if (!GAME.equals(m.getPackageName())) throw new IOException("This is not Pou but " + m.getPackageName());
        ResXmlElement app = m.getApplicationElement();
        if (app == null) throw new IOException("The game's manifest has no application.");
        boolean hasProvider = false, hasMeta = false;
        Iterator<ResXmlElement> it = app.recursiveElements();
        while (it.hasNext()) {
            ResXmlElement e = it.next();
            String n = AndroidManifestBlock.getAndroidNameValue(e);
            if (PROVIDER.equals(n)) hasProvider = true;
            if (DIRECT_TOUCH_REGIONS.equals(n)) hasMeta = true;
        }
        if (!hasMeta) {
            ResXmlElement meta = app.createChildElement("meta-data");
            meta.getOrCreateAndroidAttribute("name", ATTR_NAME).setValueAsString(DIRECT_TOUCH_REGIONS);
            meta.getOrCreateAndroidAttribute("value", ATTR_VALUE).setValueAsBoolean(true);
        }
        if (!hasProvider) {
            ResXmlElement p = app.createChildElement("provider");
            p.getOrCreateAndroidAttribute("name", ATTR_NAME).setValueAsString(PROVIDER);
            p.getOrCreateAndroidAttribute("authorities", ATTR_AUTHORITIES).setValueAsString(AUTHORITY);
            p.getOrCreateAndroidAttribute("exported", ATTR_EXPORTED).setValueAsBoolean(false);
            // lets the player share the CAPTCHA picture with an app that reads it to them
            p.getOrCreateAndroidAttribute("grantUriPermissions", ATTR_GRANT_URI).setValueAsBoolean(true);
        }
        m.refreshFull();
        return m.getBytes();
    }

    /** Adds the id resource BackTalk finds the direct touch area by. Existing ids keep their numbers. */
    static byte[] patchResources(byte[] in) throws IOException {
        TableBlock t = TableBlock.load(new ByteArrayInputStream(in));
        PackageBlock pkg = null;
        for (Iterator<PackageBlock> it = t.getPackages(); it.hasNext(); ) {
            PackageBlock p = it.next();
            if (GAME.equals(p.getName())) pkg = p;
        }
        if (pkg == null) pkg = t.pickOne();
        if (pkg.getIdResource(REGION_ID) == null) {
            Entry e = pkg.getOrCreate("", "id", REGION_ID);
            e.setValueAsBoolean(false);
        }
        t.refreshFull();
        return t.getBytes();
    }

    /** The file path inside the APK of a layout resource (release builds rename layout files). */
    static String layoutPath(byte[] arsc, String name) {
        try {
            TableBlock t = TableBlock.load(new ByteArrayInputStream(arsc));
            for (Iterator<PackageBlock> it = t.getPackages(); it.hasNext(); ) {
                PackageBlock p = it.next();
                com.reandroid.arsc.model.ResourceEntry r = p.getResource("layout", name);
                if (r != null && r.get() != null) return r.get().getResValue().getValueAsString();
            }
        } catch (Exception ignored) {}
        return null;
    }

    /** The id of a string resource (0 if missing). */
    static int stringId(byte[] arsc, String name) {
        try {
            TableBlock t = TableBlock.load(new ByteArrayInputStream(arsc));
            for (Iterator<PackageBlock> it = t.getPackages(); it.hasNext(); ) {
                com.reandroid.arsc.model.ResourceEntry r = it.next().getResource("string", name);
                if (r != null) return r.getResourceId();
            }
        } catch (Exception ignored) {}
        return 0;
    }

    /**
     * The account dialogs' text boxes have no label: gives each the game's own (translated) word
     * for what goes in it as a hint, so screen readers say "Email" or "Password".
     */
    static byte[] patchFieldHint(byte[] in, int stringRes) throws IOException {
        com.reandroid.arsc.chunk.xml.ResXmlDocument doc = new com.reandroid.arsc.chunk.xml.ResXmlDocument();
        doc.readBytes(new ByteArrayInputStream(in));
        for (Iterator<ResXmlElement> it = doc.recursiveElements(); it.hasNext(); ) {
            ResXmlElement e = it.next();
            if (!"EditText".equals(e.getName())) continue;
            com.reandroid.arsc.chunk.xml.ResXmlAttribute a = e.getOrCreateAndroidAttribute("hint", 0x01010150);
            a.setValueType(com.reandroid.arsc.value.ValueType.REFERENCE);
            a.setData(stringRes);
        }
        doc.refreshFull();
        return doc.getBytes();
    }

    /**
     * The account sign-up's letter check shows an image with no label, which screen readers skip.
     * Labels it, makes it focusable and swaps in pouaccess.CaptchaImage, which adds a button to share
     * the picture with an app or person that reads it to the player. Gives the text field a hint.
     * The image is not read or solved by the patch.
     */
    static byte[] patchCaptchaLayout(byte[] in) throws IOException {
        com.reandroid.arsc.chunk.xml.ResXmlDocument doc = new com.reandroid.arsc.chunk.xml.ResXmlDocument();
        doc.readBytes(new ByteArrayInputStream(in));
        for (Iterator<ResXmlElement> it = doc.recursiveElements(); it.hasNext(); ) {
            ResXmlElement e = it.next();
            String tag = e.getName();
            if ("ImageView".equals(tag)) {
                e.setName("pouaccess.CaptchaImage"); // adds a button to share the picture with an app that reads it
                e.getOrCreateAndroidAttribute("contentDescription", 0x01010273).setValueAsString("CAPTCHA picture of letters");
                e.getOrCreateAndroidAttribute("focusable", 0x010100da).setValueAsBoolean(true);
            } else if ("EditText".equals(tag)) {
                e.getOrCreateAndroidAttribute("hint", 0x01010150).setValueAsString("Letters from the CAPTCHA image");
            }
        }
        doc.refreshFull();
        return doc.getBytes();
    }

    /**
     * Copies the APK without its old signature. For the base APK, also patches the manifest and
     * resources and adds the accessibility dex.
     */
    public static void rewrite(File src, File dst, boolean base, byte[] accessDex) throws IOException {
        try (ZipFile zin = new ZipFile(src);
             ZipOutputStream zout = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(dst), 1 << 16))) {
            zout.setLevel(6);
            int maxDex = 1;
            String captcha = null;
            java.util.Map<String, Integer> hints = new java.util.HashMap<>(); // layout file -> hint string id
            if (base) {
                ZipEntry arsc = zin.getEntry("resources.arsc");
                if (arsc != null) try (InputStream in = zin.getInputStream(arsc)) {
                    byte[] table = readAll(in);
                    captcha = layoutPath(table, "dialog_captcha");
                    String[][] fields = {{"dialog_email", "email"}, {"dialog_password", "password"}, {"dialog_password_new", "password"}};
                    for (String[] f : fields) {
                        String path = layoutPath(table, f[0]);
                        int id = stringId(table, f[1]);
                        if (path != null && id != 0) hints.put(path, id);
                    }
                }
            }
            Enumeration<? extends ZipEntry> en = zin.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String n = e.getName();
                if (SIG.matcher(n).matches()) continue;
                if (base && n.startsWith("classes") && isOurDex(zin, e)) continue; // re-patching: replace it
                Matcher dm = DEX.matcher(n);
                if (dm.matches()) maxDex = Math.max(maxDex, dm.group(1).isEmpty() ? 1 : Integer.parseInt(dm.group(1)));
                if (base && n.equals("AndroidManifest.xml")) {
                    byte[] b;
                    try (InputStream in = zin.getInputStream(e)) { b = readAll(in); }
                    put(zout, n, patchManifest(b), e.getTime(), false);
                    continue;
                }
                if (base && n.equals("resources.arsc")) {
                    byte[] b;
                    try (InputStream in = zin.getInputStream(e)) { b = readAll(in); }
                    put(zout, n, patchResources(b), e.getTime(), true); // must stay uncompressed
                    continue;
                }
                if (base && hints.containsKey(n)) {
                    byte[] b;
                    try (InputStream in = zin.getInputStream(e)) { b = readAll(in); }
                    byte[] fixed;
                    try { fixed = patchFieldHint(b, hints.get(n)); } catch (Exception ex) { fixed = b; } // optional fix
                    put(zout, n, fixed, e.getTime(), e.getMethod() == ZipEntry.STORED);
                    continue;
                }
                if (base && n.equals(captcha)) {
                    byte[] b;
                    try (InputStream in = zin.getInputStream(e)) { b = readAll(in); }
                    byte[] fixed;
                    try { fixed = patchCaptchaLayout(b); } catch (Exception ex) { fixed = b; } // optional fix
                    put(zout, n, fixed, e.getTime(), e.getMethod() == ZipEntry.STORED);
                    continue;
                }
                ZipEntry o = new ZipEntry(n);
                o.setTime(e.getTime());
                if (e.getMethod() == ZipEntry.STORED) {
                    o.setMethod(ZipEntry.STORED);
                    o.setSize(e.getSize());
                    o.setCompressedSize(e.getSize());
                    o.setCrc(e.getCrc());
                } else {
                    o.setMethod(ZipEntry.DEFLATED);
                }
                zout.putNextEntry(o);
                try (InputStream in = zin.getInputStream(e)) { copy(in, zout); }
                zout.closeEntry();
            }
            if (base) put(zout, "classes" + (maxDex + 1) + ".dex", accessDex, 1577836800000L, false);
        }
    }

    /** Whether a dex in the APK is the accessibility layer from an earlier patch. */
    private static boolean isOurDex(ZipFile z, ZipEntry e) throws IOException {
        if (!DEX.matcher(e.getName()).matches() || e.getSize() > 4_000_000) return false;
        try (InputStream in = z.getInputStream(e)) {
            byte[] b = readAll(in);
            return indexOf(b, "Lpouaccess/Access;".getBytes(StandardCharsets.US_ASCII)) >= 0;
        }
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i <= hay.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) if (hay[i + j] != needle[j]) continue outer;
            return i;
        }
        return -1;
    }

    private static void put(ZipOutputStream z, String name, byte[] data, long time, boolean stored) throws IOException {
        ZipEntry o = new ZipEntry(name);
        o.setTime(time);
        if (stored) {
            CRC32 crc = new CRC32();
            crc.update(data);
            o.setMethod(ZipEntry.STORED);
            o.setSize(data.length);
            o.setCompressedSize(data.length);
            o.setCrc(crc.getValue());
        } else {
            o.setMethod(ZipEntry.DEFLATED);
        }
        z.putNextEntry(o);
        z.write(data);
        z.closeEntry();
    }

    /** Signs (v1-v3) and zip-aligns in one go. */
    public static void sign(File in, File out, PrivateKey key, X509Certificate cert) throws Exception {
        ApkSigner.SignerConfig sc = new ApkSigner.SignerConfig.Builder("POUA", key, Collections.singletonList(cert)).build();
        new ApkSigner.Builder(Collections.singletonList(sc))
                .setInputApk(in).setOutputApk(out)
                .setMinSdkVersion(24)
                .setV1SigningEnabled(true).setV2SigningEnabled(true).setV3SigningEnabled(true)
                .setAlignmentPreserved(false)
                .setCreatedBy("Pou Access " + BuildInfo.VERSION)
                .build().sign();
    }

    // ---------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------
    public static boolean newer(String a, String b) {
        if (a == null) return false;
        if (b == null) return true;
        String[] pa = a.split("\\."), pb = b.split("\\.");
        for (int i = 0; i < Math.max(pa.length, pb.length); i++) {
            int x = i < pa.length ? num(pa[i]) : 0, y = i < pb.length ? num(pb[i]) : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    private static int num(String s) {
        try { return Integer.parseInt(s.replaceAll("\\D.*", "")); } catch (NumberFormatException e) { return 0; }
    }

    public static String sha256(byte[] data) {
        try {
            StringBuilder sb = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(data)) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        copy(in, b);
        return b.toByteArray();
    }

    public static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[1 << 16];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
    }

    public static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }
}
