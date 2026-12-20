package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Detached manifest/enrollment checks. Real Forge admission/mixins are separate acceptance tests. */
public final class ActivationProbe {
    private static int checks;
    private static final UUID ID=UUID.fromString("10000000-0000-4000-8000-000000000001");
    private static final Nickname NAME=new Nickname("ZumaTest");
    @FunctionalInterface interface Action{void run()throws Exception;}
    private static void ok(boolean b,String why){checks++;if(!b)throw new AssertionError(why);}
    private static void rejects(Action f,String why)throws Exception{try{f.run();}catch(IOException|IllegalArgumentException ex){checks++;return;}throw new AssertionError("Expected rejection: "+why);}
    private static PlayerProfile fresh(long rev,UUID receipt,Map<String,TypedNbt.Tag> journal){return new PlayerProfile(NAME,rev,1000,TypedNbt.compound(journal),receipt,TypedNbt.compound(Map.of("utopiaPendingHillSpawn",new TypedNbt.Tag(1,1L))));}
    public static void main(String[] args)throws Exception{
        Path world=Files.createTempDirectory("utopia063-probe-").toRealPath();try{
            ok(!ActivationManifest.present(world),"legacy no marker");rejects(()->ActivationManifest.read(world),"missing root");
            Path root=Files.createDirectory(world.resolve("utopia"));Path map=root.resolve(ActivationManifest.MAPPING), marker=root.resolve(ActivationManifest.MARKER);
            Files.writeString(map,ID+"\t"+NAME.spelling()+"\tverified test\n",StandardCharsets.UTF_8);
            var fields=new LinkedHashMap<String,Object>();fields.put("schema",1);fields.put("authority","NAME_JSON");fields.put("durability","PROCESS_CRASH_ONLY");fields.put("mappingSha256",PlayerDataStore.hash(Files.readAllBytes(map)));fields.put("launcherOnly",true);
            Files.write(marker,StrictJson.encode(fields));ok(ActivationManifest.present(world),"marker exists");
            var m=ActivationManifest.read(world);ok(m.identities().verifySession(ID,NAME.spelling()).nickname().equals(NAME),"verified name");
            rejects(()->m.identities().verifySession(ID,"zumatest"),"canonical case");
            fields.put("launcherOnly",false);Files.write(marker,StrictJson.encode(fields));rejects(()->ActivationManifest.read(world),"operator acknowledgement");
            fields.put("launcherOnly",true);Files.write(marker,StrictJson.encode(fields));Files.writeString(map,"# changed\n",StandardCharsets.UTF_8,StandardOpenOption.APPEND);rejects(()->ActivationManifest.read(world),"mapping digest");
            Files.createDirectory(root.resolve("backups"));var ticketDir=Files.createDirectory(root.resolve("enrollments"));Path ticket=ticketDir.resolve(NAME.spelling()+".new");
            ok(!ActivationManifest.freshEnrollment(world,fresh(0,null,Map.of()),ID),"no explicit enrollment");
            Files.writeString(ticket,ID+"\n",StandardCharsets.US_ASCII);ok(ActivationManifest.freshEnrollment(world,fresh(0,null,Map.of()),ID),"explicit virgin enrollment");
            ok(!ActivationManifest.freshEnrollment(world,fresh(1,null,Map.of()),ID),"existing revision not recreated");
            ok(!ActivationManifest.freshEnrollment(world,fresh(0,ID,Map.of()),ID),"receipt not recreated");
            ok(!ActivationManifest.freshEnrollment(world,fresh(0,null,Map.of("opaque",new TypedNbt.Tag(3,5L))),ID),"existing journal not recreated");
            rejects(()->ActivationManifest.freshEnrollment(world,fresh(0,null,Map.of()),UUID.randomUUID()),"wrong technical locator");
            Files.createDirectory(root.resolve("backups").resolve("zumatest"));ok(!ActivationManifest.freshEnrollment(world,fresh(0,null,Map.of()),ID),"historical backup blocks creation");
            System.out.println("ActivationProbe PASS: "+checks+" checks");
        }finally{try(var files=Files.walk(world)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
