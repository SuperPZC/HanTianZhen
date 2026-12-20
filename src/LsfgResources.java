package cn.filmflow.lab;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/**
 * Reads the LSFG 3.1 or 4.0 shaders as data. No PE loader, native calls,
 * or shader cache. All resource offsets are relative to the PE resource root.
 */
public final class LsfgResources {
    public static final int MAX_BYTES = 32 * 1024 * 1024;
    private static final int FIRST = 255, RT_RCDATA = 10;
    private static final long DIRECTORY = 0x80000000L;
    // Lossless Scaling 3.3, standard model only. Bind every ID to a known
    // payload, rather than accepting arbitrary DXBC with plausible metadata.
    private static final String[] SHA256 = {
        "17d069a52fb2b438ceddaa0c118edd78cccb6925215fc12e23e787f3ae78169c", // 255
        "3af0031e97f43a9372c23749ebbbe91506119268d84e869ba715ffe71bb9d45a", // 256
        "24eb1c9f7bcedce5b16596682385e23ba5721d1ff5cef8b369ab025a01241132", // 257
        "aed7dae0845755397e6c9185a1a0488efe7daadfd4bbff088b1e6190e3ca51c3", // 258
        "36cd82fc333f5dd8ee539042dae1a7e63e38638d031229a45dd2f98949374648", // 259
        "1489b26821aede2c06b844fd14f255cfe6c421da1b873a0e548d7c9920adbb48", // 260
        "8b39d49886f16274eb145feee6e55556c2ee4ec117252dd00603263a1ea960ca", // 261
        "2617086cc03e57cc9149a2bcc36450675e2c69d792b21ab631a7f39cf2d0f989", // 262
        "619fb0bfa8993bc9726448c8a42d5c6cc961e09ad3eecefd6e33c7024561e736", // 263
        "0a0b283e7fd68f1622728d5cbe811124bc9ca663c7af7ec3b82b2d33b7426c00", // 264
        "19ba9ad9f02d143158a6fda1aed6f609efc842df7619e195a6eb37c3971979f1", // 265
        "089c3593b27412bdfb1752f59d3bc4d1f11cbf996c1fe209309ba3e1ed6e4e61", // 266
        "106cb82e5a5cc9343b7acf20a27d3e507c3d849169bb433056dd0af8cb6c61ed", // 267
        "9321575b723959b5c7ff09ee0bcf212f2bd3b9cbc90b43df69401c69c7896689", // 268
        "ea6082740f5c810fa1e9e848b3de32281da163dab654d8828a65db2d170ec5da", // 269
        "9f4ce6b066fdecaef61dbfd564641aaf6679fb9d3f8cdb3a70ae3b3c9990f7cb", // 270
        "2665a85a95a532d57cb4d6b35afeb161491a4d12ca527ec2afc4595e8d840d2f", // 271
        "6649745add98e939dce7bf88939be7376d977a1e85763c18a9588f3e7a3ff597", // 272
        "8bf9de1d607f19a1944e601b1a659d49e3b87305135cbba099390018bc038393", // 273
        "34ba265e1e3689878fc04c64df2ecc0edf6deeee5db865849bfbdc45d25ec7b9", // 274
        "0570693ada6c8db8fb14ce0f8f96ee429e27954c085ae2c98c4a0490efdc19b6", // 275
        "7440a7b57fd0ff71cf790a6a73d9a279369b87c23f3207f2754af63df4cf6062", // 276
        "25930474e1ad0d0c5a7ec988e15b71e5b7ed8437562962539da30639ef50184d", // 277
        "64c0fffaef849c96c94d1463965496f788edb3d72ea67542c3fdec26ac78e6a5", // 278
        "aee86e86c2e1af6f94e64a62a1f787b109711a4865412f104eabf9c55178200a", // 279
    };

    private final ByteBuffer data;
    private int root, size;
    private long rva;

    private LsfgResources(byte[] image) {
        data = ByteBuffer.wrap(image).order(ByteOrder.LITTLE_ENDIAN);
    }

    public static byte[][] read(File file) throws IOException { return read(file, false); }

