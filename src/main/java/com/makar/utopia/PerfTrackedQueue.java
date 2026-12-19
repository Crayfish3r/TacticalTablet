package com.makar.utopia;

import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

/** Same FIFO and poll semantics as CLQ; O(1) depth including in-flight offers. */
public final class PerfTrackedQueue<T> {
    private static final class State<T> {
        final ConcurrentLinkedQueue<T> queue = new ConcurrentLinkedQueue<>();
        final AtomicLong depth = new AtomicLong();
    }
    private volatile State<T> state = new State<>();
    public long add(T value) {
        Objects.requireNonNull(value);
        State<T> s = state;
        long depth = s.depth.incrementAndGet();
        try { s.queue.add(value); }
        catch (RuntimeException | Error failure) { s.depth.decrementAndGet(); throw failure; }
        return depth;
    }
    public T poll() {
        State<T> s = state;
        T value = s.queue.poll();
        if (value != null) s.depth.decrementAndGet();
        return value;
    }
    public long depth() { return state.depth.get(); }
    /** Only at server shutdown. Late operations on the retired generation cannot corrupt new depth. */
    public void clear() { state = new State<>(); }
}
