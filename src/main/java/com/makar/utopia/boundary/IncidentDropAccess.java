package com.makar.utopia.boundary;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.NewPlayerExperience;
import com.makar.utopia.tutorial.NewPlayerRules;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraftforge.event.entity.player.EntityItemPickupEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.util.UUID;

/** Origin belongs to the world entity, never the saleable ItemStack. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class IncidentDropAccess {
    private static final String ORIGIN="UtopiaIncidentDrop055";
    private IncidentDropAccess() {}
    static void mark(ItemEntity item,UUID incident) { item.getPersistentData().putUUID(ORIGIN,incident); }
    private static UUID origin(ItemEntity item) {
        var data=item.getPersistentData();
        return data.hasUUID(ORIGIN)?data.getUUID(ORIGIN):null;
    }
    public static boolean marked(ItemEntity item) { return item.getPersistentData().hasUUID(ORIGIN); }
    public static boolean mergeAllowed(ItemEntity first,ItemEntity second) {
        return NewPlayerRules.canMergeIncidentOrigins(origin(first),origin(second));
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void pickup(EntityItemPickupEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && marked(event.getItem())
                && CityBoundaries.isLesetsk(p.serverLevel()) && !NewPlayerExperience.canStart(p)) {
            event.setCanceled(true);
            NewPlayerExperience.hint(p,NewPlayerExperience.LOCKED);
        }
    }
}
