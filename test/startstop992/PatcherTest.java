package startstop992;

import java.io.File;
import java.io.RandomAccessFile;

/** PatcherTest <lsd.jar> <recipe.bin> <out.jar>. Leaves a good out.jar behind. */
public final class PatcherTest {
    public static void main(String[] args) throws Exception {
        String lsd = args[0];
        String recipe = args[1];
        File out = new File(args[2]);
        File bad = new File(args[2] + ".bad");

        out.delete();
        byte[] good = read(recipe);
        for (int i = 0; i < good.length; i += 1 + good.length / 200) {
            byte[] b = (byte[]) good.clone();
            b[i] ^= 0x20;
            write(bad, b);
            mustFail(bad.getPath(), lsd, out);
        }
        byte[] half = new byte[good.length / 2];
        System.arraycopy(good, 0, half, 0, half.length);
        write(bad, half);
        mustFail(bad.getPath(), lsd, out);
        bad.delete();

        mustFail(recipe, args[2] + ".missing", out);
        mustFail(recipe, recipe, out); // not a zip
        Patcher.build(recipe, lsd, out.getPath());
        File other = new File(args[2] + ".other");
        mustFail(recipe, out.getPath(), other); // already patched, so not the stock classes

        write(out, new byte[] {1, 2, 3});
        Patcher.build(recipe, lsd, out.getPath()); // replaces an old jar
        if (out.length() < 1000) {
            throw new AssertionError("old jar not replaced");
        }
        System.out.println("passed");
    }

    private static void mustFail(String recipe, String lsd, File out) {
        try {
            Patcher.build(recipe, lsd, out.getPath());
        } catch (Exception e) {
            if (out.exists() || new File(out.getPath() + ".new").exists()) {
                throw new AssertionError("left a file behind");
            }
            return;
        }
        throw new AssertionError("should have failed");
    }

    private static byte[] read(String path) throws Exception {
        RandomAccessFile f = new RandomAccessFile(path, "r");
        byte[] b = new byte[(int) f.length()];
        f.readFully(b);
        f.close();
        return b;
    }

    private static void write(File file, byte[] b) throws Exception {
        file.delete();
        RandomAccessFile f = new RandomAccessFile(file, "rw");
        f.write(b);
        f.close();
    }
}
