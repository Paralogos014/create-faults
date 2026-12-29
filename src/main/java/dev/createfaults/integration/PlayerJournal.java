package dev.createfaults.integration;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import java.util.zip.CRC32C;
import java.util.zip.GZIPInputStream;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.*;
import static java.nio.file.StandardOpenOption.*;

/** One durable generation for an entire dedicated-server player list. No gameplay objects or open channels retained. */
public final class PlayerJournal {
    static final String PENDING = "create_faults-save.pending", COMMITTED = "create_faults-save.committed";
    static final int MAX_COUNT = 128, MAX_TOTAL = 32 << 20, MAX_PLAYER = 2 << 20;
    public static final int MAX_JSON = 2 << 20;
    private static final int MAGIC = 0x43464a01;
    private final Path directory;
    private final List<Entry> records;
    private int next;

    public record Entry(UUID id, byte[] player, byte[] stats, byte[] progress) {
        public int length() { return 28 + player.length + stats.length + progress.length; }
        public boolean supported() {
            return player.length > 0 && player.length <= MAX_PLAYER && stats.length > 0 && stats.length <= MAX_JSON
                && progress.length > 0 && progress.length <= MAX_JSON;
        }
    }

    private PlayerJournal(Path directory, List<Entry> records) {
        this.directory = directory;
        this.records = List.copyOf(records);
    }

    /** Initialize the serializer and CRC implementation before accepting connections. */
    public static void warmup(Path directory) {
        new PlayerJournal(directory, List.of(
            new Entry(new UUID(0, 0), new byte[16], new byte[2], new byte[2]))).encode();
    }

    public int remaining() { return records.size() - next; }
    public int size() { return records.size(); }
    public int bytes() { return 12 + records.stream().mapToInt(Entry::length).sum(); }

    public static PlayerJournal begin(Path directory, List<Entry> entries) throws IOException {
        var batch = new PlayerJournal(directory, entries);
        batch.validate();
        if (!Files.notExists(directory.resolve(COMMITTED), NOFOLLOW_LINKS)
            || !Files.notExists(directory.resolve(PENDING), NOFOLLOW_LINKS))
            throw new IOException("Unresolved player checkpoint in " + directory);
        commit(directory, batch.encode());
        return batch;
    }

    private void validate() throws IOException {
        if (records.isEmpty() || records.size() > MAX_COUNT || !safeFolders(directory))
            throw new IOException("Invalid player checkpoint layout");
        var uuids = new HashSet<UUID>();
        for (Entry record : records) {
            if (record.id == null || !record.supported() || !uuids.add(record.id))
                throw new IOException("Invalid or duplicate player entry");
        }
        if (bytes() > MAX_TOTAL) throw new IOException("Oversized player checkpoint");
    }

    public static boolean safeFolders(Path directory) {
        return PlayerJsonFiles.local(directory) && Files.isDirectory(directory, NOFOLLOW_LINKS)
            && Files.isDirectory(directory.resolveSibling("stats"), NOFOLLOW_LINKS)
            && Files.isDirectory(directory.resolveSibling("advancements"), NOFOLLOW_LINKS);
    }

    private ByteBuffer encode() {
        ByteBuffer data = ByteBuffer.allocate(bytes());
        data.putInt(MAGIC).putInt(records.size());
        for (var entry : records) {
            data.putLong(entry.id.getMostSignificantBits()).putLong(entry.id.getLeastSignificantBits());
            data.putInt(entry.player.length).put(entry.player);
            data.putInt(entry.stats.length).put(entry.stats);
            data.putInt(entry.progress.length).put(entry.progress);
        }
        data.putInt(checksum(data.array()));
        return data.flip();
    }

    private static int checksum(byte[] contents) {
        CRC32C crc = new CRC32C();
        crc.update(contents, 0, contents.length - 4);
        return (int)crc.getValue();
    }

    // The Windows default provider implements SYNC with write-through for both data and metadata.
    // Retain a final force on other providers, including POSIX systems with separate directory sync.
    private static final boolean WRITE_THROUGH = File.separatorChar == '\\'
        && !Boolean.getBoolean("create_faults.forcePlayerJournal");

