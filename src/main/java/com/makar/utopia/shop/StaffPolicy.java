package com.makar.utopia.shop;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Explicit permissions for this feature only. Never change vanilla permission levels. */
public final class StaffPolicy {
    private StaffPolicy() {}
    private static final Set<List<String>> WATCH_COMMANDS = Set.of(
            List.of("utopia", "staff", "stop"),
            List.of("utopia", "staff", "inventory", "nick"),
            List.of("utopia", "staff", "locate", "nick"),
            List.of("utopia", "staff", "payments", "nick"),
            List.of("utopia", "player", "list"),
            List.of("utopia", "player", "list", "page"),
            List.of("utopia", "player", "info", "nick"),
            List.of("utopia", "player", "stats", "nick"),
            List.of("utopia", "player", "contracts", "nick"),
            List.of("utopia", "player", "tutorial", "nick"),
            List.of("utopia", "stats", "server"),
            List.of("utopia", "stats", "refresh"),
            List.of("utopia", "perf"),
            List.of("utopia", "perf", "report"),
            List.of("utopia", "perf", "top"));
    public static boolean watchCommand(List<String> nodes, boolean redirected) {
        return !redirected && WATCH_COMMANDS.contains(nodes);
    }
    // Voice callbacks run outside the Minecraft server thread. Only immutable UUID data crosses it.
    private static volatile Set<UUID> voiceBlocked = Set.of();
    static void publishWatchers(Set<UUID> ids) { voiceBlocked = Set.copyOf(ids); }
    public static boolean voiceBlocked(UUID id) { return id != null && voiceBlocked.contains(id); }
}
