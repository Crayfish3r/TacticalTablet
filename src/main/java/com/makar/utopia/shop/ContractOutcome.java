package com.makar.utopia.shop;

import net.minecraft.nbt.CompoundTag;

/** Policy for an accepted board job. Payout and items are planned separately.
 * All existing regular hand-ins are deliveries, including work without a physical item. */
enum ContractOutcome {
    //                close   count  supply  trust
    SUCCESS          (true,   true,  false,  true),
    DELIVERY         (true,   true,  true,   true),
    // A sub-60% report historically counted and restocked but earned no trust.
    POOR_REPORT      (true,   true,  true,   false),
    BETRAYAL         (true,   false, false,  false),
    ALTERNATIVE      (true,   false, false,  false),
    FAILURE          (false,  false, false,  false),
    CANCELLED        (false,  false, false,  false),
    EXPIRED          (false,  false, false,  false);

    final boolean closesRotation,counts,restocks,advancesStory;

    ContractOutcome(boolean closesRotation,boolean counts,boolean restocks,boolean advancesStory) {
        this.closesRotation=closesRotation;
        this.counts=counts;
        this.restocks=restocks;
        this.advancesStory=advancesStory;
    }

    static int completed(CompoundTag journal) {
        if (journal.contains("completedCount")) return journal.getInt("completedCount");
        return (int)journal.getAllKeys().stream().filter(k->k.startsWith("done_")
                && !DeliveryRules.IDS.contains(k.substring(5)) && !journal.getBoolean("kept_"+k.substring(5))).count();
    }

    void apply(CompoundTag journal,String id,long now) {
        var run=journal.getCompound("active").getCompound(id);
        if (!journal.getCompound("active").contains(id)) throw new IllegalStateException("Inactive contract "+id);
        if (id.equals(ContractBook.AMBULANCE)) journal.putLong(AmbulanceQuest.NEXT,now+AmbulanceQuest.COOLDOWN);
        if (closesRotation) {
            int count=completed(journal);
            Contracts.recordCompletion(journal,id,run,now);
            if (counts) journal.remove("kept_"+id);
            else journal.putBoolean("kept_"+id,true);
            journal.putInt("completedCount",counts && count<Integer.MAX_VALUE?count+1:count);
        }
        PlayerStatistics.outcome(journal,this);
        if(counts&&id.equals(FieldWork.EVENT))PlayerStatistics.record(journal,com.makar.utopia.persistence.player.PlayerStatisticsData.Key.EVENTS,1);
        Contracts.remove(journal,id);
    }
}
