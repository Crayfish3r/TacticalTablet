package com.makar.utopia.shop;

import net.minecraft.nbt.CompoundTag;

import java.nio.file.Files;
import java.nio.file.Path;

import static com.makar.utopia.shop.ContractBook.*;

public final class QuestScheduleProbe {
    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        Contracts.book=ContractBook.parse(Files.readString(Path.of("src/main/resources/defaults/utopia/contracts.json"))).withPartners();
        for (var alias:java.util.List.of(DocRules.KEY,PortStore.KEY,Pressure.KEY,ContractAttempt.KEY)) {
            var legacy=new CompoundTag();
            var token=java.util.UUID.randomUUID();
            legacy.putUUID(alias,token);
            check(ContractAttempt.ensure(legacy).equals(token) && ContractAttempt.ensure(legacy).equals(token)
                    && ContractAttempt.matches(legacy,token) && !ContractAttempt.matches(legacy,java.util.UUID.randomUUID()),
                    "stable attempt "+alias);
        }
        for (var outcome:ContractOutcome.values()) {
            var next=new CompoundTag();
            var jobs=new CompoundTag();
            jobs.put("quiet",new CompoundTag());
            next.put("active",jobs);
            next.putString("track","quiet");
            next.putInt("completedCount",4);
            outcome.apply(next,"quiet",12345678);
            boolean delivered=outcome==ContractOutcome.DELIVERY || outcome==ContractOutcome.POOR_REPORT;
            boolean counted=delivered || outcome==ContractOutcome.SUCCESS;
            boolean kept=outcome==ContractOutcome.ALTERNATIVE || outcome==ContractOutcome.BETRAYAL;
            check(jobs.isEmpty() && !next.contains("track") && next.contains("done_quiet")== (counted || kept)
                    && next.getBoolean("kept_quiet")==kept && ContractOutcome.completed(next)==(counted?5:4)
                    && outcome.restocks==delivered && outcome.advancesStory==(counted && outcome!=ContractOutcome.POOR_REPORT),
                    "independent effects "+outcome);
        }
        long period=165_000L;
        long now=rotationEnd(period)-MINUTE;
        var journal=new CompoundTag();
        var active=new CompoundTag();
        var oldRun=new CompoundTag();
        oldRun.putInt("step",1);
        oldRun.putLong("day",day(now));
        active.put("stocks",oldRun);
        var express=new CompoundTag();
        express.putLong("until",now+MINUTE);
        active.put("express",express);
        active.put("signal_hill",new CompoundTag());
        journal.put("active",active);
        journal.putLong("done_first",day(now));
        journal.putInt("rep_HILL",10);
        journal.putString(Delivery.KEY,"RETURN");
        var trust=new CompoundTag();
        trust.putString("accepted","trust_stamp");
        journal.put(TrustStory.KEY,trust);

        Contracts.migrateSchedule(journal,now);
        long until=oldRun.getLong("until");
        check(until==now+35*MINUTE && oldRun.getInt("step")==1,"old progress receives full time");
        check(journal.getCompound("questRunsBefore045").getCompound("stocks").getLong("until")==0,"old run backup");
        check(express.getLong("until")==now+MINUTE,"existing cutoff retained");
        check(journal.getLong(Delivery.UNTIL)==now+30*MINUTE,"training timer");
        check(journal.getCompound(TrustStory.KEY).getLong(TrustStory.UNTIL)==now+30*MINUTE,"trust timer");
        var migrated=journal.copy();
        Contracts.migrateSchedule(journal,now+MINUTE);
        check(journal.equals(migrated),"idempotent migration");

        check(Contracts.completed(journal,Contracts.book.find("first"),period),"legacy completed offer not replayed");
        check(!Contracts.completed(journal,Contracts.book.find("first"),period+1),"new rotation restores offer eligibility");
        check(!Contracts.expired(Contracts.book.find("stocks"),oldRun,rotationEnd(period)),"active contract survives rotation");
        check(Contracts.expired(Contracts.book.find("stocks"),oldRun,until),"expiration boundary");

        check(FieldWork.busy(active) && FieldWork.contractCount(active)==3,"full personal board with a personal frequency");
        var event=new CompoundTag();
        event.putLong("event",now/FieldWork.HOUR);
        active.put(FieldWork.EVENT,event);
        check(FieldWork.busy(active) && FieldWork.contractCount(active)==3,"shared event uses no personal slot");
        active.remove("signal_hill");
        var radio=new CompoundTag();
        var offer=ContractAttempt.ensure(radio);
        radio.putString("phase","CALL");
        journal.put(RefugeeQuest.KEY,radio);
        check(ContractMechanics.personalSlots(journal)==2,"radio invitation takes no slot");
        radio.putString("phase","SEARCH");
        check(ContractMechanics.personalSlots(journal)==3 && ContractAttempt.matches(RefugeeQuest.run(journal),offer),
                "accepted personal radio quest takes a slot independently of broadcast");
        ContractMechanics.toggleTracking(journal,RefugeeQuest.ID);
        check(journal.getString("track").equals(RefugeeQuest.ID),"track radio");
        ContractMechanics.toggleTracking(journal,RefugeeQuest.ID);
        radio.putString("phase","DONE");
        check(!journal.contains("track") && ContractMechanics.personalSlots(journal)==2,"radio completion releases slot");
        check(!FieldWork.busy(active),"shared event does not block a personal frequency");
        Contracts.recordCompletion(journal,FieldWork.EVENT,event,now);
        var first=journal.getLong("done_"+FieldWork.EVENT);
        event.putLong("event",first+1);
        Contracts.recordCompletion(journal,FieldWork.EVENT,event,now+FieldWork.HOUR);
        check(journal.getLong("done_"+FieldWork.EVENT)==first+1,"consecutive event payouts get unique completion IDs");

        var oldScan=new CompoundTag();
        oldScan.putString("job",FieldWork.EVENT);
        journal.put("radioScan",oldScan);
        String personalKey=FieldWork.scanKey(journal,false);
        journal.put(personalKey,new CompoundTag());
        check(!FieldWork.scanKey(journal,true).equals(personalKey),"independent scans");
        journal.remove(FieldWork.scanKey(journal,true));
        check(journal.contains(FieldWork.scanKey(journal,false)),"clearing legacy broadcast preserves personal scan");

        check(Contracts.penalty(journal,Shop.Station.HILL,Contracts.CANCEL_REPUTATION).contains("−2"),"cancel reputation");
        Contracts.penalty(journal,Shop.Station.HILL,5);
        check(journal.getInt("rep_HILL")==3 && journal.getInt("rep_MARKET")==0,"expiration affects only the owner");
        Contracts.penalty(journal,Shop.Station.HILL,5);
        check(journal.getInt("rep_HILL")==0,"reputation floor");
        Delivery.restart(journal);
        check(Delivery.stage(journal)==DeliveryRules.Stage.OFFER && journal.getBoolean("trainingFound")
                && !journal.contains(Delivery.UNTIL),"training can retry without duplicating a find");
        TrustStory.restart(journal,TrustStory.ALL.get(0));
        check(TrustStory.state(journal).phase()==TrustStory.Phase.OFFER,"trust quest can retry");
        System.out.println("QUEST_SCHEDULE_PROBE PASSED");
    }
}
