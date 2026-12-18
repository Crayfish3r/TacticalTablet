package com.makar.utopia.client.handbook;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class HandbookProbe {
    public static void main(String[] args) throws IOException {
        String source = Files.readString(Path.of("src/main/resources/assets/utopia/handbook/ru_ru.json"));
        Handbook book = parse(source);
        check(book.categories.size() == 8 && book.articles.size() == 37);
        check(book.articles.stream().mapToInt(a -> a.related().size()).sum() == 110);
        check(book.article("first_steps").title().equals("Первые шаги"));
        check(book.search("survival", "  ").size() == 6);
        for (String q : new String[]{" ПЕр вЫе \t ШАГИ", "Новичок", "прибытия в лесецк", "познакомься с Бодяном"})
            check(book.search("events", q).contains(book.article("first_steps")));
        check(book.search("survival", "приемка").equals(book.search("survival", "ПРИЁМКА")));
        check(book.search("survival", "приемка").contains(book.article("logistics")));
        check(book.search("survival", "абракадабра").isEmpty());
        check(Handbook.FALLBACK.article("first_steps") != null && !source.contains("developer_sources"));
        reject(source.replace("\"format\": 1", "\"format\": 2"));
        reject(source.replace("\"tablet\"", "\"first_steps\""));
        reject(source.replaceFirst("\"tablet\"", "\"missing\""));
        reject(source.replaceFirst("\"tablet\"", "\"zones\""));
        reject(source.replaceFirst("\"economy\"", "\"survival\""));
        reject(source.replace("Первые шаги", "х".repeat(150)));
        reject(source + "{}");
        reject("[ ".repeat(5000));
        reject("{");
        reject(" ".repeat(Handbook.MAX_BYTES) + source);
        System.out.println("Handbook OK: 8 categories / 37 articles / 110 links, search and invalid resources");
    }

    private static Handbook parse(String s) throws IOException {
        return Handbook.read(new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8)));
    }

    private static void reject(String s) {
        try {
            parse(s);
            throw new AssertionError("Invalid resource accepted");
        } catch (IOException | IllegalArgumentException | IllegalStateException expected) { }
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
}
