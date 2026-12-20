package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Operates ONLY on unpublished full-world staging copies made by activate_world.py. */
public final class ActivationTool {
    private static void require(boolean b,String why)throws IOException{if(!b)throw new IOException(why);}
    private static void verify(Path world)throws IOException{
        var m=ActivationManifest.read(world);try(var c=new TransactionCoordinator(world,m.durability(),false)){
            require(c.usableOnOwnerThread(),"Pending WAL: recover with matching server on a copy first");
            var admitted=m.validate(c);for(var e:admitted.entrySet()){
                var p=c.load(new Nickname(e.getValue()));Path v=world.resolve("playerdata").resolve(e.getKey()+".dat");
                if(Files.notExists(v,LinkOption.NOFOLLOW_LINKS)){
                    require(Files.notExists(v.resolveSibling(v.getFileName()+"_old"),LinkOption.NOFOLLOW_LINKS)&&ActivationManifest.freshEnrollment(world,p,e.getKey()),"Missing inventory baseline: "+e.getValue());continue;
                }
                byte[] image=c.vanillaImage(e.getKey());InventoryReceipt.read(image,e.getKey());
                var root=InventoryReceipt.compressed(image);var forge=TypedNbt.get(root,"ForgeData");if(forge==null)continue;
                for(String k:PlayerProfile.BOUNDARY_KEYS)require(TypedNbt.get(forge,k)==null,"Legacy boundary remains: "+e.getValue());
                var persisted=TypedNbt.get(forge,"PlayerPersisted");if(persisted!=null)for(String k:List.of("UtopiaWalletCents","UtopiaContracts","UtopiaMarketTxn"))require(TypedNbt.get(persisted,k)==null,"Legacy wallet remains: "+e.getValue());
            }
            require(c.pendingAdminAudit().isEmpty(),"Unresolved admin audit; recover first");
            System.out.println("Named activation structural validation: "+admitted.size()+" profiles; NOT Forge acceptance");
        }
    }
    private static void enroll(Path world,Path mapping,long cents)throws IOException{
        require(cents>=0,"Negative starting balance");verify(world);
        var m=ActivationManifest.read(world);var extra=VerifiedIdentities.readTsv(mapping);var additions=new ArrayList<VerifiedIdentities.Binding>();
        for(String key:extra.keys()){
            var b=extra.byName(new Nickname(key));require(!m.identities().keys().contains(key),"Already registered nickname: "+key);
            boolean known=true;try{m.identities().byId(b.vanillaId());}catch(IOException ex){known=false;}require(!known,"Existing technical locator");
            var v=world.resolve("playerdata").resolve(b.vanillaId()+".dat");require(Files.notExists(v,LinkOption.NOFOLLOW_LINKS)&&Files.notExists(v.resolveSibling(v.getFileName()+"_old"),LinkOption.NOFOLLOW_LINKS),"Existing playerdata; not a new account");additions.add(b);
        }
        Path root=world.resolve("utopia"), tickets=root.resolve("enrollments");
        if(Files.notExists(tickets,LinkOption.NOFOLLOW_LINKS))Files.createDirectory(tickets);
        require(Files.isDirectory(tickets,LinkOption.NOFOLLOW_LINKS)&&tickets.toRealPath().equals(tickets),"Unsafe enrollment directory");
        try(var store=new PlayerDataStore(world)){
            for(var b:additions){
                var ticket=tickets.resolve(b.nickname().spelling()+".new");
                try(var entries=Files.newDirectoryStream(tickets)){for(var p:entries)require(!p.getFileName().toString().equalsIgnoreCase(ticket.getFileName().toString()),"Prior enrollment exists");}
                Files.writeString(ticket,b.vanillaId()+"\n",StandardCharsets.US_ASCII,StandardOpenOption.CREATE_NEW);
                var p=new PlayerProfile(b.nickname(),0,cents,TypedNbt.compound(Map.of()),null,TypedNbt.compound(Map.of("utopiaPendingHillSpawn",new TypedNbt.Tag(1,1L))));
                var r=store.create(p);require(r.directorySynced()||m.durability()==TransactionCoordinator.Durability.PROCESS_CRASH_ONLY,"Profile directory sync failed");
            }
        }
        var map=root.resolve(ActivationManifest.MAPPING);StringBuilder append=new StringBuilder("\n");for(var b:additions)append.append(b.vanillaId()).append('\t').append(b.nickname().spelling()).append('\t').append(b.evidence()).append('\n');
        Files.writeString(map,append,StandardCharsets.UTF_8,StandardOpenOption.APPEND);
        var fields=StrictJson.object(StrictJson.parse(PlayerDataStore.read(root.resolve(ActivationManifest.MARKER),4096)));fields.put("mappingSha256",PlayerDataStore.hash(PlayerDataStore.read(map,4*1024*1024)));Files.write(root.resolve(ActivationManifest.MARKER),StrictJson.encode(fields));
        verify(world);
    }
    public static void main(String[] args)throws Exception{
        if(args.length==2&&args[0].equals("verify")){verify(Path.of(args[1]).toRealPath());return;}
        if(args.length==4&&args[0].equals("enroll")){enroll(Path.of(args[1]).toRealPath(),Path.of(args[2]).toRealPath(),Long.parseLong(args[3]));return;}
        throw new IllegalArgumentException("verify STAGING_WORLD | enroll STAGING_WORLD NEW_MAPPING CENTS");
    }
}
