package com.makar.utopia.crate;

import com.makar.utopia.Utopia;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
public final class PlayerDeathLoot {
    private PlayerDeathLoot() { }

    // Collect the drops after other mods have applied their equipment and keep rules.
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void collect(LivingDropsEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        event.getDrops().removeIf(drop -> drop.getItem().is(Utopia.TABLET.get()));
        if (player.isSpectator() || player.serverLevel().getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY)) return;

        ServerLevel level = player.serverLevel();
        var crate = Utopia.DEATH_CRATE.get().create(level);
        if (crate == null) {
            Utopia.LOGGER.error("Could not create death crate for {}; original drops retained", player.getUUID());
            return;
        }
        var loot = new ArrayList<ItemStack>();
        for (ItemEntity drop : event.getDrops()) if (!drop.getItem().isEmpty()) loot.add(drop.getItem().copy());
        String ownerName = player.getGameProfile().getName();
        var token = new ItemStack(Utopia.DOG_TAG.get());
        var tag = token.getOrCreateTag();
        tag.putUUID("Owner", player.getUUID());
        tag.putString("OwnerName", ownerName);
        tag.putUUID("Death", UUID.randomUUID());
        loot.add(token);
        crate.fill(ownerName, loot);
        position(crate, player);
        if (level.addFreshEntity(crate)) {
            event.getDrops().clear();
        } else {
            Utopia.LOGGER.error("Could not place death crate for {}; original drops retained", player.getUUID());
        }
    }

    private static void position(DeathCrateEntity crate, ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        double y = Mth.clamp(player.getY(), level.getMinBuildHeight() + 1, level.getMaxBuildHeight() - 1);
        Vec3 origin = new Vec3(player.getX(), y, player.getZ());
        for (int rise = 0; rise <= 3; rise++) {
            for (int distance = 0; distance <= 2; distance++) {
                for (int x = -distance; x <= distance; x++) {
                    for (int z = -distance; z <= distance; z++) {
                        if (Math.max(Math.abs(x), Math.abs(z)) != distance) continue;
                        var point = origin.add(x, rise, z);
                        if (!level.hasChunksAt(BlockPos.containing(point.x - 0.4375, point.y, point.z - 1),
                                BlockPos.containing(point.x + 0.4375, point.y, point.z + 1))) continue;
                        crate.setPos(point);
                        if (level.getWorldBorder().isWithinBounds(crate.getBoundingBox())
                                && !level.getBlockCollisions(crate, crate.getBoundingBox()).iterator().hasNext()
                                && !level.containsAnyLiquid(crate.getBoundingBox())) return;
                    }
                }
            }
        }
        crate.setPos(origin);
    }

    public static final class DogTag extends Item {
        public DogTag() { super(new Properties().stacksTo(1)); }

        @Override public Component getName(ItemStack stack) {
            var tag = stack.getTag();
            return tag != null && tag.contains("OwnerName", Tag.TAG_STRING)
                    ? Component.translatable("item.utopia.player_dog_tag.named", tag.getString("OwnerName"))
                    : super.getName(stack);
        }
    }
}
