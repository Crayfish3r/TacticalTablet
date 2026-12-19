package com.makar.utopia;

import java.util.Arrays;

/** Fixed-size recent window plus session-wide aggregates. Server thread only. */
final class PerfWindow {
    private final long[] nanos;
    private int cursor, size;
    private long count, total, min, max;
    PerfWindow(int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("capacity");
        nanos = new long[capacity];
        clear();
    }
    void add(long value) {
        if (value < 0) return;
        nanos[cursor] = value;
        cursor = (cursor + 1) % nanos.length;
        if (size < nanos.length) size++;
        count++;
        total += value;
        min = Math.min(min, value);
        max = Math.max(max, value);
    }
    void clear() { cursor = size = 0; count = total = max = 0; min = Long.MAX_VALUE; }
    long count() { return count; }
    long total() { return total; }
    long min() { return count == 0 ? 0 : min; }
    long max() { return max; }
    double mean() { return count == 0 ? 0 : (double) total / count; }
    int size() { return size; }
    long[] sorted() { long[] copy = Arrays.copyOf(nanos, size); Arrays.sort(copy); return copy; }
    /** Nearest rank: ceil(p*n/100), with p in [1,100]. */
    static long percentile(long[] sorted, int p) {
        if (sorted.length == 0 || p < 1 || p > 100) throw new IllegalArgumentException("percentile");
        return sorted[(int)(((long)p * sorted.length + 99) / 100) - 1];
    }
}
