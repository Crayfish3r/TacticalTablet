package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.UUID;

/** A one-shot permission to create the very first vanilla save. It is not authentication.
 * Single writer under the world's Foundation lock; never recreate a consumed ticket. */
public final class EnrollmentTicket {
    private EnrollmentTicket() {}
    private record Paths(Path fresh,Path used) {}
    private static Paths paths(Path world,String name) throws IOException {
        if(name==null||!name.matches("[A-Za-z0-9_]{3,16}"))throw new IOException("Invalid ticket nickname");
        Path root=world.resolve("utopia"), dir=root.resolve("enrollments");
        if(!Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS)||!root.toRealPath().equals(root.toAbsolutePath().normalize()))throw new IOException("Unsafe enrollment root");
        if(Files.notExists(dir,LinkOption.NOFOLLOW_LINKS))return null;
        if(!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS)||!dir.toRealPath().equals(dir.toAbsolutePath().normalize()))throw new IOException("Unsafe enrollment directory");
        Path fresh=dir.resolve(name+".new"),used=dir.resolve(name+".used");
        try(var entries=Files.newDirectoryStream(dir)){
            for(Path p:entries){String file=p.getFileName().toString();
                if(file.equalsIgnoreCase(fresh.getFileName().toString())&&!file.equals(fresh.getFileName().toString())||
                   file.equalsIgnoreCase(used.getFileName().toString())&&!file.equals(used.getFileName().toString()))throw new IOException("Enrollment ticket case collision");
            }
        }
        return new Paths(fresh,used);
    }
    private static boolean present(Path p,UUID id)throws IOException{
        if(Files.notExists(p,LinkOption.NOFOLLOW_LINKS))return false;
        if(!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)||Files.size(p)!=37)throw new IOException("Invalid enrollment ticket: "+p.getFileName());
        try(var in=Files.newInputStream(p,LinkOption.NOFOLLOW_LINKS)){
            if(!new String(in.readNBytes(38),StandardCharsets.US_ASCII).equals(id.toString()+"\n"))throw new IOException("Enrollment locator mismatch");
        }
        return true;
    }
    public static boolean available(Path world,String name,UUID id)throws IOException{
        var paths=paths(world,name);if(paths==null)return false;
        boolean fresh=present(paths.fresh,id),used=present(paths.used,id);
        if(fresh&&used)throw new IOException("Conflicting enrollment tickets");return fresh;
    }
    /** Burn before creation. If power/process fails before the baseline is published, stop and
     * restore the pre-enrollment copy rather than silently granting a second empty inventory. */
    public static boolean consume(Path world,String name,UUID id,boolean strict)throws IOException{
        if(!available(world,name,id))return false;
        var p=paths(world,name);
        if(!Files.notExists(p.used,LinkOption.NOFOLLOW_LINKS))throw new IOException("Enrollment already consumed");
        Files.move(p.fresh,p.used,StandardCopyOption.ATOMIC_MOVE);
        try(var f=FileChannel.open(p.used.getParent(),StandardOpenOption.READ)){f.force(true);}
        catch(IOException|RuntimeException ex){if(strict)throw new IOException("Cannot force consumed enrollment directory",ex);}
        return true;
    }
}
