package com.makar.utopia.survival;

import com.makar.utopia.Utopia;
import com.makar.utopia.crate.DeathCrateEntity;
import com.makar.utopia.shop.ShopTrader;
import com.makar.utopia.shop.DocumentItem;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Equipable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.event.entity.living.PotionColorCalculationEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import net.minecraftforge.registries.ForgeRegistries;

import java.lang.reflect.Field;

@Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
public final class PlayerRules {
    private PlayerRules() { }

    @SubscribeEvent
    public static void mine(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getAction()==PlayerInteractEvent.LeftClickBlock.Action.START
                && player.getMainHandItem().is(Utopia.CROWBAR.get())
                && event.getPos().closerToCenterThan(player.position(),6)
                && player.level().getBlockState(event.getPos()).is(Utopia.PINE.get())) {
            event.setCanceled(true);
            com.makar.utopia.crate.PineCrate.pry(player,event.getPos());
            return;
        }
        if (!event.getEntity().isCreative()) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void breakBlock(BlockEvent.BreakEvent event) {
        if (!event.getPlayer().isCreative()) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void place(BlockEvent.EntityPlaceEvent event) {
        if (event.getEntity() instanceof Player player && !player.isCreative()) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void trample(BlockEvent.FarmlandTrampleEvent event) {
        if (event.getEntity() instanceof Player player && !player.isCreative()) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void useBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getEntity().isCreative()) return;
        var state = event.getLevel().getBlockState(event.getPos());
        var block = state.getBlock();
        boolean allowed = block instanceof DoorBlock || block instanceof TrapDoorBlock
                || state.is(net.minecraft.world.level.block.Blocks.BARREL)
                && com.makar.utopia.shop.Pressure.barrel(event.getPos())
                && (event.getLevel().isClientSide || event.getLevel() instanceof net.minecraft.server.level.ServerLevel level
                    && com.makar.utopia.shop.Pressure.accessible(level))
                || block instanceof FenceGateBlock || block instanceof ButtonBlock
                || state.is(Utopia.PINE.get()) || state.is(Utopia.LIMITED.get())
                || ((state.is(Utopia.INDUSTRIAL_CRATE.get()) || state.is(Utopia.INCIDENT_CRATE.get())) && event.getItemStack().is(Utopia.CROWBAR.get()));
        event.setUseBlock(allowed ? Event.Result.ALLOW : Event.Result.DENY);
        event.setUseItem(Event.Result.DENY);
    }

    @SubscribeEvent
    public static void useItem(PlayerInteractEvent.RightClickItem event) {
        if (!event.getEntity().isCreative() && !intendedUse(event.getItemStack())) {
            event.setCancellationResult(InteractionResult.PASS);
            event.setCanceled(true);
        }
    }

    private static boolean intendedUse(ItemStack stack) {
        if (stack.isEdible() || stack.getItem() instanceof Equipable || stack.is(Utopia.TABLET.get())
                || stack.getItem() instanceof DocumentItem || stack.is(com.makar.utopia.shop.QuestItem.STASH_PACKAGE.item())
                || Supplies.canUse(stack)) return true;
        var id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return id != null && switch (id.getNamespace()) {
            case "tacz", "fracturepoint", "packengine", "moderndamage", "parcool" -> true;
            default -> false;
        };
    }

    @SubscribeEvent
    public static void interact(PlayerInteractEvent.EntityInteract event) {
        if (!event.getEntity().isCreative() && !allowsInteraction(event.getTarget())) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void interactAt(PlayerInteractEvent.EntityInteractSpecific event) {
        if (!event.getEntity().isCreative() && !allowsInteraction(event.getTarget())) event.setCanceled(true);
    }

    private static boolean allowsInteraction(Entity entity) {
        return entity instanceof ShopTrader || entity instanceof DeathCrateEntity;
    }

    @SubscribeEvent
    public static void attack(AttackEntityEvent event) {
        if (!event.getEntity().isCreative() && protectedEntity(event.getTarget())) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void projectile(ProjectileImpactEvent event) {
        if (event.getProjectile().getOwner() instanceof Player player && !player.isCreative()
                && event.getRayTraceResult() instanceof EntityHitResult hit
                && protectedEntity(hit.getEntity())) event.setImpactResult(ProjectileImpactEvent.ImpactResult.SKIP_ENTITY);
    }

    @SubscribeEvent
    public static void explosion(ExplosionEvent.Detonate event) {
        if (event.getExplosion().getIndirectSourceEntity() instanceof Player player && !player.isCreative()) {
            event.getAffectedBlocks().clear();
            event.getAffectedEntities().removeIf(PlayerRules::protectedEntity);
        }
    }

    private static boolean protectedEntity(Entity entity) {
        return !(entity instanceof LivingEntity) || entity instanceof ArmorStand || entity instanceof ShopTrader;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void hidePotionParticles(PotionColorCalculationEvent event) {
        if (event.getEntity() instanceof Player player && !player.isCreative()) {
            event.setColor(0);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void refreshPotionParticles(PlayerEvent.PlayerChangeGameModeEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.getActiveEffects().isEmpty()
                || (event.getCurrentGameMode() == GameType.CREATIVE) == (event.getNewGameMode() == GameType.CREATIVE)) return;
        try {
            // LivingEntity.effectsDirty tells vanilla to recalculate the effect color on the next tick.
            EffectState.DIRTY.setBoolean(player, true);
        } catch (IllegalAccessException exception) {
            throw new IllegalStateException("Cannot refresh player effect particle data", exception);
        }
    }

    private static final class EffectState {
        private static final Field DIRTY = ObfuscationReflectionHelper.findField(LivingEntity.class, "f_20948_");
    }
}
