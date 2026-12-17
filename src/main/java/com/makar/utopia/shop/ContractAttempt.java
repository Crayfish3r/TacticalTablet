package com.makar.utopia.shop;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.UUID;

/** Use the existing field-attempt key as the common run identity. Cargo tokens
 * are intentionally independent: replacing lost cargo must invalidate the old item. */
final class ContractAttempt {
    static final String KEY="fieldAttempt";
    private ContractAttempt() {}

    static UUID ensure(CompoundTag run) {
        if (run.hasUUID(KEY)) return run.getUUID(KEY);
        UUID id=null;
        for (String alias:List.of(DocRules.KEY,PortStore.KEY,Pressure.KEY)) {
            if (run.hasUUID(alias)) { id=run.getUUID(alias); break; }
        }
        if (id==null) id=UUID.randomUUID();
        run.putUUID(KEY,id);
        return id;
    }

    static boolean matches(CompoundTag run,UUID expected) {
        return expected!=null && run.hasUUID(KEY) && expected.equals(run.getUUID(KEY));
    }

    // Run after FieldWork.migrate: legacy radio scans depend on the absence of KEY.
    static boolean migrate(ServerPlayer player) {
        var current=PlayerWallet.journal(player);
        var active=current.getCompound("active");
        CompoundTag next=null;
        for (String id:active.getAllKeys()) {
            var run=active.getCompound(id);
            if (run.hasUUID(KEY)) continue;
            if (run.contains(KEY)) return false;
            if (next==null) next=current.copy();
            var backup=next.getCompound("attemptsBefore054");
            if (!backup.contains(id)) backup.put(id,run.copy());
            next.put("attemptsBefore054",backup);
            ensure(next.getCompound("active").getCompound(id));
        }
        return next==null || PlayerWallet.commit(player,java.util.Map.of(),PlayerWallet.balance(player),next);
    }
}
