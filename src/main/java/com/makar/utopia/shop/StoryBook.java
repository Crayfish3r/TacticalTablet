package com.makar.utopia.shop;

import com.google.gson.Gson;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Only narrative data. Replies cannot run commands or grant items. */
public record StoryBook(Map<String, Speaker> speakers, Map<String, Document> documents) {
    public record Document(String title, String source, String stamp, String body, String sign) {}
    public record Speaker(String name, String role, Map<String, String> greetings, Map<String, Node> nodes) {
        public String greeting(Context state) {
            var keys = List.of(state.event, state.night ? "night" : "", state.trusted ? "trusted" : "",
                    "origin." + state.origin);
            for (String key : keys) {
                if (!key.isEmpty() && greetings.containsKey(key)) return greetings.get(key);
            }
            return nodes.get("start").text;
        }
    }

    public record Context(String event, String origin, boolean trusted, boolean night, int chapter, int reputation) {}
    public record Node(String text, List<Choice> choices) {}
    public record Choice(String label, String to, int chapter, int reputation, String remember) {
        public String lock(Context state) {
            if (chapter > state.chapter) return "Глава " + chapter;
            if (reputation > state.reputation) return reputation + " реп.";
            if (remember != null && !state.origin.isEmpty() && !remember.equals(state.origin)) return "Ответ дан";
            return "";
        }
    }

    public static final Set<String> READABLE = Set.of("old_photo", "warehouse_invoice", "route_sheet",
            "courier_tag", "courier_note", "sealed_envelope", "opened_envelope", "evacuation_order",
            "patient_record", "patient_log", "debt_note", "classified_documents", "lesetsk_passport",
            "city_id", "port_keycard", "factory_keycard", "black_keycard", "archive_tape");
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_]{0,39}");

    public static StoryBook parse(String json) {
        StoryBook book = new Gson().fromJson(json, StoryBook.class);
        check(book.speakers.keySet().equals(Set.of("HILL","MEDICAL","MARKET")), "speakers");
        check(book.documents.keySet().equals(READABLE), "documents");
        book.documents.forEach((id, doc) -> {
            text(doc.title, 64, id);
            text(doc.source, 80, id);
            text(doc.stamp, 24, id);
            text(doc.body, 4096, id);
            text(doc.sign, 80, id);
        });
        book.speakers.forEach((id, speaker) -> {
            text(speaker.name, 32, id);
            text(speaker.role, 48, id);
            check(speaker.nodes.containsKey("start") && speaker.nodes.size() <= 96, id);
            speaker.greetings.values().forEach(line -> text(line, 600, id));
            var reached = new HashSet<String>();
            var pending = new ArrayDeque<String>();
            pending.add("start");
            while (!pending.isEmpty()) {
                String key = pending.remove();
                if (!reached.add(key)) continue;
                check(ID.matcher(key).matches() && speaker.nodes.containsKey(key), id + "/" + key);
                Node node = speaker.nodes.get(key);
                text(node.text, 600, key);
                check(node.choices != null && node.choices.size() <= 5, key);
                for (Choice c : node.choices) {
                    text(c.label, 64, key);
                    check(c.chapter >= 0 && c.chapter <= 4 && c.reputation >= 0 && c.reputation <= 1000, key);
                    check(c.remember == null || Set.of("work","family","road").contains(c.remember), key);
                    if (c.to.startsWith("@")) check(READABLE.contains(c.to.substring(1)) && c.remember == null, c.to);
                    else pending.add(c.to);
                }
            }
            check(reached.equals(speaker.nodes.keySet()), "unreachable nodes in " + id);
        });
        return book;
    }

    private static void text(String value, int max, String id) {
        check(value != null && !value.isBlank() && value.length() <= max, id);
    }

    private static void check(boolean valid, String id) {
        if (!valid) throw new IllegalArgumentException("Invalid story data: " + id);
    }
}
