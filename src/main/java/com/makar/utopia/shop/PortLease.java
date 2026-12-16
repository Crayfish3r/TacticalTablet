package com.makar.utopia.shop;

import java.util.UUID;

/** One physical store, including while its renter is offline. */
record PortLease(UUID id, long until, int spare, boolean bonus, boolean stocked, int taken,boolean bulk) {
    PortLease(UUID id,long until,int spare,boolean bonus,boolean stocked,int taken) {
        this(id,until,spare,bonus,stocked,taken,true);
    }
    int amount(int slot) { return !bulk?32:slot==(spare+1)%3?128:192; }
    static boolean extra(int reputation) { return ContractBook.level(reputation)>=2; }
    static boolean owes(boolean overdue,boolean returned) { return overdue || !returned; }
    boolean live(long now) { return until > now; }
    boolean fits(UUID key,long now) { return live(now) && id.equals(key); }
    PortLease open() { return new PortLease(id,until,spare,bonus,true,taken,bulk); }
    boolean available(int slot,long now) {
        return live(now) && stocked && slot>=0 && slot<3 && (slot!=spare || bonus) && (taken & (1<<slot))==0;
    }
    PortLease take(int slot,long now) {
        if (!available(slot,now)) throw new IllegalStateException("Unavailable port crate");
        return new PortLease(id,until,spare,bonus,true,taken | (1<<slot),bulk);
    }
    PortLease end() { return new PortLease(id,0,spare,bonus,false,7); }
}
