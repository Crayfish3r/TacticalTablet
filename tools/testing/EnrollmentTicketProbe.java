package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class EnrollmentTicketProbe {
    private static int checks;
    private static final UUID ID=UUID.fromString("10000000-0000-4000-8000-000000000001");
    private static final String NAME="ZumaTest";
    private static final boolean STRICT=!System.getProperty("os.name").startsWith("Windows");
    @FunctionalInterface interface Action{void run()throws Exception;}
    private static void ok(boolean b,String why){checks++;if(!b)throw new AssertionError(why);}
    private static void rejects(Action f,String why)throws Exception{try{f.run();}catch(IOException ex){checks++;return;}throw new AssertionError("Expected rejection: "+why);}
    public static void main(String[] args)throws Exception{
        Path world=Files.createTempDirectory("utopia064-ticket-").toRealPath();try{
            Files.createDirectory(world.resolve("utopia"));
            ok(!EnrollmentTicket.available(world,NAME,ID),"no enrollment dir");
            ok(!EnrollmentTicket.consume(world,NAME,ID,STRICT),"no ticket to consume");
            Path dir=Files.createDirectory(world.resolve("utopia/enrollments")),fresh=dir.resolve(NAME+".new"),used=dir.resolve(NAME+".used");
            rejects(()->EnrollmentTicket.available(world,"../outside",ID),"path traversal");
            Files.writeString(fresh,"invalid\n");rejects(()->EnrollmentTicket.available(world,NAME,ID),"malformed");Files.delete(fresh);
            Files.writeString(fresh,ID+"\n");ok(EnrollmentTicket.available(world,NAME,ID),"fresh");
            rejects(()->EnrollmentTicket.available(world,NAME,UUID.randomUUID()),"wrong UUID");
            ok(EnrollmentTicket.consume(world,NAME,ID,STRICT),"consume");
            ok(!Files.exists(fresh)&&Files.readString(used).equals(ID+"\n"),"durable used ticket");
            ok(!EnrollmentTicket.available(world,NAME,ID),"used is not available");
            ok(!EnrollmentTicket.consume(world,NAME,ID,STRICT),"repeat no action");
            Files.writeString(fresh,ID+"\n");rejects(()->EnrollmentTicket.available(world,NAME,ID),"both tickets present");
            rejects(()->EnrollmentTicket.consume(world,NAME,ID,STRICT),"no overwrite");ok(Files.exists(fresh)&&Files.exists(used),"both preserved on refusal");
            Files.delete(fresh);Files.delete(used);
            Files.createDirectory(fresh);rejects(()->EnrollmentTicket.available(world,NAME,ID),"directory not ticket");Files.delete(fresh);
            if(STRICT){
                Path wrong=dir.resolve("zumatest.new");Files.writeString(wrong,ID+"\n");rejects(()->EnrollmentTicket.available(world,NAME,ID),"case conflict");Files.delete(wrong);
                Path outside=world.resolve("outside");Files.writeString(outside,ID+"\n");Files.createSymbolicLink(fresh,outside);
                rejects(()->EnrollmentTicket.available(world,NAME,ID),"no symlink");Files.delete(fresh);
                Files.delete(dir);Path external=Files.createDirectory(world.resolve("external"));Files.createSymbolicLink(dir,external);
                rejects(()->EnrollmentTicket.available(world,NAME,ID),"no symlink directory");Files.delete(dir);
            }
            System.out.println("EnrollmentTicketProbe PASS: "+checks+" checks");
        }finally{try(var files=Files.walk(world)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
