package com.makar.utopia.shop;

import com.google.gson.Gson;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

public final class PortLeaseProbe {
    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        var book=ContractBook.parse(Files.readString(Path.of("src/main/resources/defaults/utopia/contracts.json"))).withPartners();
        check(book.find("first").step(0).count()==3 && book.find("first").duration()==15,"unchanged first");
        var job=book.find("junk");
        check(job.duration()==35 && job.step(0).count()==320 && job.dollars()==50 && job.reputation()==8,"port contract");
        var dir=Files.createTempDirectory(Path.of("build"),"port-test-");
        var file=dir.resolve("port-store.json");
        PortStore.load(file);
        var defaults=Files.readString(file);
        check(defaults.contains("[116,71,251]"),"correct door");
        var old=defaults.replace("[116,71,251]","[116,71,25]").replace("114,71,253","113,71,253");
        Files.writeString(file,old);
        PortStore.load(file);
        var fixed=Files.readString(file);
        check(fixed.contains("[116,71,251]") && fixed.contains("113,71,253"),"migrate door only");
        PortStore.load(file);
        check(Files.readString(file).equals(fixed) && Files.readString(dir.resolve("port-store.before-048.json")).equals(old),"idempotent backup");
        Files.writeString(file,old.replace("[116,71,25]","[120,71,255]"));
        PortStore.load(file);
        check(Files.readString(file).contains("[120,71,255]"),"custom door unchanged");
        check(!PortLease.extra(249) && PortLease.extra(250),"display level 3");
        check(!PortLease.owes(false,true) && PortLease.owes(false,false) && PortLease.owes(true,true)
                && PortLease.owes(true,false),"return and loss");
        var gson=new Gson();
        var legacy=gson.fromJson("{\"goods\":{},\"orders\":{},\"event\":2}",Market.Ledger.class);
        check(legacy.port()==null,"existing market");
        for (int spare=0;spare<3;spare++) for (boolean bonus:new boolean[]{false,true}) {
            var id=UUID.randomUUID();
            var lease=new PortLease(id,100,spare,bonus,false,0);
            check(!lease.available(0,1) && lease.fits(id,99) && !lease.fits(id,100)
                    && !lease.fits(UUID.randomUUID(),1),"key and deadline");
            lease=lease.open();
            check(lease.amount((spare+1)%3)+lease.amount((spare+2)%3)==320,"five stacks");
            int normal=0,rare=0;
            for (int i=0;i<3;i++) if (lease.available(i,10)) {
                if (i==spare) rare++; else normal++;
                lease=lease.take(i,10).open();
                var saved=legacy.withPort(lease).copy().award(3);
                lease=gson.fromJson(gson.toJson(saved),Market.Ledger.class).port();
                check(!lease.available(i,11),"reopen or restart refilled slot");
                try { lease.take(i,11); throw new AssertionError("duplicate claim"); }
                catch (IllegalStateException expected) { }
            }
            check(normal==2 && rare==(bonus?1:0) && !lease.end().fits(id,20),"crate count and close");
        }
        System.out.println("PORT_LEASE_PROBE PASSED");
    }
}
