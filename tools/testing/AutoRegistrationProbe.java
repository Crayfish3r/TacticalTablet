package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Real detached coordinator and registry, synthetic world. No launcher or Forge claims. */
public final class AutoRegistrationProbe {
    private static final UUID ID=UUID.fromString("40000000-0000-4000-8000-000000000001"),OTHER=UUID.fromString("40000000-0000-4000-8000-000000000002");
    private static final Nickname NAME=new Nickname("NewPlayer");
    private static final TransactionCoordinator.Durability MODE=System.getProperty("os.name").startsWith("Windows")?TransactionCoordinator.Durability.PROCESS_CRASH_ONLY:TransactionCoordinator.Durability.REQUIRE_DIRECTORY_FORCE;
    private static int checks;
    @FunctionalInterface interface Action{void run()throws Exception;}
    private static void ok(boolean b,String why){checks++;if(!b)throw new AssertionError(why);}
    private static void reject(Action a,String why)throws Exception{try{a.run();}catch(IOException ex){checks++;return;}throw new AssertionError("Expected rejection: "+why);}
    private static Path fixture(Path root)throws Exception{
        Path world=root.resolve("world"),mapping=root.resolve("map.tsv");FinalStabilityProbe.fixture(world,mapping);
        FreshWorldTool.main(new String[]{world.toString(),mapping.toString(),"1000",MODE.name()});return world;
    }
    private static void rm(Path root)throws IOException{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    private static void clean(Path world)throws Exception{
        var base=ActivationManifest.readBase(world).identities();var original=Files.readAllBytes(world.resolve("utopia/identities.tsv"));
        try(var c=new TransactionCoordinator(world,MODE,false)){
            c.recover();var ids=c.recoverRegistrations(base);
            ok(AutoRegistration.classify(ids,ID,NAME.spelling())==AutoRegistration.Verdict.NEW,"unknown identity");
            ok(AutoRegistration.classify(ids,null,NAME.spelling())==AutoRegistration.Verdict.CONFLICT,"null locator");
            ok(AutoRegistration.classify(ids,NamedOwnership.TEST_UUID,NAME.spelling())==AutoRegistration.Verdict.CONFLICT,"synthetic locator");
            ok(AutoRegistration.classify(ids,ID,"CON")==AutoRegistration.Verdict.CONFLICT,"reserved nickname");
            ok(AutoRegistration.classify(ids,ID,"../bad")==AutoRegistration.Verdict.CONFLICT,"unsafe nickname");
            ok(AutoRegistration.classify(ids,ID,"zumatest")==AutoRegistration.Verdict.CONFLICT,"base case collision");
            Path old=world.resolve("playerdata/"+OTHER+".dat_old");Files.writeString(old,"evidence");
            reject(()->c.register(ids,OTHER,"OtherPlayer",1000),"legacy fallback exists");ok(c.usableOnOwnerThread(),"preflight rejection not poison");Files.delete(old);
            Path stats=Files.createDirectory(world.resolve("stats")).resolve(OTHER+".json");Files.writeString(stats,"{}");reject(()->c.register(ids,OTHER,"OtherPlayer",1000),"prior stats");Files.delete(stats);
            Path backup=Files.createDirectory(world.resolve("utopia/backups/OtherPlayer"));reject(()->c.register(ids,OTHER,"OtherPlayer",1000),"backup evidence");Files.delete(backup);
            var next=c.register(ids,ID,NAME.spelling(),1234);ok(c.usableOnOwnerThread(),"registration idle after publication");
            ok(AutoRegistration.classify(next,ID,NAME.spelling())==AutoRegistration.Verdict.EXISTING,"registered");
            ok(AutoRegistration.classify(next,OTHER,NAME.spelling())==AutoRegistration.Verdict.CONFLICT,"same nickname different locator");
            ok(AutoRegistration.classify(next,ID,"OtherPlayer")==AutoRegistration.Verdict.CONFLICT,"same locator different nickname");
            ok(AutoRegistration.classify(next,ID,"newplayer")==AutoRegistration.Verdict.CONFLICT,"spelling conflict");
            reject(()->c.register(next,ID,NAME.spelling(),9999),"duplicate registration");
            var p=c.load(NAME);ok(p.revision()==0&&p.balanceCents()==1234&&p.marketReceipt()==null,"configured cents and revision");
            ActivationManifest.requireBaseline(world,p,ID);checks++;
            ok(Arrays.equals(original,Files.readAllBytes(world.resolve("utopia/identities.tsv"))),"base identity export unchanged");
            ok(EnrollmentTicket.consume(world,NAME.spelling(),ID,MODE==TransactionCoordinator.Durability.REQUIRE_DIRECTORY_FORCE),"one-time baseline ticket");
            reject(()->ActivationManifest.requireBaseline(world,p,ID),"consumed ticket cannot create replacement inventory");
            ok(c.load(NAME).balanceCents()==1234,"no reset");
        }
        var manifest=ActivationManifest.read(world);ok(manifest.identities().byId(ID).nickname().equals(NAME),"effective identity survives restart");
        try(var c=new TransactionCoordinator(world,MODE,false)){c.recover();ok(manifest.validate(c).size()==2,"world validates with dynamic identities");}
        Path file=world.resolve("utopia/players/"+NAME.fileName());byte[] saved=Files.readAllBytes(file);Files.delete(file);
        reject(()->ActivationManifest.read(world),"missing registered JSON blocks rather than recreates");ok(Files.notExists(file),"no recreated profile");Files.write(file,saved);
    }
    private static void interrupted(Path world,int phase)throws Exception{
        var base=ActivationManifest.readBase(world).identities();Path pending=world.resolve("utopia/registrations/newplayer.pending"),ticket=world.resolve("utopia/enrollments/NewPlayer.new");
        try(var c=new TransactionCoordinator(world,MODE,false,(point,path)->{
            if(phase==0&&path.equals(pending)&&point==TransactionCoordinator.Point.BEFORE_MOVE||phase==1&&path.equals(pending)&&point==TransactionCoordinator.Point.AFTER_MOVE||phase>=2&&path.equals(ticket)&&point==(phase==2?TransactionCoordinator.Point.BEFORE_MOVE:TransactionCoordinator.Point.AFTER_MOVE))throw new IOException("injected registration fault");
        })){
            c.recover();var ids=c.recoverRegistrations(base);reject(()->c.register(ids,ID,NAME.spelling(),777),"registration interrupted");ok(!c.usableOnOwnerThread(),"blocked live writer");reject(()->c.load(NAME),"blocked read");
        }
        if(phase==4){Path p=world.resolve("utopia/players/"+NAME.fileName());Files.writeString(p,"corrupt");try(var c=new TransactionCoordinator(world,MODE,false)){c.recover();reject(()->c.recoverRegistrations(base),"pending profile differs");ok(Files.readString(p).equals("corrupt"),"do not overwrite conflict");}return;}
        if(phase>0)reject(()->ActivationManifest.read(world),"offline verify rejects pending");
        try(var c=new TransactionCoordinator(world,MODE,false)){
            c.recover();var recovered=c.recoverRegistrations(base);
            ok(AutoRegistration.classify(recovered,ID,NAME.spelling())==(phase==0?AutoRegistration.Verdict.NEW:AutoRegistration.Verdict.EXISTING),"recovery selects reservation boundary");
            if(phase>0){var p=c.load(NAME);ok(p.revision()==0&&p.balanceCents()==777,"exact original enrollment balance");ActivationManifest.requireBaseline(world,p,ID);checks++;}
            ok(Files.notExists(pending),"no pending after recovery");
            var repeat=c.recoverRegistrations(base);ok(repeat.keys().equals(recovered.keys()),"idempotent recovery");
        }
    }
    private static void emptyBase(Path root)throws Exception{
        Path world=root.resolve("world"),mapping=root.resolve("map.tsv");FinalStabilityProbe.fixture(world,mapping);Files.write(mapping,new byte[0]);
        reject(()->VerifiedIdentities.readTsv(mapping),"legacy migration still requires mapping");
        FreshWorldTool.main(new String[]{world.toString(),mapping.toString(),"1000",MODE.name()});
        var base=ActivationManifest.readBase(world).identities();ok(base.keys().isEmpty(),"clean empty base allowed");
        try(var c=new TransactionCoordinator(world,MODE,false)){
            c.recover();var ids=c.recoverRegistrations(base);ok(c.allProfiles().isEmpty(),"empty world has no pre-enrolled profile");
            c.register(ids,ID,NAME.spelling(),1000);ok(c.load(NAME).balanceCents()==1000,"first automatic registration");
        }
        ok(ActivationManifest.read(world).identities().byId(ID).nickname().equals(NAME),"empty base reload");
    }
    public static void main(String[] args)throws Exception{
        for(int i=-1;i<5;i++){Path root=Files.createTempDirectory("utopia0641-").toRealPath();try{var w=fixture(root);if(i<0)clean(w);else interrupted(w,i);}finally{rm(root);}}
        Path empty=Files.createTempDirectory("utopia0641-empty-").toRealPath();try{emptyBase(empty);}finally{rm(empty);}
        System.out.println("AutoRegistrationProbe PASS: "+checks+" checks (detached, not Forge)");
    }
}