    private static FileChannel create(Path path) throws IOException {
        Set<OpenOption> options = WRITE_THROUGH
            ? Set.of(CREATE_NEW, WRITE, SYNC, NOFOLLOW_LINKS)
            : Set.of(CREATE_NEW, WRITE, NOFOLLOW_LINKS);
        if (path.getFileSystem().supportedFileAttributeViews().contains("posix"))
            return FileChannel.open(path, options, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        return FileChannel.open(path, options);
    }

    private static void writeFully(FileChannel file, ByteBuffer data) throws IOException {
        while (data.hasRemaining()) if (file.write(data) <= 0) throw new EOFException("Incomplete checkpoint write");
    }

    private static void writePrefix(FileChannel file, ByteBuffer data) throws IOException {
        data.limit(data.capacity()/2);
        writeFully(file, data);
        data.limit(data.capacity());
    }

    private static void commit(Path dir, ByteBuffer data) throws IOException {
        Path pending = dir.resolve(PENDING);
        try (FileChannel file = create(pending)) {
            writePrefix(file, data);
            writeFully(file, data);
            if (!WRITE_THROUGH) file.force(true);
        }
        // A generation is visible only after the entire journal was flushed and closed.
        Files.move(pending, dir.resolve(COMMITTED), ATOMIC_MOVE);
        syncDirectory(dir);
    }

    private static void syncDirectory(Path dir) throws IOException {
        // The default Windows provider cannot open directory channels. All data files are still forced.
        if (dir.getFileSystem().supportedFileAttributeViews().contains("posix"))
            try (var file = FileChannel.open(dir, READ)) { file.force(true); }
    }

    private static byte[] readField(ByteBuffer data, int limit) throws IOException {
        if (data.remaining() < 4) throw new EOFException();
        int size = data.getInt();
        if (size <= 0 || size > limit || size > data.remaining()) throw new IOException("Invalid journal record size");
        byte[] field = new byte[size];
        data.get(field);
        return field;
    }

    private static PlayerJournal read(Path dir) throws IOException {
        ByteBuffer data;
        Path path = dir.resolve(COMMITTED);
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw new IOException("Invalid checkpoint file type");
        try (var file = FileChannel.open(path, READ, NOFOLLOW_LINKS)) {
            long size = file.size();
            if (size < 12 || size > MAX_TOTAL) throw new IOException("Invalid checkpoint length");
            data = ByteBuffer.allocate((int)size);
            while (data.hasRemaining()) if (file.read(data) <= 0) throw new EOFException();
            if (file.size() != size) throw new IOException("Checkpoint changed during recovery");
        }
        data.flip();
        data.limit(data.capacity()-4);
        if (data.getInt()!=MAGIC || ByteBuffer.wrap(data.array()).getInt(data.limit()) != checksum(data.array()))
            throw new IOException("Invalid player checkpoint checksum or format");
        int count = data.getInt();
        if (count < 1 || count > MAX_COUNT) throw new IOException("Invalid checkpoint count");
        var entries = new ArrayList<Entry>(count);
        for (int i = 0; i < count; i++) {
            if (data.remaining() < 16) throw new EOFException();
            entries.add(new Entry(new UUID(data.getLong(), data.getLong()), readField(data, MAX_PLAYER),
                readField(data, MAX_JSON), readField(data, MAX_JSON)));
        }
        if (data.hasRemaining()) throw new IOException("Trailing checkpoint bytes");
        var batch = new PlayerJournal(dir, entries);
        batch.validate();
        return batch;
    }

    static int recover(Path dir) throws IOException {
        return recover(dir, entry -> {});
    }

    @FunctionalInterface
    interface Validator { void check(Entry entry) throws IOException; }

    static int recover(Path dir, Validator validator) throws IOException {
        Path pending = dir.resolve(PENDING), committed = dir.resolve(COMMITTED);
        if (Files.notExists(dir, NOFOLLOW_LINKS)) return 0;
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) throw new IOException("Unsafe player directory");
        if (!Files.notExists(committed, NOFOLLOW_LINKS)) {
            if (!Files.notExists(pending, NOFOLLOW_LINKS)) throw new IOException("Ambiguous player checkpoints");
            var batch = read(dir);
            // Validate every entry before touching even the first player.
            for (var record : batch.records) validator.check(record);
            while (batch.remaining() > 0) batch.publishNext(true);
            batch.finish();
            return batch.size();
        }
        if (!Files.notExists(pending, NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(pending, NOFOLLOW_LINKS)) throw new IOException("Invalid unfinished checkpoint");
            Files.delete(pending);
        }
        return 0;
    }

