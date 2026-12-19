package com.makar.utopia;

/** Pausable elapsed-time clock. All methods called on server thread. */
final class PerfSession {
    private boolean running;
    private long since, elapsed;
    boolean running() { return running; }
    void on(long now) { if (!running) { since = now; running = true; } }
    void off(long now) { if (running) { elapsed += now - since; running = false; } }
    void reset(long now) { elapsed = 0; if (running) since = now; }
    long elapsed(long now) { return elapsed + (running ? now - since : 0); }
}
