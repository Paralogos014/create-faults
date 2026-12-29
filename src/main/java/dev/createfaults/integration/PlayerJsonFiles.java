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
        private final int limit;
        public Preview() { this(LIMIT); }
        Preview(int limit) { super(1536); this.limit = limit; }

        private void reserve(int chars) {
            if (chars > limit - getBuffer().length()) throw new TooLarge();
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
            if (result.length > limit) throw new TooLarge();
            return result;
        }
    }

    public static final class TooLarge extends RuntimeException {
        private TooLarge() { super(null, null, false, false); }
    }

    public static boolean local(Path target) {
        return target.getFileSystem() == FileSystems.getDefault() && target.getParent() != null;
    }

    /** Open once even on the first save. Unchanged files retain their original modification time. */
    public static boolean update(Path target, byte[] wanted) throws IOException {
        if (!local(target) || wanted.length == 0 || wanted.length > LIMIT)
            throw new IOException("Unsupported progress file");
        try (var file = FileChannel.open(target, StandardOpenOption.CREATE, StandardOpenOption.READ,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            if (matches(file, wanted)) return false;
            file.position(0);
            var bytes = ByteBuffer.wrap(wanted);
            while (bytes.hasRemaining()) {
                if (file.write(bytes) <= 0) throw new IOException("Short progress file write");
            }
            if (file.size() > wanted.length) file.truncate(wanted.length);
            return true;
        }
    }

    private static boolean matches(FileChannel file, byte[] wanted) throws IOException {
        if (file.size() != wanted.length) return false;
        var bytes = ByteBuffer.allocate(wanted.length);
        while (bytes.hasRemaining()) if (file.read(bytes) <= 0) return false;
        return file.size() == wanted.length && java.util.Arrays.equals(wanted, bytes.array());
    }

    // Do not use the network dirty set, last save stamp, or file size to infer equality.
    // Corruption, manual edits and deletions must be repaired by the next regular save.
    public static boolean unchanged(Path target, byte[] wanted) {
        if (wanted.length > LIMIT) return false;
        try (var file = FileChannel.open(target, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            return matches(file, wanted);
        } catch (IOException ignored) {
            return false;
        }
    }
}
