package com.makar.utopia.shop;

import com.makar.utopia.boundary.CityBoundaries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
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
    private static final String FLOOR_Y = "UtopiaShopFloorY";
    private UUID station;
    private Integer floorY;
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

    Shop.Station shop() {
        if (getType() == Shop.MEDIC.get()) return Shop.Station.MEDICAL;
        if (getType() == Shop.DARK_TRADER.get()) return Shop.Station.MARKET;
        if (getType() == Shop.EDIK.get()) return Shop.Station.EDIK;
        return Shop.Station.HILL;
    }

    int floorY() {
        var shop = shop();
        int base = shop.position.getY();
        return floorY != null && Math.abs((long) floorY - base) <= shop.floorSearchRadius() ? floorY : base;
    }

    void setFloorY(int y) { floorY = y; }

    private boolean serves(Player player) {
        return level() instanceof ServerLevel world && CityBoundaries.isLesetsk(world) && owns(shop().identity(world))
                && isAlive() && player.isAlive() && !player.isSpectator() && player.level() == world
                && distanceToSqr(player) <= Shop.REACH * Shop.REACH;
    }

    boolean allows(ServerPlayer player) {
        return !com.makar.utopia.boundary.Incidents.closed(shop()) && serves(player) && ((ServerLevel) level()).getEntity(getUUID()) == this;
    }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (level().isClientSide) return InteractionResult.SUCCESS;
        if (com.makar.utopia.boundary.Incidents.closed(shop())) {
            player.displayClientMessage(net.minecraft.network.chat.Component.literal("Спектр • Торговля приостановлена до конца захвата рынка"),true);
            return InteractionResult.CONSUME;
        }
        if (!(player instanceof ServerPlayer serverPlayer) || !allows(serverPlayer)) return InteractionResult.PASS;
        if (serverPlayer.containerMenu instanceof ShopMenu menu && menu.trader() == this) return InteractionResult.CONSUME;
        if (!PlayerWallet.initialize(serverPlayer)) {
            serverPlayer.sendSystemMessage(Component.translatable(ShopMenu.Result.SAVE_FAILED.key()));
            return InteractionResult.CONSUME;
        }
        if (SupplyContracts.beforeTalk(serverPlayer,shop())) return InteractionResult.CONSUME;
        if (shop()==Shop.Station.EDIK) {
            if (SupplyContracts.edik(serverPlayer)) return InteractionResult.CONSUME;
            TrainingMenu.open(serverPlayer,this);
            return InteractionResult.CONSUME;
        }
        if (shop()==Shop.Station.HILL && PortStore.collectDebt(serverPlayer)) return InteractionResult.CONSUME;
        if (shop()==Shop.Station.HILL && !player.isShiftKeyDown() && Shipment.deliver(serverPlayer))
            return InteractionResult.CONSUME;
        UUID session = UUID.randomUUID();
        long order = ++openedOrder;
        Contracts.talk(serverPlayer, shop());
        NetworkHooks.openScreen(serverPlayer, new SimpleMenuProvider(
                (id, inventory, ignored) -> new ShopMenu(id, inventory, this, session, order),
                getType().getDescription()), buffer -> {
                    buffer.writeUUID(session);
                    buffer.writeVarInt(getId());
                    buffer.writeBoolean(serverPlayer.isShiftKeyDown());
                });
        if (serverPlayer.containerMenu instanceof ShopMenu opened && opened.session().equals(session)) {
            opened.sync();
            opened.beginConversation(serverPlayer);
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
        var shop = shop();
        if (!(level() instanceof ServerLevel world) || !owns(shop.identity(world))) return;
        setDeltaMovement(Vec3.ZERO);
        double x = shop.position.getX() + 0.5;
        double y = floorY();
        double z = shop.position.getZ() + 0.5;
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
        if (floorY != null) tag.putInt(FLOOR_Y, floorY);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        station = tag.hasUUID(STATION) ? tag.getUUID(STATION) : null;
        floorY = tag.contains(FLOOR_Y, Tag.TAG_INT) ? tag.getInt(FLOOR_Y) : null;
    }
}
