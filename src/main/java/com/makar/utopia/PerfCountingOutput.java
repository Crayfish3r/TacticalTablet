package com.makar.utopia;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;

/** Counts bytes on the existing stream without additional I/O or buffering. */
public final class PerfCountingOutput extends OutputStream {
    private final OutputStream delegate;
    private long count;
    public PerfCountingOutput(OutputStream delegate) { this.delegate = Objects.requireNonNull(delegate); }
    public long count() { return count; }
    @Override public void write(int value) throws IOException { delegate.write(value); count++; }
    @Override public void write(byte[] bytes, int off, int len) throws IOException {
        delegate.write(bytes,off,len); count += len;
    }
    @Override public void flush() throws IOException { delegate.flush(); }
    @Override public void close() throws IOException { delegate.close(); }
}
