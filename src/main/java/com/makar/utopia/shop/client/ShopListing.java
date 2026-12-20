package com.makar.utopia.shop.client;

import java.util.*;
import java.util.regex.Pattern;

/** Only client display data. A group has no purchase ID. */
final class ShopListing {
    private static final Pattern SPACE = Pattern.compile("(?U)\\s+");
    enum Sort { DEFAULT, ASC, DESC, NAME }

    record Entry(int id, long quote, String key, int category, String name, String alias,
                 boolean used, boolean stocked, long cents) {}

    record Row(String key, String name, long cents, int lots, Entry offer) {
        boolean group() { return offer == null; }
        boolean child() { return !group() && offer.used(); }
    }

    static String normalize(String text) {
        return SPACE.matcher(text.toLowerCase(Locale.ROOT).replace('ё','е')).replaceAll(" ").trim();
    }

    static boolean inStock(int lots, int units, int pack) {
        return lots>0 && pack>0 && units>=pack;
    }

    static String key(String station, String item, String variant, boolean used, int pack) {
        return station+"|"+item+"|"+variant+"|"+(used ? "used" : "pack"+pack);
    }

    record Filter(int category, String query, boolean stock, boolean affordable, boolean used, Sort sort) {
        boolean inScope(Entry e) {
            return !query.isEmpty() || category < 0 || e.category == category;
        }
        boolean matches(Entry e, long balance) {
            return inScope(e) && (!stock || e.stocked) && (!affordable || e.cents <= balance)
                    && (!used || e.used) && (query.isEmpty() || normalize(e.name).contains(query)
                    || normalize(e.alias).contains(query));
        }
    }

    final List<Row> rows;
    final boolean noMatches;
    private final Map<Integer,Entry> visible = new HashMap<>();

    ShopListing(List<Entry> entries, Filter filter, long balance, Set<String> favorites, Set<String> expanded) {
        var groups = new LinkedHashMap<String,List<Row>>();
        var roots = new ArrayList<Row>();
        boolean any = false;
        for (var e : entries) {
            any |= filter.inScope(e);
            if (!filter.matches(e,balance)) continue;
            var row = new Row(e.key,e.name,e.cents,1,e);
            if (e.used) groups.computeIfAbsent(e.key, ignored -> new ArrayList<>()).add(row);
            else roots.add(row);
        }
        groups.forEach((key,children) -> roots.add(new Row(key,children.get(0).name,
                children.stream().mapToLong(Row::cents).min().orElseThrow(),children.size(),null)));
        noMatches = any && roots.isEmpty();
        // Stable sorts retain snapshot order for ties, including distinct identical-looking lots.
        Comparator<Row> order = switch (filter.sort) {
            case DEFAULT -> (a,b) -> 0;
            case ASC -> Comparator.comparingLong(Row::cents);
            case DESC -> Comparator.comparingLong(Row::cents).reversed();
            case NAME -> Comparator.comparing(row -> normalize(row.name));
        };
        roots.sort(Comparator.comparing((Row row) -> !favorites.contains(row.key)).thenComparing(order));
        var result = new ArrayList<Row>();
        for (var row : roots) {
            result.add(row);
            if (row.group() && expanded.contains(row.key)) {
                var children = groups.get(row.key);
                children.sort(order);
                result.addAll(children);
            }
        }
        rows = List.copyOf(result);
        for (var row : rows) if (!row.group()) visible.put(row.offer.id,row.offer);
    }

    boolean retains(int id, long quote, String key) {
        var e = visible.get(id);
        return e != null && e.quote == quote && e.key.equals(key);
    }

    int position(int id) {
        for (int i=0; i<rows.size(); i++) {
            var row = rows.get(i);
            if (!row.group() && row.offer.id==id) return i;
        }
        return -1;
    }

    boolean inWindow(int id, int start, int count) {
        int index = position(id);
        return index>=start && index<start+count;
    }
}
