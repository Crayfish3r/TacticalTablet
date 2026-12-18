package com.makar.utopia.client.handbook;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Immutable local catalogue. No game state, commands or recursive traversal of links. */
final class Handbook {
    static final int MAX_BYTES = 192 * 1024;
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_]{0,47}");
    private static final Pattern SPACE = Pattern.compile("[\\s\\p{Z}]+");
    record Category(String id, String title, String icon) {}
    record Article(String id, String category, String title, String summary, List<String> paragraphs,
                   List<String> keywords, List<String> related) {}

    static final Handbook FALLBACK = new Handbook(List.of(new Category("survival", "Основы выживания", "compass")),
            List.of(new Article("first_steps", "survival", "Первые шаги", "Лесецк",
                    List.of("Открой планшет клавишей TAB и проверь текущую цель. На Холме поговори с Бодяном.",
                            "Полный справочник недоступен. Проверь наборы ресурсов и перезагрузи их."),
                    List.of(), List.of())));

    final List<Category> categories;
    final List<Article> articles;
    private final Map<String, Article> byId = new LinkedHashMap<>();
    private final Map<String, String> index = new LinkedHashMap<>();

    private Handbook(List<Category> categories, List<Article> articles) {
        this.categories = categories;
        this.articles = articles;
        var ids = new HashSet<String>();
        for (var c : categories) require(ids.add(c.id));
        for (var a : articles) {
            require(ids.contains(a.category) && byId.putIfAbsent(a.id, a) == null);
            index.put(a.id, normalize(String.join("\n", a.title, a.summary,
                    String.join("\n", a.keywords), String.join("\n", a.paragraphs))));
        }
        require(byId.containsKey("first_steps"));
        for (var c : categories) require(articles.stream().anyMatch(a -> a.category.equals(c.id)));
        for (var a : articles) {
            require(!a.related.contains(a.id) && byId.keySet().containsAll(a.related)
                    && new HashSet<>(a.related).size() == a.related.size());
        }
    }

    Article article(String id) { return byId.get(id); }

    static String normalize(String s) {
        return SPACE.matcher(s.toLowerCase(Locale.ROOT).replace('ё', 'е')).replaceAll("");
    }

    List<Article> search(String category, String query) {
        String key = normalize(query);
        return articles.stream().filter(a -> key.isEmpty() ? a.category.equals(category)
                : index.get(a.id).contains(key)).toList();
    }

    static Handbook read(InputStream input) throws IOException {
        byte[] bytes = input.readNBytes(MAX_BYTES + 1);
        require(bytes.length <= MAX_BYTES);
        String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        try (var reader = new JsonReader(new StringReader(json))) {
            var root = value(reader, 0).getAsJsonObject();
            require(reader.peek() == JsonToken.END_DOCUMENT && root.getAsJsonPrimitive("format").isNumber()
                    && "1".equals(root.get("format").getAsString()) && "ru_ru".equals(text(root.get("locale"), 8)));
            var categories = list(root, "categories", 1, 16, e -> {
                var c = e.getAsJsonObject();
                return new Category(id(c.get("id")), text(c.get("title"), 56), id(c.get("icon")));
            });
            var articles = list(root, "articles", 1, 128, e -> {
                var a = e.getAsJsonObject();
                return new Article(id(a.get("id")), id(a.get("category")), text(a.get("title"), 100),
                        text(a.get("summary"), 300), list(a, "paragraphs", 1, 16, p -> text(p, 1200)),
                        list(a, "keywords", 0, 32, k -> text(k, 64)), list(a, "related", 0, 8, Handbook::id));
            });
            return new Handbook(categories, articles);
        }
    }

    // The deepest allowed path is articles[] -> paragraphs[] -> string.
    private static JsonElement value(JsonReader reader, int depth) throws IOException {
        require(depth <= 4);
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    require(name.length() <= 48 && !object.has(name) && object.size() < 16);
                    object.add(name, value(reader, depth + 1));
                }
                reader.endObject();
                yield object;
            }
            case BEGIN_ARRAY -> {
                var array = new com.google.gson.JsonArray();
                reader.beginArray();
                while (reader.hasNext()) {
                    require(array.size() < 128);
                    array.add(value(reader, depth + 1));
                }
                reader.endArray();
                yield array;
            }
            case STRING -> new com.google.gson.JsonPrimitive(reader.nextString());
            case NUMBER -> new com.google.gson.JsonPrimitive(reader.nextInt());
            default -> throw new IllegalArgumentException("Invalid handbook value");
        };
    }

    private static <T> List<T> list(JsonObject object, String field, int min, int max, Function<JsonElement, T> parse) {
        var array = object.getAsJsonArray(field);
        require(array != null && array.size() >= min && array.size() <= max);
        var result = new ArrayList<T>();
        for (var e : array) result.add(parse.apply(e));
        return List.copyOf(result);
    }

    private static String id(JsonElement e) {
        String s = text(e, 48);
        require(ID.matcher(s).matches());
        return s;
    }

    private static String text(JsonElement e, int max) {
        require(e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString());
        String s = e.getAsString();
        require(!s.isBlank() && s.length() <= max && s.indexOf('§') < 0
                && s.codePoints().noneMatch(Character::isISOControl));
        return s;
    }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid handbook format, size, ID or reference");
    }
}
