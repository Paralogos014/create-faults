package dev.createfaults.integration;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.LinkOption;
import java.nio.file.Files;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Only the server thread inside the periodic, synchronous player save. */
public final class PlayerSaveBuffer {
    private static final ThreadLocal<Boolean> AUTOMATIC = new ThreadLocal<>();

    private PlayerSaveBuffer() {}

    public static boolean active() {
        return Boolean.TRUE.equals(AUTOMATIC.get());
    }

    public static boolean preparationsEnabled() {
        return !Boolean.getBoolean("create_faults.vanillaPlayerSaves")
            && !Boolean.getBoolean("create_faults.legacyPlayerBuffer")
            && !Boolean.getBoolean("create_faults.serialPlayerSaves");
    }

    /** The serial 0.15.0 writer remains available for same-load comparisons. */
    public static boolean coalesced() {
        return active() && !Boolean.getBoolean("create_faults.legacyPlayerBuffer");
    }

    public static <T> T duringAutosave(java.util.function.Supplier<T> save) {
        if (active()) return save.get();
        AUTOMATIC.set(true);
        try {
            return save.get();
        } finally {
            AUTOMATIC.remove();
        }
    }

    @FunctionalInterface
    public interface Encoder {
        void encode(OutputStream out) throws IOException;
    }

    /** PlayerDataStorage has already created this temporary file. Never open the live .dat here. */
    public static void writeTemporary(Path path, Encoder encoder) throws IOException {
        write(path, encoder, false);
    }

    /** A single exclusive create + sync write. No truncation, fall-through or path reuse on error. */
    public static void writeNewTemporary(Path path, Encoder encoder) throws IOException {
        write(path, encoder, true);
    }

    /** No primary to rotate. Even on repeated failure a lone .dat_old must remain in place. */
    public static void publishFirst(Path temporary, Path current) throws IOException {
        if (!current.resolveSibling(temporary.getFileName()).equals(temporary) || temporary.equals(current))
            throw new IOException("Expected distinct files in the player directory");
        for (int attempt = 1; ; attempt++) {
            try {
                Files.move(temporary, current);
                break;
            } catch (FileAlreadyExistsException collision) {
                throw collision;
            } catch (IOException failure) {
                if (attempt >= 10 || !Files.isRegularFile(temporary, LinkOption.NOFOLLOW_LINKS)
                    || !Files.notExists(current, LinkOption.NOFOLLOW_LINKS)) throw failure;
            }
        }
        if (!Files.isRegularFile(current, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("New player file not found after publication");
    }

    private static void write(Path path, Encoder encoder, boolean create) throws IOException {
        try (FileChannel file = create
                ? createPrivate(path)
                : FileChannel.open(path, StandardOpenOption.WRITE, StandardOpenOption.SYNC, LinkOption.NOFOLLOW_LINKS)) {
            if (!create && file.size() != 0) throw new IOException("Expected an empty player save temporary file");
            encode(Channels.newOutputStream(file), encoder);
        }
    }

    private static FileChannel createPrivate(Path path) throws IOException {
        var options = java.util.Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
            StandardOpenOption.SYNC, LinkOption.NOFOLLOW_LINKS);
        if (path.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            var permissions = java.nio.file.attribute.PosixFilePermissions.fromString("rw-------");
            return FileChannel.open(path, options, java.nio.file.attribute.PosixFilePermissions.asFileAttribute(permissions));
        }
        return FileChannel.open(path, options);
    }

    static void encode(OutputStream sync, Encoder encoder) throws IOException {
        try (var buffer = new BufferedOutputStream(sync, 8192)) {
            // NbtIo closes an inner stream which first flushes a partial gzip header.
            // Only the owner of buffer may flush/close it. Large files still stream in bounded blocks.
            encoder.encode(new OutputStream() {
                @Override public void write(int b) throws IOException { buffer.write(b); }
                @Override public void write(byte[] bytes, int offset, int length) throws IOException {
                    buffer.write(bytes, offset, length);
                }
            });
        }
        // Any write, flush or close failure propagates to the vanilla catch before safeReplaceFile.
    }
}
