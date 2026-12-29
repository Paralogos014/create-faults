package dev.createfaults.integration;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;

/** Small-file fast paths for the two JSON sidecars, never used for the player inventory. */
public final class PlayerJsonFiles {
    private PlayerJsonFiles() {}
    private static final int LIMIT = 65536;

    /** A single modded advancement can have thousands of criteria. Never duplicate an unbounded JSON tree. */
    public static final class Preview extends java.io.StringWriter {
        public Preview() { super(1536); }

        private void reserve(int chars) {
            if (chars > LIMIT - getBuffer().length()) throw new TooLarge();
        }

        @Override public void write(int c) { reserve(1); super.write(c); }
        @Override public void write(char[] chars, int start, int length) {
            reserve(length);
            super.write(chars, start, length);
        }
        @Override public void write(String s) { reserve(s.length()); super.write(s); }
        @Override public void write(String s, int start, int length) {
            reserve(length);
            super.write(s, start, length);
        }
        public byte[] utf8() {
            byte[] result = toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            if (result.length > LIMIT) throw new TooLarge();
            return result;
        }
    }

    public static final class TooLarge extends RuntimeException {
        private TooLarge() { super(null, null, false, false); }
    }

    public static boolean local(Path target) {
        return target.getFileSystem() == FileSystems.getDefault() && target.getParent() != null;
    }

    // Do not use the network dirty set, last save stamp, or file size to infer equality.
    // Corruption, manual edits and deletions must be repaired by the next regular save.
    public static boolean unchanged(Path target, byte[] wanted) {
        if (wanted.length > LIMIT) return false;
        try (var file = FileChannel.open(target, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            if (file.size() != wanted.length) return false;
            var bytes = ByteBuffer.allocate(wanted.length);
            while (bytes.hasRemaining()) if (file.read(bytes) <= 0) return false;
            return file.size() == wanted.length && java.util.Arrays.equals(wanted, bytes.array());
        } catch (IOException ignored) {
            return false;
        }
    }
}
