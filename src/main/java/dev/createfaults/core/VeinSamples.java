package dev.createfaults.core;

import java.util.Arrays;

/**
 * Sparse chunk-local ore samples. One sorted int per generated ore, without block entities or
 * per-ore NBT names. High 20 bits are signed Y and local Z/X. Low 12 bits are the vein sample.
 */
public final class VeinSamples {
    private static final int MASK = 4095;
    private static final int[] EMPTY = new int[0];
    private int[] entries = EMPTY;
    private int size;

    public static long mix(long value) {
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }

    public static int sample(long seed, int dimension, long origin, int mineral) {
        long hash = mix(seed ^ ((long) dimension << 32) ^ (mineral & 0xffffffffL));
        return (int) mix(hash ^ origin) & MASK;
    }

    private int find(int key) {
        int start = 0, end = size;
        while (start < end) {
            int mid = (start + end) >>> 1;
            int found = entries[mid] >> 12;
            if (found == key) return mid;
            if (found < key) start = mid + 1;
            else end = mid;
        }
        return ~start;
    }

    public synchronized int get(int key) {
        int at = find(key);
        return at < 0 ? -1 : entries[at] & MASK;
    }

    public synchronized void put(int key, int sample) {
        if (key != (key << 12 >> 12) || (sample & MASK) != sample)
            throw new IllegalArgumentException("Invalid ore key or sample");
        int at = find(key);
        if (at < 0) {
            at = ~at;
            if (size == entries.length) entries = Arrays.copyOf(entries, Math.max(16, size + size / 2));
            if (at < size) System.arraycopy(entries, at, entries, at + 1, size - at);
            size++;
        }
        entries[at] = key << 12 | sample;
    }

    public synchronized int remove(int key) {
        int at = find(key);
        if (at < 0) return -1;
        int sample = entries[at] & MASK;
        if (at < --size) System.arraycopy(entries, at + 1, entries, at, size - at);
        if (size == 0) entries = EMPTY;
        return sample;
    }

    public synchronized int size() { return size; }

    public synchronized int[] snapshot() {
        return Arrays.copyOf(entries, size);
    }

    public synchronized VeinSamples copy() {
        var copy = new VeinSamples();
        copy.entries = snapshot();
        copy.size = size;
        return copy;
    }

    public static VeinSamples load(int[] saved, int minY, int height) {
        if (saved.length > (long) height * 256) throw new IllegalArgumentException("Too many ore samples");
        int lastKey = Integer.MIN_VALUE;
        for (int entry : saved) {
            int key = entry >> 12, y = key >> 8;
            if (key <= lastKey || y < minY || y >= minY + height)
                throw new IllegalArgumentException("Duplicate, unordered or out-of-world ore sample");
            lastKey = key;
        }
        var loaded = new VeinSamples();
        loaded.entries = saved.clone();
        loaded.size = saved.length;
        return loaded;
    }
}
