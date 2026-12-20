package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.nio.file.*;
import java.util.Comparator;

/** Tests the actual production startup guard on disposable filesystem fixtures. */
public final class PlayerWalletIntegrationProbe {
    private static int assertions;
    private static void ok(boolean value,String what){assertions++;if(!value)throw new AssertionError(what);}
    private static void blocked(Path w)throws Exception{
        try{LegacyWalletGuard.requireLegacyWorld(w);}catch(IOException expected){assertions++;return;}
        throw new AssertionError("Expected startup refusal");
    }
    public static void main(String[] args)throws Exception{
        Path w=Files.createTempDirectory("utopia-061-guard-");
        try{
            LegacyWalletGuard.requireLegacyWorld(w);ok(Files.notExists(w.resolve("utopia")),"No directory created");
            Path root=Files.createDirectory(w.resolve("utopia"));LegacyWalletGuard.requireLegacyWorld(w);ok(Files.isDirectory(root),"Empty directory accepted");
            for(String name:new String[]{"players","transactions","backups","migration","audit","foundation.lock","unknown-marker"}){
                Path marker=root.resolve(name);Files.writeString(marker,"do not remove");blocked(w);ok(Files.readString(marker).equals("do not remove"),"Marker not changed");Files.delete(marker);
            }
            Path profiles=Files.createDirectory(root.resolve("players"));blocked(w);ok(Files.isDirectory(profiles),"Empty profile directory still blocks");Files.delete(profiles);Files.delete(root);
            Files.writeString(root,"not a directory");blocked(w);ok(Files.readString(root).equals("not a directory"),"Invalid root preserved");Files.delete(root);
            if(!System.getProperty("os.name").startsWith("Windows")){
                Files.createSymbolicLink(root,w.resolve("missing"));blocked(w);ok(Files.isSymbolicLink(root),"Broken link preserved");Files.delete(root);
            }
            LegacyWalletGuard.requireLegacyWorld(w);ok(Files.notExists(root),"Legacy start again");
        }finally{try(var files=Files.walk(w)){for(Path p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("PlayerWalletIntegrationProbe PASS: "+assertions+" assertions (startup gate)");
    }
}
