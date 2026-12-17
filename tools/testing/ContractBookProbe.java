package com.makar.utopia.shop;

import com.makar.utopia.shop.ContractBook.*;
import com.makar.utopia.boundary.Polygon;
import com.google.gson.JsonParser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public final class ContractBookProbe {
    static void expect(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
    }

    public static void main(String[] args) throws Exception {
        Path defaults = Path.of("src/main/resources/defaults/utopia");
        String json = Files.readString(defaults.resolve("contracts.json"));
        ContractBook book = ContractBook.parse(json);
        if (args.length==1) {
            var old=ContractBook.parse(Files.readString(Path.of(args[0]))).withPartners();
            var current=book.withPartners();
            expect(old.points().equals(current.points()) && old.jobs().size()==current.jobs().size(),"same catalog");
            for (int i=0;i<old.jobs().size();i++) {
                var previous=old.jobs().get(i);
                var updated=current.jobs().get(i);
                if (previous.id().equals("express"))
                    previous=new Job(previous.id(),previous.trader(),previous.title(),updated.brief(),previous.chapter(),
                            previous.dollars(),previous.reputation(),previous.oneLife(),previous.duration(),
                            previous.reward(),previous.amount(),previous.steps());
                expect(previous.equals(updated),"effective change "+previous.id());
            }
        }
        expect(book.jobs().size()==34, "catalog");
        var story = book.jobs().stream().filter(Job::story).toList();
        expect(story.stream().map(Job::dollars).toList().equals(List.of(20,35,60,75)), "story payout");
        expect(story.stream().map(Job::reputation).toList().equals(List.of(15,25,30,40)), "story rep");
        var hill = book.jobs().stream().filter(j -> !j.story() && j.trader().equals("HILL")).toList();
        expect(hill.stream().map(Job::dollars).toList().equals(List.of(15,50,20,30,12,30,25,12,60,35)), "daily payout");
        expect(hill.stream().map(Job::reputation).toList().equals(List.of(5,8,5,8,5,10,10,5,20,12)), "daily rep");
        var job = book.find("welcome");
        Progress start = new Progress(0,0);
        expect(job.advance(start,Kind.TALK,"HILL",1).equals(start), "no skipping tablet");
        var p = job.advance(start,Kind.TABLET,"*",1);
        p = job.advance(p,Kind.TALK,"HILL",1);
        p = job.advance(p,Kind.TALK,"MEDICAL",1);
        expect(job.advance(p,Kind.BUY,"moderndamage:sterile_gauze",6).equals(p), "wrong purchase");
        p = job.advance(p,Kind.BUY,"moderndamage:israeli_bandage",3);
        expect(p.step()==4 && p.count()==0, "one bandage bundle");
        expect(job.advance(p,Kind.TALK,"HILL",1).step()==5, "return to Bodyan");
        for (Job chapter : story) {
            var next=start;
            for (Step step : chapter.steps())
                next=chapter.advance(next,step.kind(),step.target(),step.count());
            expect(chapter.step(next.step())==null,chapter.id());
        }
        var port=book.find("stocks");
        expect(port.advance(start,Kind.OPEN,"PIER",1).equals(start),"wrong area");
        expect(port.advance(start,Kind.OPEN,"PORT",5).equals(start),"opening no longer counts");
        expect(book.find("quiet").advance(start,Kind.VISIT,"cache",1).equals(start),"no generic search");
        var source=JsonParser.parseString(json).getAsJsonObject();
        expect(book.format()==2 && book.withPartners().jobs().subList(0,book.jobs().size()).equals(book.jobs()),
                "current definitions must survive loading unchanged");
        for (var entry:source.getAsJsonArray("jobs")) {
            var raw=entry.getAsJsonObject();
            if (!raw.get("id").getAsString().equals("quiet")) continue;
            raw.addProperty("minutes",48);
            raw.addProperty("brief","Custom description");
        }
        var custom=ContractBook.parse(source.toString()).withPartners().find("quiet");
        expect(custom.duration()==48 && custom.brief().equals("Custom description"),"editable special jobs");
        source.remove("format");
        for (var entry:source.getAsJsonArray("jobs")) {
            var raw=entry.getAsJsonObject();
            var id=raw.get("id").getAsString();
            if (id.equals("pressure")) raw.addProperty("brief","…");
            if (!id.equals("stocks") && !id.equals("quiet")) continue;
            var step=raw.getAsJsonArray("steps").get(0).getAsJsonObject();
            step.addProperty("kind",id.equals("stocks")?"OPEN":"VISIT");
            step.addProperty("target",id.equals("stocks")?"PORT":"cache");
        }
        var revised=ContractBook.parse(source.toString()).withPartners();
        for (String id:List.of("stocks","quiet")) {
            var j=revised.find(id);
            expect(j.duration()==35 && j.step(0).kind()==Kind.FIELD && j.steps().size()==1,id);
        }
        expect(book.find("haul").oneLife() && book.find("haul").step(0).count()==10,"one life");
        expect(book.find("junk").step(0).count()==320 && book.find("snacks").step(0).count()==20,"deliveries");
        long boundary=ContractBook.rotationEnd(0);
        expect(ContractBook.rotationAt(boundary-1)==0 && ContractBook.rotationAt(boundary)==1,"rotation boundary");
        expect(!port.expired(0,boundary+600000,boundary) && port.expired(0,boundary+600000,boundary+600000),
                "active deadline survives rotation");
        expect(book.jobs().stream().allMatch(j->j.duration()>=15 && j.duration()<=90),"duration range");
        expect(book.find("express").duration()==15 && book.find("last").duration()==90,"short and rare orders");
        int[] rep={0,99,100,249,250,499,500,999,1000,2000};
        int[] prices={100,100,97,97,95,95,92,92,88,88};
        for(int i=0;i<rep.length;i++) expect(ContractBook.price(100,rep[i])==prices[i],"discount "+rep[i]);
        var player=new UUID(123,456);
        var seen=new HashSet<String>();
        for (int i=0;i<100;i++) {
            var pool=book.rotation(player,i);
            expect(pool.equals(book.rotation(player,i)) && new HashSet<>(pool).size()==9,"stable selection");
            for (String t : ContractBook.TRADERS)
                expect(pool.stream().filter(j -> t.equals(j.trader()) && !j.story()).count()==3,t);
            pool.forEach(j -> seen.add(j.id()));
        }
        expect(seen.size()==30,"entire pool reachable");
        var map=JsonParser.parseString(Files.readString(defaults.resolve("lesetsk.json"))).getAsJsonObject();
        for (String zone : List.of("perimeter","port","tishina","factory","pier","black_market","camp","hill")) {
            var coords=(map.has(zone)?map:map.getAsJsonObject("zones")).getAsJsonArray(zone);
            var vertices=new ArrayList<Polygon.Point>();
            for (var xy:coords) vertices.add(new Polygon.Point(xy.getAsJsonArray().get(0).getAsDouble(),
                    xy.getAsJsonArray().get(1).getAsDouble()));
            var polygon=new Polygon(vertices);
            var ids=switch(zone) {
                case "perimeter" -> book.points().keySet();
                case "port" -> Set.of("warehouse","invoice","port");
                case "tishina" -> Set.of("cache","courier","badge","house1","house2","house3","pharmacy","check2");
                case "black_market" -> Set.of("market","ledger");
                default -> Set.of(zone);
            };
            for(String id:ids) {
                var point=book.points().get(id);
                expect(polygon.contains(point.x(),point.z()),zone+" / "+id);
            }
        }
        for (String bad : List.of(json.replace("\"first\"","\"welcome\""),json.replace("warehouse","not-valid!"))) {
            try { ContractBook.parse(bad); throw new AssertionError("invalid catalog accepted"); }
            catch (IllegalArgumentException expected) { }
        }
        System.out.println("CONTRACT_BOOK_PROBE PASSED");
    }
}
