package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Server-side provisioning under the existing Foundation lock. Authentication is external.
 * An immutable pending record reserves BOTH identifiers before creating anything. A completed
 * record never authorizes recreation. Recovery is restricted to the exact unused initial state. */
public final class AutoRegistration {
    private AutoRegistration() {}
    public enum Verdict { NEW, EXISTING, CONFLICT }
    public static Verdict classify(VerifiedIdentities ids,UUID id,String spelling) {
        if(ids==null||id==null||id.equals(new UUID(0,0))||id.equals(NamedOwnership.TEST_UUID))return Verdict.CONFLICT;
        Nickname name;try{name=new Nickname(spelling);}catch(IllegalArgumentException ex){return Verdict.CONFLICT;}
        VerifiedIdentities.Binding a=null,b=null;
        try{a=ids.byId(id);}catch(IOException ignored){}
        try{b=ids.byName(name);}catch(IOException ignored){}
        if(a==null&&b==null)return Verdict.NEW;
        return a!=null&&a.equals(b)&&a.nickname().equals(name)?Verdict.EXISTING:Verdict.CONFLICT;
    }
    record Intent(VerifiedIdentities.Binding binding,long cents) {
        PlayerProfile initial() {return new PlayerProfile(binding.nickname(),0,cents,TypedNbt.compound(Map.of()),null,TypedNbt.compound(Map.of("utopiaPendingHillSpawn",new TypedNbt.Tag(1,1L))));}
        byte[] encode()throws IOException{return StrictJson.encode(Map.of("schema",1,"uuid",binding.vanillaId().toString(),"nickname",binding.nickname().spelling(),"startingCents",cents));}
    }
    @FunctionalInterface interface Writer {void write(Path path,byte[] image,boolean replace)throws IOException;}
    @FunctionalInterface interface Force {void force(Path directory)throws IOException;}
    private static void require(boolean valid,String why)throws IOException{if(!valid)throw new IOException(why);}
    private static void dir(Path p)throws IOException{require(Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS)&&p.toRealPath().equals(p.toAbsolutePath().normalize()),"Unsafe directory: "+p);}
    private static Path root(Path world){return world.resolve("utopia/registrations");}
    private static boolean absent(Path p){return Files.notExists(p,LinkOption.NOFOLLOW_LINKS);}
    private static Intent decode(Path file)throws IOException{
        var m=StrictJson.object(StrictJson.parse(PlayerDataStore.read(file,4096)));StrictJson.keys(m,"schema","uuid","nickname","startingCents");
        require(StrictJson.integer(m.get("schema"))==1,"Unknown registration schema");
        try{var b=new VerifiedIdentities.Binding(PlayerProfile.canonicalUuid(StrictJson.string(m.get("uuid"))),new Nickname(StrictJson.string(m.get("nickname"))),"authenticated-server-login");long cents=StrictJson.integer(m.get("startingCents"));require(cents>=0,"Negative registration balance");return new Intent(b,cents);}catch(IllegalArgumentException ex){throw new IOException("Invalid registration record",ex);}
    }
    private static List<Intent> readRecords(Path world,String suffix,boolean allowPending)throws IOException{
        Path d=root(world);if(absent(d))return List.of();dir(d);var out=new ArrayList<Intent>();int count=0;
        try(var stream=Files.newDirectoryStream(d)){for(Path p:stream){require(++count<=200000,"Registration directory limit");String file=p.getFileName().toString();
            require(file.endsWith(".json")||allowPending&&file.endsWith(".pending"),"Unexpected or incomplete registration: "+file);
            if(!file.endsWith(suffix))continue;var i=decode(p);require(file.equals(i.binding.nickname().key()+suffix),"Registration filename mismatch: "+file);out.add(i);}}
        return List.copyOf(out);
    }
    private static VerifiedIdentities extend(VerifiedIdentities ids,Collection<Intent> additions)throws IOException{
        var bindings=new ArrayList<VerifiedIdentities.Binding>();for(String k:ids.keys())bindings.add(ids.byName(new Nickname(k)));for(var i:additions)bindings.add(i.binding);return new VerifiedIdentities(bindings);
    }
    private static Path exact(Path directory,String name)throws IOException{
        dir(directory);Path found=null;try(var stream=Files.newDirectoryStream(directory)){for(Path p:stream)if(p.getFileName().toString().equalsIgnoreCase(name)){require(found==null&&p.getFileName().toString().equals(name),"Case conflict: "+p);found=p;}}return found;
    }
    private static void noVanilla(Path world,UUID id)throws IOException{
        boolean historical=FreshNamedWorld.allowsHistoricalStats(world,id);
        for(String sub:List.of("playerdata","stats","advancements")){
            Path d=world.resolve(sub);if(absent(d)){require(!sub.equals("playerdata"),"Missing playerdata directory");continue;}dir(d);
            for(String suffix:sub.equals("playerdata")?List.of(".dat",".dat_old"):List.of(".json")){
                Path existing=exact(d,id+suffix);
                require(existing==null||(!sub.equals("playerdata")&&historical&&Files.isRegularFile(existing,LinkOption.NOFOLLOW_LINKS)),"Existing vanilla evidence for "+id);
            }
        }
    }
    private static Path profile(Path world,Intent i)throws IOException{return exact(world.resolve("utopia/players"),i.binding.nickname().fileName());}
    private static void noPrior(Path world,Intent i)throws IOException{
        noVanilla(world,i.binding.vanillaId());String name=i.binding.nickname().spelling();
        require(exact(world.resolve("utopia/backups"),name)==null,"Prior profile backup exists: "+name);
        Path tickets=world.resolve("utopia/enrollments");if(!absent(tickets))require(exact(tickets,name+".used")==null,"Consumed enrollment exists: "+name);
    }
    private static Path ticket(Path world,Intent i)throws IOException{
        Path d=world.resolve("utopia/enrollments");return absent(d)?null:exact(d,i.binding.nickname().spelling()+".new");
    }
    /** Committed registry is an extension of the operator-approved base, never a replacement. */
    public static VerifiedIdentities read(Path world,VerifiedIdentities base)throws IOException{
        var done=readRecords(world,".json",false);for(var i:done){Path p=profile(world,i);require(p!=null,"Registered profile missing: "+i.binding.nickname().spelling());require(PlayerProfile.decode(PlayerDataStore.read(p,StrictJson.LIMIT)).username().equals(i.binding.nickname()),"Registered profile identity mismatch");}
        return extend(base,done);
    }
    static Intent plan(Path world,VerifiedIdentities ids,UUID id,String name,long cents)throws IOException{
        require(cents>=0&&classify(ids,id,name)==Verdict.NEW,"Registration identity conflict");var i=new Intent(new VerifiedIdentities.Binding(id,new Nickname(name),"authenticated-server-login"),cents);
        noPrior(world,i);require(profile(world,i)==null&&ticket(world,i)==null,"Existing profile or enrollment evidence");
        Path d=root(world);if(!absent(d)){require(exact(d,i.binding.nickname().key()+".json")==null&&exact(d,i.binding.nickname().key()+".pending")==null,"Registration already reserved");}
        return i;
    }
    private static void ensureDirectory(Path d,Force force)throws IOException{if(absent(d)){Files.createDirectory(d);force.force(d.getParent());}dir(d);}
    private static void finish(Path world,Intent i,PlayerDataStore store,TransactionCoordinator.Durability mode,Writer writer,Force force)throws IOException{
        noPrior(world,i);var initial=i.initial();Path existing=profile(world,i);
        if(existing==null){var result=store.create(initial);require(result.directorySynced()||mode==TransactionCoordinator.Durability.PROCESS_CRASH_ONLY,"Profile directory sync failed");}
        else require(PlayerProfile.decode(PlayerDataStore.read(existing,StrictJson.LIMIT)).equals(initial),"Pending registration profile differs from initial state");
        force.force(world.resolve("utopia/players"));
        Path tickets=world.resolve("utopia/enrollments");ensureDirectory(tickets,force);
        byte[] expected=(i.binding.vanillaId()+"\n").getBytes(StandardCharsets.US_ASCII);Path t=ticket(world,i);
        if(t==null)writer.write(tickets.resolve(i.binding.nickname().spelling()+".new"),expected,false);else require(Arrays.equals(expected,PlayerDataStore.read(t,64)),"Pending registration ticket differs");
        force.force(tickets);
        Path d=root(world),pending=d.resolve(i.binding.nickname().key()+".pending"),done=d.resolve(i.binding.nickname().key()+".json");
        require(absent(done)&&decode(pending).equals(i),"Registration generation conflict");
        Files.move(pending,done,StandardCopyOption.ATOMIC_MOVE);force.force(d);
        store.unload(i.binding.nickname());
    }
    static VerifiedIdentities publish(Path world,VerifiedIdentities ids,Intent i,PlayerDataStore store,TransactionCoordinator.Durability mode,Writer writer,Force force)throws IOException{
        Path d=root(world);ensureDirectory(d,force);writer.write(d.resolve(i.binding.nickname().key()+".pending"),i.encode(),false);
        finish(world,i,store,mode,writer,force);return extend(ids,List.of(i));
    }
    static VerifiedIdentities recover(Path world,VerifiedIdentities base,PlayerDataStore store,TransactionCoordinator.Durability mode,Writer writer,Force force)throws IOException{
        var done=readRecords(world,".json",true);var pending=readRecords(world,".pending",true);var ids=extend(base,done);
        // Validate ALL reserved identities before any publication; same UUID or case-key cannot be claimed twice.
        extend(ids,pending);
        for(var i:pending){require(classify(ids,i.binding.vanillaId(),i.binding.nickname().spelling())==Verdict.NEW,"Pending identity collision");finish(world,i,store,mode,writer,force);ids=extend(ids,List.of(i));}
        return read(world,base);
    }
}
