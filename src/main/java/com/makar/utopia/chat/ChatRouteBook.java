package com.makar.utopia.chat;

import java.util.LinkedHashMap;
import java.util.Objects;

/** Per play connection, server thread only. No separate text buffer or persistent data.
 * A global intent matches precisely the timestamp (wire milliseconds) and random salt
 * of ONE vanilla packet, then the actual decoded signed body by object identity.
 * Decoration/filtering may finish later; changing UI mode cannot affect that message.
 * Cancelled/failed messages cannot grow either book beyond its fixed bound.
 * Each validated body gets one immutable route (including denial). */
public final class ChatRouteBook {
    public static final int LIMIT = 64;
    public static final long INTENT_TTL_NANOS = 10_000_000_000L;
    public record PacketKey(long timestampMillis, long salt) {}
    private static final class BodyKey {
        private final Object body;
        BodyKey(Object body) { this.body = Objects.requireNonNull(body); }
        @Override public int hashCode() { return System.identityHashCode(body); }
        @Override public boolean equals(Object other) { return other instanceof BodyKey key && key.body == body; }
    }
    private final LinkedHashMap<PacketKey, Long> offered = new LinkedHashMap<>();
    private final LinkedHashMap<BodyKey, ChatMode> decoded = new LinkedHashMap<>();

    private static boolean fresh(long now, long then) {
        long age = now - then;
        return age >= 0 && age <= INTENT_TTL_NANOS;
    }
    public void offer(PacketKey key, long now) {
        Objects.requireNonNull(key);
        offered.entrySet().removeIf(entry -> !fresh(now, entry.getValue()));
        // A duplicate cannot refresh an existing intent. Overflow fails closed to LOCAL.
        if (offered.containsKey(key) || offered.size() >= LIMIT) return;
        offered.put(key, now);
    }
    public void validated(PacketKey key, Object body, long now) {
        validated(key,body,now,false);
    }
    public void validated(PacketKey key, Object body, long now, boolean blocked) {
        var marked = offered.remove(key);
        // Cancelled decorator callbacks may never consume their bodies. Evict the
        // oldest at capacity. Evicted/unknown callbacks must be discarded, never
        // interpreted as local: a blocked observer callback might arrive after exit.
        var identity = new BodyKey(body);
        if (decoded.containsKey(identity)) return;
        if (decoded.size() >= LIMIT) decoded.remove(decoded.keySet().iterator().next());
        decoded.put(identity, blocked ? null : marked != null && fresh(now, marked) ? ChatMode.GLOBAL : ChatMode.LOCAL);
    }
    public ChatMode consume(Object body) {
        return decoded.remove(new BodyKey(body)); // null = blocked, unknown, evicted or already consumed
    }
    int pendingCount() { return offered.size(); }
    int decodedCount() { return decoded.size(); }
}
