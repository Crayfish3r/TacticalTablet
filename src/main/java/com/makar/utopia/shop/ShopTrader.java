package com.makar.utopia.shop;

import com.makar.utopia.boundary.CityBoundaries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkHooks;

import java.util.Comparator;
import java.util.UUID;

public final class ShopTrader extends PathfinderMob {
    private static final String STATION = "UtopiaShopStation";
    private UUID station;
    private int ambientDelay = 160;
    private long openedOrder;

    public ShopTrader(EntityType<? extends ShopTrader> type, Level level) {
        super(type, level);
        setNoAi(true);
        setNoGravity(true);
        setPersistenceRequired();
    }

    void claim(UUID id) {
        station = id;
        setUUID(id);
    }

    boolean owns(UUID id) {
        return id.equals(station);
    }

    private boolean serves(Player player) {
        return level() instanceof ServerLevel world && CityBoundaries.isLesetsk(world) && owns(Shop.station(world))
                && isAlive() && player.isAlive() && !player.isSpectator() && player.level() == world
                && distanceToSqr(player) <= Shop.REACH * Shop.REACH;
    }

    boolean allows(ServerPlayer player) {
        return serves(player) && ((ServerLevel) level()).getEntity(getUUID()) == this;
    }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (level().isClientSide) return InteractionResult.SUCCESS;
        if (!(player instanceof ServerPlayer serverPlayer) || !allows(serverPlayer)) return InteractionResult.PASS;
        if (serverPlayer.containerMenu instanceof ShopMenu menu && menu.trader() == this) return InteractionResult.CONSUME;
        if (!PlayerWallet.initialize(serverPlayer)) {
            serverPlayer.sendSystemMessage(Component.translatable(ShopMenu.Result.SAVE_FAILED.key()));
            return InteractionResult.CONSUME;
        }
        UUID session = UUID.randomUUID();
        long order = ++openedOrder;
        NetworkHooks.openScreen(serverPlayer, new SimpleMenuProvider(
                (id, inventory, ignored) -> new ShopMenu(id, inventory, this, session, order),
                getType().getDescription()), buffer -> buffer.writeUUID(session));
        if (serverPlayer.containerMenu instanceof ShopMenu opened && opened.session().equals(session)) {
            opened.sync();
            playSound(SoundEvents.WANDERING_TRADER_TRADE, 0.8f, 1);
        }
        return InteractionResult.CONSUME;
    }

    void dealSound() {
        playSound(SoundEvents.WANDERING_TRADER_YES, 0.8f, 1);
    }

    @Override
    public void tick() {
        super.tick();
        if (!(level() instanceof ServerLevel world) || !owns(Shop.station(world))) return;
        setDeltaMovement(Vec3.ZERO);
        double x = Shop.POSITION.getX() + 0.5;
        double y = Shop.POSITION.getY();
        double z = Shop.POSITION.getZ() + 0.5;
        if (getX() != x || getY() != y || getZ() != z) setPos(x, y, z);
        Player target = world.players().stream().filter(this::serves)
                .filter(p -> p.containerMenu instanceof ShopMenu menu && menu.trader() == this)
                .max(Comparator.comparingLong(p -> ((ShopMenu) p.containerMenu).order())).orElse(null);
        if (target == null) target = world.getNearestPlayer(getX(), getY(), getZ(), Shop.REACH,
                candidate -> candidate instanceof Player player && serves(player));
        if (target != null) {
            double dx = target.getX() - x;
            double dz = target.getZ() - z;
            float yaw = (float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90;
            float pitch = (float) (-Mth.atan2(target.getEyeY() - getEyeY(), Math.sqrt(dx * dx + dz * dz)) * Mth.RAD_TO_DEG);
            setYHeadRot(Mth.approachDegrees(getYHeadRot(), yaw, 7));
            setXRot(Mth.approachDegrees(getXRot(), Mth.clamp(pitch, -65, 65), 5));
            float offset = Mth.wrapDegrees(getYHeadRot() - getYRot());
            if (Math.abs(offset) > 30) setYRot(Mth.approachDegrees(getYRot(), getYHeadRot() - Math.copySign(25, offset), 4));
            if (--ambientDelay <= 0) {
                playSound(SoundEvents.WANDERING_TRADER_AMBIENT, 0.65f, 1);
                ambientDelay = 180 + random.nextInt(241);
            }
        } else {
            setYHeadRot(Mth.approachDegrees(getYHeadRot(), getYRot(), 4));
            setXRot(Mth.approachDegrees(getXRot(), 0, 4));
        }
        setYBodyRot(getYRot());
    }

    @Override public boolean isPushable() { return false; }
    @Override public void push(Entity other) { }
    @Override protected void doPush(Entity other) { }
    @Override public boolean canBeLeashed(Player player) { return false; }
    @Override protected boolean canRide(Entity vehicle) { return false; }
    @Override public boolean hurt(DamageSource source, float amount) { return false; }
    @Override public PushReaction getPistonPushReaction() { return PushReaction.IGNORE; }
    @Override public boolean removeWhenFarAway(double distance) { return false; }
    @Override public boolean canChangeDimensions() { return false; }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (station != null) tag.putUUID(STATION, station);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        station = tag.hasUUID(STATION) ? tag.getUUID(STATION) : null;
    }
}
