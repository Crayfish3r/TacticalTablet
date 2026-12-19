package com.makar.utopia.boundary;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.fml.ModList;
import java.util.UUID;

/** Tactical NPC is compileOnly/optional in mods.toml. Do not resolve its classes without the mod. */
final class NewPlayerNpcCompat {
    private NewPlayerNpcCompat() {}
    static boolean isNpc(Entity entity) {
        return entity!=null && ModList.get().isLoaded("tacticalnpcai") && Loaded.isNpc(entity);
    }
    static boolean owned(LivingEntity entity,UUID incident) {
        return isNpc(entity) && Loaded.owned(entity,incident);
    }
    private static final class Loaded {
        static boolean isNpc(Entity entity) {
            return entity instanceof dev.zuma.tacticalnpc.entity.TacticalNpcEntity;
        }
        static boolean owned(LivingEntity entity,UUID incident) {
            return dev.zuma.tacticalnpc.api.TacticalNpcWorldApi.isOwnedBy(entity,incident);
        }
    }
}
