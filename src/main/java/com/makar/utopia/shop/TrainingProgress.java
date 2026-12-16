package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.compat.ParCoolCompat;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class TrainingProgress {
    static final String KEY="EdikTraining";

    private TrainingProgress() {}

    static boolean learned(CompoundTag journal,TrainingSkill skill) {
        return skill.learned(candidate->journal.getCompound(KEY).getBoolean(candidate.id()));
    }

    static void record(CompoundTag journal,TrainingSkill skill) {
        var skills=journal.getCompound(KEY);
        skills.putBoolean(skill.id(),true);
        journal.put(KEY,skills);
    }

    static boolean apply(ServerPlayer player) {
        var journal=PlayerWallet.journal(player);
        return ParCoolCompat.apply(player,skill->learned(journal,skill));
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) apply(player);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) apply(player);
    }
}
