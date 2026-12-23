package startstop992;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.CRC32;
import java.util.zip.Inflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Builds a mod jar on the PCM from its own lsd.jar.
 *
 * The recipe comes from tools/build.py. For each stock class it says which
 * bytes to copy and what to insert, followed by our own classes.
 */
public final class Patcher {
    public static void main(String[] args) {
        try {
            build(args[0], args[1], args[2]);
            System.out.println("result: installed");
        } catch (Throwable t) {
            System.out.println("result: failed, " + t);
        }
    }

    static void build(String recipe, String lsdJar, String outJar) throws Exception {
        Map files = new TreeMap();
        DataInputStream in = openRecipe(recipe);
        for (int n = in.readUnsignedShort(); n > 0; n--) {
            String name = in.readUTF();
            byte[] stock = readEntry(lsdJar, name);
            if (crc(stock, stock.length) != in.readInt()) {
                throw new IOException(name + " is different on this PCM");
            }
            files.put(name, patch(in, stock));
        }
        for (int n = in.readUnsignedShort(); n > 0; n--) {
            String name = in.readUTF();
            files.put(name, readBytes(in, in.readInt()));
        }

        // the HMI only loads *.jar and *.zip, so it never sees a half written file
        File tmp = new File(outJar + ".new");
        try {
            writeJar(tmp, files);
            for (Iterator i = files.keySet().iterator(); i.hasNext();) {
                String name = (String) i.next();
                if (!Arrays.equals(readEntry(tmp.getPath(), name), (byte[]) files.get(name))) {
                    throw new IOException("could not read back " + name);
                }
            }
            File out = new File(outJar);
            if (!tmp.renameTo(out) && !(out.delete() && tmp.renameTo(out))) {
                throw new IOException("could not rename " + tmp);
            }
        } finally {
            tmp.delete();
        }
    }

    /** The last 4 bytes are a checksum of the rest. */
    private static DataInputStream openRecipe(String path) throws IOException {
        RandomAccessFile f = new RandomAccessFile(path, "r");
        try {
            byte[] b = new byte[(int) f.length()];
            f.readFully(b);
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(b));
            in.skipBytes(b.length - 4);
            if (crc(b, b.length - 4) != in.readInt()) {
                throw new IOException("the recipe is damaged");
            }
            return new DataInputStream(new ByteArrayInputStream(b));
        } finally {
            f.close();
        }
    }

    /** offset >= 0: copy from the stock class. offset -1: insert the bytes that follow. */
    private static byte[] patch(DataInputStream in, byte[] stock) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int n = in.readUnsignedShort(); n > 0; n--) {
            int offset = in.readInt();
            int length = in.readInt();
            if (offset < 0) {
                out.write(readBytes(in, length));
            } else {
                out.write(stock, offset, length);
            }
        }
        return out.toByteArray();
    }

    /** ZipFile can't be trusted with lsd.jar: it has more than 65535 entries. */
    static byte[] readEntry(String jar, String name) throws Exception {
        RandomAccessFile f = new RandomAccessFile(jar, "r");
        try {
            byte[] tail = new byte[(int) Math.min(f.length(), 65557)];
            f.seek(f.length() - tail.length);
            f.readFully(tail);
            int end = tail.length - 22;
            while (int4(tail, end) != 0x06054b50) {
                end--;
            }
            byte[] dir = new byte[int4(tail, end + 12)];
            f.seek(int4(tail, end + 16));
            f.readFully(dir);

            for (int p = 0; p < dir.length; p += 46 + int2(dir, p + 28) + int2(dir, p + 30) + int2(dir, p + 32)) {
                int length = int2(dir, p + 28);
                if (length == name.length() && new String(dir, p + 46, length, "UTF-8").equals(name)) {
                    int at = int4(dir, p + 42);
                    byte[] head = new byte[30];
                    f.seek(at);
                    f.readFully(head);
                    f.seek(at + 30 + int2(head, 26) + int2(head, 28));
                    byte[] packed = new byte[int4(dir, p + 20) + 1]; // zlib wants a spare byte
                    f.readFully(packed, 0, packed.length - 1);
                    return inflate(packed, int4(dir, p + 24));
                }
            }
            throw new IOException(name + " not found in " + jar);
        } finally {
            f.close();
        }
    }

    private static byte[] inflate(byte[] packed, int size) throws Exception {
        byte[] out = new byte[size];
        Inflater inflater = new Inflater(true);
        inflater.setInput(packed);
        for (int done = 0; done < size;) {
            int n = inflater.inflate(out, done, size - done);
            if (n <= 0) {
                throw new IOException("bad zip data");
            }
            done += n;
        }
        inflater.end();
        return out;
    }

    private static void writeJar(File file, Map files) throws IOException {
        ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file));
        try {
            for (Iterator i = files.keySet().iterator(); i.hasNext();) {
                String name = (String) i.next();
                zip.putNextEntry(new ZipEntry(name));
                zip.write((byte[]) files.get(name));
                zip.closeEntry();
            }
        } finally {
            zip.close();
        }
    }

    private static byte[] readBytes(DataInputStream in, int length) throws IOException {
        byte[] b = new byte[length];
        in.readFully(b);
        return b;
    }

    private static int crc(byte[] b, int length) {
        CRC32 crc = new CRC32();
        crc.update(b, 0, length);
        return (int) crc.getValue();
    }

    private static int int2(byte[] b, int p) {
        return b[p] & 0xff | (b[p + 1] & 0xff) << 8;
    }

    private static int int4(byte[] b, int p) {
        return int2(b, p) | int2(b, p + 2) << 16;
    }
}
