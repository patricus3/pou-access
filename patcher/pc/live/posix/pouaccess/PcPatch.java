package live.posix.pouaccess;

import java.io.File;
import java.nio.file.Files;

/**
 * PC version of the phone patcher, for testing:
 *   java -cp ... live.posix.pouaccess.PcPatch game.apk pou-access.dex out-dir key-dir [--no-verify]
 * Writes the signed APK(s) to out-dir, using (or creating) the signing key in key-dir.
 */
public final class PcPatch {
    public static void main(String[] a) throws Exception {
        if (a.length < 4) {
            System.err.println("usage: PcPatch <game.apk|.xapk> <pou-access.dex> <out-dir> <key-dir> [--no-verify]");
            System.exit(2);
        }
        File in = new File(a[0]), dexFile = new File(a[1]), out = new File(a[2]), keyDir = new File(a[3]);
        boolean verify = !(a.length > 4 && a[4].equals("--no-verify"));
        out.mkdirs();
        keyDir.mkdirs();
        File work = new File(out, "tmp");
        Patcher.deleteTree(work);
        work.mkdirs();
        File copy = new File(work, "download");
        Files.copy(in.toPath(), copy.toPath());
        byte[] dex = Files.readAllBytes(dexFile.toPath());
        Keys keys = Keys.loadOrCreate(keyDir);
        for (File f : Patcher.extractApks(copy, work, null)) {
            if (verify) {
                Patcher.verifyOfficial(f);
                System.out.println("official signature OK: " + f.getName());
            }
            boolean base = Patcher.isBase(f);
            if (base) System.out.println("game version " + Patcher.versionOf(f));
            File unsigned = new File(work, "unsigned-" + f.getName());
            File signed = new File(out, f.getName());
            Patcher.rewrite(f, unsigned, base, dex);
            Patcher.sign(unsigned, signed, keys.key, keys.cert);
            System.out.println("wrote " + signed + " (" + signed.length() / 1024 + " KB)");
        }
        Patcher.deleteTree(work);
        System.out.println("key fingerprint " + keys.fingerprint());
    }
}
