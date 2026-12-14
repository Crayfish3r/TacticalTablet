package com.makar.utopia.shop;

import com.makar.utopia.shop.StoryBook.Context;
import com.makar.utopia.shop.StoryBook.Speaker;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

public final class StoryBookProbe {
    private static void check(boolean ok,String name) {
        if (!ok) throw new AssertionError(name);
    }

    private static Set<String> archive(StoryBook book,Context state) {
        var papers=new HashSet<String>();
        for (Speaker speaker : book.speakers().values()) {
            var pending=new ArrayDeque<String>();
            var reached=new HashSet<String>();
            pending.add("start");
            while (!pending.isEmpty()) {
                var key=pending.remove();
                if (!reached.add(key)) continue;
                for (var c : speaker.nodes().get(key).choices()) {
                    if (!c.lock(state).isEmpty()) continue;
                    if (c.to().startsWith("@")) papers.add(c.to().substring(1));
                    else pending.add(c.to());
                }
            }
        }
        return papers;
    }

    private static void invalid(String json) {
        try {
            StoryBook.parse(json);
            throw new AssertionError("Invalid story accepted");
        } catch (IllegalArgumentException expected) { }
    }

    public static void main(String[] args) throws Exception {
        var base=Path.of("src/main/resources/defaults/utopia");
        var json=Files.readString(base.resolve("story.json"));
        var book=StoryBook.parse(json);
        var jobs=ContractBook.parse(Files.readString(base.resolve("contracts.json")));
        var beginner=new Context("","",false,false,0,0);
        var finished=new Context("","road",true,true,4,1000);
        var family=new Context("","family",false,false,0,0);
        check(book.documents().size()==18 && book.speakers().size()==3,"book size");
        check(archive(book,finished).equals(StoryBook.READABLE),"all papers reachable without creative");
        check(!archive(book,beginner).contains("opened_envelope"),"sealed letter");
        check(!archive(book,new Context("","",true,false,3,1000)).contains("opened_envelope"),"no early disclosure");
        check(archive(book,new Context("","",false,false,4,0)).contains("opened_envelope"),"archive after handoff");
        var bodyan=book.speakers().get("HILL");
        check(bodyan.nodes().get("arrival").choices().get(0).lock(family).equals("Ответ дан"),"persistent motive");
        check(bodyan.nodes().get("arrival").choices().get(1).lock(family).isEmpty(),"same motive allowed");
        check(!bodyan.nodes().get("start").choices().get(4).lock(beginner).isEmpty(),"rep gate");
        check(bodyan.greeting(family).equals(bodyan.greetings().get("origin.family")),"personal greeting");
        check(bodyan.greeting(new Context("beyond.4","road",true,true,1,1000))
                .equals(bodyan.greetings().get("beyond.4")),"quest takes priority");
        int nodes=0,answers=0;
        for (var s : book.speakers().values()) {
            nodes+=s.nodes().size();
            for (var node : s.nodes().values()) answers+=node.choices().size();
            for (String greeting : s.greetings().keySet()) {
                if (greeting.equals("trusted") || greeting.equals("night") || greeting.startsWith("origin.")) continue;
                int dot=greeting.lastIndexOf('.');
                var job=jobs.find(greeting.substring(0,dot));
                check(job.story() && Integer.parseInt(greeting.substring(dot+1))<=job.steps().size(),greeting);
            }
        }
        invalid(json.replace("@old_photo","@unknown"));
        invalid(json.replace("\"to\": \"arrival\"","\"to\": \"missing_node\""));
        invalid(json.replace("\"remember\": \"work\"","\"remember\": \"bad\""));
        System.out.println("STORY_BOOK_PROBE PASSED • "+nodes+" nodes, "+answers+" options, "+book.documents().size()+" documents");
    }
}
