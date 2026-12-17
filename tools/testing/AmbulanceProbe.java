package com.makar.utopia.shop;

import net.minecraft.nbt.CompoundTag;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static com.makar.utopia.shop.ContractBook.AMBULANCE;

public final class AmbulanceProbe {
    private static void check(boolean value,String label) {
        if (!value) throw new AssertionError(label);
    }

    public static void main(String[] args) throws Exception {
        var source=ContractBook.parse(Files.readString(Path.of("src/main/resources/defaults/utopia/contracts.json")));
        var book=source.withPartners();
        Contracts.book=book;
        var job=book.find(AMBULANCE);
        check(job.duration()==20 && job.dollars()==20 && job.reputation()==30 && job.trader().equals("MEDICAL")
                && QuestType.of(AMBULANCE)==QuestType.HARD,"personal job terms");
        check(book.find("express").equals(source.find("express")) && book.find("valuable").equals(source.find("valuable")),
                "old deliveries retained");
        var player=new UUID(1,2);
        for (int period=0;period<100;period++)
            check(source.rotation(player,period).equals(book.rotation(player,period)),"same daily offers");
        var time=1770000000000L;
        var j=new CompoundTag();
        j.putInt("rep_MEDICAL",99);
        check(!AmbulanceQuest.available(j,time),"rank threshold");
        j.putInt("rep_MEDICAL",100);
        check(AmbulanceQuest.available(j,time),"second rank");
        var refused=j.copy();
        check(AmbulanceQuest.decline(refused,time) && !AmbulanceQuest.decline(refused,time),"single refusal");
        check(refused.getInt("rep_MEDICAL")==70 && refused.getInt("rep_HILL")==15,"refusal consequences");
        refused.putInt("rep_MEDICAL",100);
        check(!AmbulanceQuest.available(refused,time+10799999L) && AmbulanceQuest.available(refused,time+10800000L),"cooldown");
        check(Contracts.accept(null,j,job,time),"create journal");
        var run=AmbulanceQuest.run(j);
        run.putUUID(DocRules.KEY,ContractAttempt.ensure(run));
        check(run.getLong("until")==time+1200000 && AMBULANCE.equals(j.getString("track"))
                && !AmbulanceQuest.available(j,time),"deadline and marker");
        var progress=new ContractBook.Progress(0,0);
        for (int index=0;index<4;index++) {
            check(!AmbulanceQuest.returning(j,time),"no early claim");
            check(job.advance(progress,ContractBook.Kind.OPEN,"*",1).equals(progress),"no generic crate bypass");
            progress=job.advance(progress,ContractBook.Kind.FIELD,"*",1);
            run.putInt("step",progress.step());
        }
        check(AmbulanceQuest.returning(j,time+1199999) && !AmbulanceQuest.returning(j,time+1200000),"deadline");
        var stale=j.copy();
        AmbulanceQuest.run(stale).putUUID(DocRules.KEY,UUID.randomUUID());
        check(!AmbulanceQuest.returning(stale,time),"mismatched token");
        for (var outcome:List.of(ContractOutcome.SUCCESS,ContractOutcome.EXPIRED,ContractOutcome.CANCELLED)) {
            var next=j.copy();
            outcome.apply(next,AMBULANCE,time);
            check(AmbulanceQuest.run(next).isEmpty() && !next.contains("track")
                    && !AmbulanceQuest.available(next,time+10799999L) && AmbulanceQuest.available(next,time+10800000L),
                    "cooldown "+outcome);
        }
        System.out.println("AMBULANCE_PROBE PASSED");
    }
}