    public UUID publishNext(boolean recovering) throws IOException {
        var entry = records.get(next);
        publish(directory, entry, recovering);
        next++;
        return entry.id;
    }

    public void finish() throws IOException {
        if (remaining() != 0) throw new IOException("Incomplete player publication");
        syncDirectory(directory);
        syncDirectory(directory.resolveSibling("stats"));
        syncDirectory(directory.resolveSibling("advancements"));
        Files.delete(directory.resolve(COMMITTED));
        syncDirectory(directory);
    }

    private static void publish(Path dir, Entry entry, boolean recovering) throws IOException {
        String name = entry.id.toString();
        Path target = dir.resolve(name + ".dat"), backup = dir.resolve(name + ".dat_old");
        Path tmp = dir.resolve("create_faults-" + name + ".tmp");
        if (recovering) clearTemporary(tmp);
        if (!recovering || !same(target, entry.player)) {
            PlayerSaveBuffer.writeNewTemporary(tmp, stream -> stream.write(entry.player));
            if (!Files.notExists(target, NOFOLLOW_LINKS)) {
                requireFile(target);
                if (!intact(target)) {
                    // A torn primary must never displace the surviving previous generation.
                    Files.move(target, target.resolveSibling(name + ".damaged-" + UUID.randomUUID()), ATOMIC_MOVE);
                } else {
                    if (!Files.notExists(backup, NOFOLLOW_LINKS)) requireFile(backup);
                    Files.move(target, backup, ATOMIC_MOVE, REPLACE_EXISTING);
                }
            }
            PlayerSaveBuffer.publishFirst(tmp, target);
        }
        sidecar(dir.resolveSibling("stats").resolve(name + ".json"), entry.stats, recovering, false);
        sidecar(dir.resolveSibling("advancements").resolve(name + ".json"), entry.progress, recovering, true);
    }

    private static boolean intact(Path file) {
        try (var in = new GZIPInputStream(Files.newInputStream(file, NOFOLLOW_LINKS))) {
            byte[] block = new byte[8192];
            int read, total = 0;
            while ((read = in.read(block)) != -1) if ((total += read) > 64 * 1024 * 1024) return false;
            return total != 0;
        } catch (IOException bad) { return false; }
    }

    private static void requireFile(Path path) throws IOException {
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw new IOException("Invalid player file " + path);
    }

    private static void clearTemporary(Path path) throws IOException {
        if (!Files.notExists(path, NOFOLLOW_LINKS)) {
            requireFile(path);
            Files.delete(path);
        }
    }

    private static boolean same(Path target, byte[] bytes) throws IOException {
        if (Files.notExists(target, NOFOLLOW_LINKS)) return false;
        requireFile(target);
        if (Files.size(target) != bytes.length) return false;
        return Arrays.equals(Files.readAllBytes(target), bytes);
    }

    private static void sidecar(Path path, byte[] data, boolean recovering, boolean check) throws IOException {
        Path tmp = path.resolveSibling("create_faults-" + path.getFileName() + ".tmp");
        if (recovering) clearTemporary(tmp);
        if ((recovering || check) && same(path, data)) return;
        if (!Files.notExists(path, NOFOLLOW_LINKS)) requireFile(path);
        try (var file = create(tmp)) {
            writeFully(file, ByteBuffer.wrap(data));
            if (!WRITE_THROUGH) file.force(true);
        }
        Files.move(tmp, path, ATOMIC_MOVE, REPLACE_EXISTING);
    }
}
