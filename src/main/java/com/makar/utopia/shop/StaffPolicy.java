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
    private static final Set<String> STATIONS=Set.of("HILL","MEDICAL","MARKET");

    private static boolean economy(List<String> nodes) {
        if (nodes.size()<3 || !nodes.get(0).equals("utopia") || !nodes.get(1).equals("economy")) return false;
        return switch(nodes.get(2)) {
            case "status","audit" -> nodes.size()==3;
            case "stock","top" -> nodes.size()==4 && STATIONS.contains(nodes.get(3));
            case "history" -> nodes.size()==5 && STATIONS.contains(nodes.get(3)) && nodes.get(4).equals("sku");
            default -> false;
        };
    }

    public static boolean watchCommand(List<String> nodes, boolean redirected) {
        return !redirected && (WATCH_COMMANDS.contains(nodes) || economy(nodes));
    }

    public static boolean delegatedCommand(List<String> nodes) {
        return watchCommand(nodes,false) || nodes.equals(List.of("utopia","staff","watch","nick"));
    }

    /** Denial text only. Never authorize from raw command text or argument values. */
    public static String required(String input) {
        var words=input.stripLeading().split(" +",5);
        String branch=words.length>1?words[1]:"";
        String action=words.length>2?words[2]:"";
        return switch(branch) {
            case "staff" -> switch(action) {
                case "add","remove","info","list" -> "OP4";
                case "stop" -> "активное наблюдение";
                default -> "ADMIN или OP4";
            };
            case "player" -> switch(action) {
                case "balance","reputation","backup","validate","rename" -> "OP4";
                default -> "ADMIN или OP4";
            };
            case "stats" -> action.equals("export")?"OP4":"ADMIN или OP4";
            case "contracts","story","data" -> "OP4";
            case "economy" -> action.equals("export") || action.equals("wipe")?"OP4":"ADMIN или OP2 и выше";
            case "perf" -> Set.of("on","off","reset").contains(action)?"OP2 или выше":"ADMIN или OP2 и выше";
            case "refugee" -> action.equals("call")?"OP4":"OP2 или выше";
            case "voice" -> action.equals("policy")?"OP4":"OP2 или выше";
            case "safes" -> action.equals("recover") || action.equals("test") && words.length>3
                    && !words[3].equals("status")?"OP4":"OP2 или выше";
            default -> "ADMIN или OP2 и выше";
        };
    }
    // Voice callbacks run outside the Minecraft server thread. Only immutable UUID data crosses it.
    private static volatile Set<UUID> voiceBlocked = Set.of();
    static void publishWatchers(Set<UUID> ids) { voiceBlocked = Set.copyOf(ids); }
    public static boolean voiceBlocked(UUID id) { return id != null && voiceBlocked.contains(id); }
}
