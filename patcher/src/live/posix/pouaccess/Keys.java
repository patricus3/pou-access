package live.posix.pouaccess;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.util.Base64;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * This phone's own signing key. Every patched game is signed with it, and Android only lets an update
 * install over the game (keeping progress) when it is signed with the same key. So it is kept in the
 * app's private files (included in Android's backup) and can be exported to a file.
 */
public final class Keys {
    static final String ALIAS = "poua";
    static final String BACKUP_HEADER = "POU-ACCESS-KEY-1";
    public final PrivateKey key;
    public final X509Certificate cert;

    private Keys(PrivateKey key, X509Certificate cert) { this.key = key; this.cert = cert; }

    static File p12(File dir) { return new File(dir, "poua-signing.p12"); }
    static File pwFile(File dir) { return new File(dir, "poua-signing.pw"); }

    public static boolean exists(File dir) { return p12(dir).isFile() && pwFile(dir).isFile(); }

    public static synchronized Keys loadOrCreate(File dir) throws Exception {
        if (exists(dir)) {
            char[] pw = new String(read(pwFile(dir)), StandardCharsets.UTF_8).trim().toCharArray();
            return load(read(p12(dir)), pw);
        }
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair kp = g.generateKeyPair();
        X509Certificate cert = selfSigned(kp, "Pou Accessibility (personal)");
        byte[] rnd = new byte[18];
        new SecureRandom().nextBytes(rnd);
        String pw = Base64.getUrlEncoder().withoutPadding().encodeToString(rnd);
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(null, null);
        ks.setKeyEntry(ALIAS, kp.getPrivate(), pw.toCharArray(), new Certificate[]{cert});
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        ks.store(b, pw.toCharArray());
        write(p12(dir), b.toByteArray());
        write(pwFile(dir), pw.getBytes(StandardCharsets.UTF_8));
        return new Keys(kp.getPrivate(), cert);
    }

    static Keys load(byte[] p12, char[] pw) throws Exception {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(new ByteArrayInputStream(p12), pw);
        return new Keys((PrivateKey) ks.getKey(ALIAS, pw), (X509Certificate) ks.getCertificate(ALIAS));
    }

    public String fingerprint() {
        try { return Patcher.sha256(cert.getEncoded()); } catch (Exception e) { return ""; }
    }

    /** One text file holding the key and its password. */
    public static byte[] exportBackup(File dir) throws IOException {
        String text = BACKUP_HEADER + "\n" + new String(read(pwFile(dir)), StandardCharsets.UTF_8).trim() + "\n"
                + Base64.getEncoder().encodeToString(read(p12(dir))) + "\n";
        return text.getBytes(StandardCharsets.UTF_8);
    }

    public static Keys importBackup(File dir, byte[] data) throws Exception {
        String[] lines = new String(data, StandardCharsets.UTF_8).trim().split("\\s*\\n\\s*");
        if (lines.length < 3 || !lines[0].trim().equals(BACKUP_HEADER))
            throw new IOException("This is not a Pou Access key backup.");
        byte[] p12 = Base64.getDecoder().decode(lines[2].trim());
        Keys k = load(p12, lines[1].trim().toCharArray()); // check it works before replacing anything
        write(p12(dir), p12);
        write(pwFile(dir), lines[1].trim().getBytes(StandardCharsets.UTF_8));
        return k;
    }

    // ---------------------------------------------------------------------------------------------
    // A minimal self-signed X.509 certificate (Android has no public API to make one).
    // ---------------------------------------------------------------------------------------------
    static X509Certificate selfSigned(KeyPair kp, String commonName) throws Exception {
        byte[] sha256WithRsa = {0x06, 0x09, 0x2A, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xF7, 0x0D, 0x01, 0x01, 0x0B};
        byte[] algId = tlv(0x30, sha256WithRsa, new byte[]{0x05, 0x00});
        byte[] cnOid = {0x06, 0x03, 0x55, 0x04, 0x03};
        byte[] name = tlv(0x30, tlv(0x31, tlv(0x30, cnOid, tlv(0x0C, commonName.getBytes(StandardCharsets.UTF_8)))));
        byte[] serial = new byte[9];
        new SecureRandom().nextBytes(serial);
        serial[0] = 0x01; // positive, no leading zero
        Calendar from = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        from.add(Calendar.DAY_OF_YEAR, -1);
        Calendar to = (Calendar) from.clone();
        to.add(Calendar.YEAR, 40);
        byte[] tbs = tlv(0x30,
                tlv(0xA0, tlv(0x02, new byte[]{0x02})),
                tlv(0x02, serial),
                algId,
                name,
                tlv(0x30, time(from.getTime()), time(to.getTime())),
                name,
                kp.getPublic().getEncoded());
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(kp.getPrivate());
        s.update(tbs);
        byte[] sig = s.sign();
        byte[] bits = new byte[sig.length + 1];
        System.arraycopy(sig, 0, bits, 1, sig.length);
        byte[] der = tlv(0x30, tbs, algId, tlv(0x03, bits));
        return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(der));
    }

    private static byte[] time(Date d) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        c.setTime(d);
        boolean utc = c.get(Calendar.YEAR) < 2050;
        SimpleDateFormat f = new SimpleDateFormat(utc ? "yyMMddHHmmss'Z'" : "yyyyMMddHHmmss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return tlv(utc ? 0x17 : 0x18, f.format(d).getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] tlv(int tag, byte[]... parts) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (byte[] p : parts) body.write(p, 0, p.length);
        int n = body.size();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        if (n < 128) {
            out.write(n);
        } else {
            int bytes = n > 0xFFFFFF ? 4 : n > 0xFFFF ? 3 : n > 0xFF ? 2 : 1;
            out.write(0x80 | bytes);
            for (int i = bytes - 1; i >= 0; i--) out.write((n >> (8 * i)) & 0xFF);
        }
        byte[] b = body.toByteArray();
        out.write(b, 0, b.length);
        return out.toByteArray();
    }

    static byte[] read(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) { return Patcher.readAll(in); }
    }

    static void write(File f, byte[] data) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        try (OutputStream o = new FileOutputStream(tmp)) { o.write(data); }
        if (!tmp.renameTo(f)) {
            f.delete();
            if (!tmp.renameTo(f)) throw new IOException("Could not save " + f.getName());
        }
    }
}