    static byte[][] read(File file, boolean four) throws IOException {
        byte[] image;
        try {
            if (file == null || !file.isFile()) throw new IOException("未找到 Lossless.dll");
            try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
                long length = input.length();
                checkLength(length);
                image = new byte[(int) length];
                input.readFully(image);
                if (input.length() != length) throw new IOException("文件在读取时已改变");
            }
        } catch (SecurityException | IOException ex) {
            throw new IOException("无法读取 Lossless.dll，请选择完整的正版文件（最大 32 MiB）", ex);
        }
        return parse(image, four);
    }

    private static void checkLength(long n) throws IOException {
        if (n < 64 || n > MAX_BYTES) throw new IOException("Lossless.dll 文件大小无效，最大 32 MiB");
    }

    static byte[][] parse(byte[] image) throws IOException { return parse(image, false); }

    static byte[][] parse(byte[] image, boolean four) throws IOException {
        checkLength(image == null ? 0 : image.length);
        LsfgResources pe = new LsfgResources(image);
        pe.locateRoot();
        return pe.shaders(four);
    }

    private static void check(boolean valid) throws IOException {
        if (!valid) throw new IOException("Lossless.dll 版本不兼容或文件损坏，请使用已验证的 3.3 版");
    }

    // Do range arithmetic with unsigned PE fields widened to long. Only cast
    // to int after verifying that the whole range fits in its enclosing block.
    private static int bounded(long pos, long length, int end) throws IOException {
        check(pos >= 0 && length >= 0 && pos <= end && length <= end - pos);
        return (int) pos;
    }

    private int u16(int pos) { return data.getShort(pos) & 0xffff; }
    private long u32(int pos) { return data.getInt(pos) & 0xffffffffL; }

    private void locateRoot() throws IOException {
        int end = data.capacity();
        check(u16(0) == 0x5a4d);
        int pe = bounded(u32(60), 24, end);
        check(pe >= 64 && u32(pe) == 0x4550 && u16(pe + 4) == 0x8664
                && (u16(pe + 22) & 0x2000) != 0);
        int n = u16(pe + 6), optional = pe + 24, length = u16(pe + 20);
        check(n > 0 && n <= 96 && length >= 136);
        bounded(optional, length, end);
        check(u16(optional) == 0x20b && u32(optional + 108) >= 3);
        rva = u32(optional + 128);
        long span = u32(optional + 132);
        check(rva != 0 && span >= 16 && span <= end && rva + span <= 0x100000000L);
        int sections = bounded(optional + length, n * 40L, end);
        for (int i = 0; i < n; i++) {
            int s = sections + i * 40;
            long base = u32(s + 12), raw = u32(s + 20), bytes = u32(s + 16);
            long virtual = u32(s + 8);
            if (bytes == 0) continue;
            bounded(raw, bytes, end);
            long delta = rva - base;
            if (delta < 0 || delta >= bytes) continue;
            check(root == 0 && raw >= sections + n * 40L && delta + span <= bytes
                    && (virtual == 0 || delta + span <= virtual));
            root = bounded(raw + delta, span, end);
            size = (int) span;
        }
        check(root != 0);
    }

    private int resource(long relative, long length) throws IOException {
        return root + bounded(relative, length, size);
    }

    // Return a child directory by numeric ID, or the sole language's data
    // entry when id == -1. Never follow unrelated names, offsets or links.
    private int child(int parent, int id) throws IOException {
        int named = u16(parent + 12), count = u16(parent + 14);
        check(named + count <= 4096);
        int first = resource(parent - root + 16, (named + count) * 8L) + named * 8;
        if (id == -1) check(named == 0 && count == 1);
        int found = -1;
        for (int i = 0; i < count; i++) {
            int pos = first + 8 * i;
            long key = u32(pos);
            check(key <= 0xffff);
            if (id != -1 && key != id) continue;
            long ref = u32(pos + 4);
            check(found == -1 && ((ref & DIRECTORY) != 0) == (id != -1));
            found = resource(ref & 0x7fffffffL, 16);
        }
        if (found < 0) throw new IOException("版本不兼容，缺少 LSFG 资源编号 " + id);
        return found;
    }

    private byte[][] shaders(boolean four) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IOException("设备不支持 SHA-256 资源校验", ex);
        }
        int rc = child(root, RT_RCDATA);
        String[] hashes = four ? Lsfg4Hashes.SHA256 : SHA256;
        byte[][] result = new byte[hashes.length][];
        for (int index = 0; index < hashes.length; index++) {
            int id = (four ? 401 : FIRST) + index;
            int entry = child(child(rc, id), -1);
            long length = u32(entry + 4);
            check(length >= 32 && length <= 1024 * 1024);
            int start = resource(u32(entry) - rva, length);
            check(u32(start) == 0x43425844L && u32(start + 24) == length);
            byte[] dxbc = Arrays.copyOfRange(data.array(), start, start + (int) length);
            byte[] actual = digest.digest(dxbc);
            String expected = hashes[index];
            for (int i = 0; i < actual.length; i++) {
                if ((actual[i] & 255) != Integer.parseInt(expected.substring(2*i, 2*i+2), 16))
                    throw new IOException("LSFG 着色器 " + id + " 校验失败，版本不兼容或文件已修改");
            }
            result[index] = dxbc;
        }
        return result;
    }
}
