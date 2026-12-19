package com.makar.utopia.shop;

import com.makar.utopia.tutorial.NewPlayerRules;
import com.makar.utopia.tutorial.NewPlayerRules.Status;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.util.FakePlayer;
import java.util.Map;
import java.util.UUID;

/** Server-owned onboarding policy. Read existing journal; do not initialize or write on a hit. */
public final class NewPlayerExperience {
    private NewPlayerExperience() {}
    static final String COMPLETION="npe05Completion";
    static final UUID NONE=new UUID(0,0);
    public static final String LOCKED="Дополнительные контракты и события доступны после обучения";
    public static final String PROTECTED="Защита новичка действует до завершения вступительной истории";

    static Status status(CompoundTag journal) {
        if (!journal.contains(Delivery.KEY,Tag.TAG_STRING)) return Status.UNKNOWN;
        final DeliveryRules.Stage stage;
        try { stage=Delivery.stage(journal); }
        catch (IllegalArgumentException ex) { return Status.UNKNOWN; }
        boolean newStory=journal.contains(StoryRework.KEY);
        if (newStory && !StoryRework.valid(journal)) return Status.UNKNOWN;
        // CACHE/CACHE_OFFER occur after the final choice, including the legacy FREE branch.
        boolean finished=stage==DeliveryRules.Stage.END || stage==DeliveryRules.Stage.CACHE
                || stage==DeliveryRules.Stage.CACHE_OFFER;
        return NewPlayerRules.status(true,newStory,StoryRework.phase(journal),finished);
    }
    static boolean training(CompoundTag journal) { return status(journal)==Status.TRAINING; }
    static boolean canStart(CompoundTag journal) { return status(journal)==Status.COMPLETE; }
    public static boolean canStart(ServerPlayer player) {
        return !(player instanceof FakePlayer) && Contracts.eligible(player) && PlayerWallet.ready(player)
                && canStart(PlayerWallet.journal(player));
    }
    public static boolean protectedPlayer(ServerPlayer player) {
        return !(player instanceof FakePlayer) && !player.isCreative() && Contracts.eligible(player)
                && PlayerWallet.ready(player) && training(PlayerWallet.journal(player));
    }
    // Existing server tick count, no separate scheduler/map or disk write for notifications.
    public static void hint(ServerPlayer player,String message) {
        // Runtime-only throttle, stored in the contract session; no persistence or world scan.
        Contracts.npeHint(player,message);
    }
    static void markCompletion(CompoundTag journal) {
        if (!canStart(journal)) throw new IllegalStateException("Onboarding not finished");
        journal.putUUID(COMPLETION,UUID.randomUUID());
    }
    static UUID completion(CompoundTag journal) {
        return canStart(journal) && journal.hasUUID(COMPLETION)?journal.getUUID(COMPLETION):NONE;
    }
    static boolean validCompletion(CompoundTag journal) {
        return !journal.contains(COMPLETION) || journal.hasUUID(COMPLETION) && !NONE.equals(completion(journal));
    }
    static void acknowledge(ServerPlayer p,UUID token) {
        if (!canStart(p) || p.isCreative() || NONE.equals(token)) return;
        var j=PlayerWallet.journal(p);
        if (!token.equals(completion(j))) { StoryRework.sync(p,true); return; }
        var next=j.copy(); next.remove(COMPLETION);
        // Cosmetic only: no inventory changes, balance change, rewards or progression.
        if (PlayerWallet.commit(p,Map.of(),PlayerWallet.balance(p),next)) StoryRework.sync(p,true);
    }
}
