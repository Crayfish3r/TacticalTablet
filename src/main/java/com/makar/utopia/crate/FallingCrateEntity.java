package com.makar.utopia.crate;

import com.makar.utopia.Utopia;
import com.makar.utopia.crate.CrateDropConfig.Zone;
import com.makar.utopia.crate.CrateDropIndex.Flight;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraftforge.network.NetworkHooks;

public final class FallingCrateEntity extends Entity {
    private static final Vec3 DESCENT = new Vec3(0, -0.12, 0);
    // Leave room to see an automatic drop from the ground at its 120-block launch height.
    private static final double RENDER_DISTANCE = 192.0;
    private static final String AUTOMATIC_DROP = "UtopiaAutomaticDrop";
    private static final EntityDataAccessor<Boolean> LIMITED =
            SynchedEntityData.defineId(FallingCrateEntity.class, EntityDataSerializers.BOOLEAN);

    private boolean automatic;
    private Flight flight;
    private BlockState dropSupport;
    private Vec3 clientTarget;
    private float clientYaw;
    private int clientSteps;

    public FallingCrateEntity(EntityType<? extends FallingCrateEntity> type, Level level) {
        super(type, level);
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) {
            if (clientSteps > 0) {
                double fraction = 1.0 / clientSteps--;
                Vec3 position = position().lerp(clientTarget, fraction);
                setPos(position.x, position.y, position.z);
                setYRot(Mth.rotLerp((float) fraction, getYRot(), clientYaw));
            }
            return;
        }

        if (automatic && (!(level() instanceof ServerLevel server) || !CrateDrops.followsPlan(server, this))) {
            discard();
            return;
        }
        move(MoverType.SELF, DESCENT);
        if (onGround()) {
            if (!automatic) landManually();
            else if (CrateDrops.finishLanding((ServerLevel) level(), this)) discard();
        } else if (getY() < level().getMinBuildHeight() - 16) {
            discard();
        }
    }

    void planDrop(Flight flight, BlockState support) {
        automatic = true;
        this.flight = flight;
        entityData.set(LIMITED, flight.limited());
        dropSupport = support;
    }

    boolean isAutomatic() {
        return automatic;
    }

    Flight flight() {
        return flight;
    }

    BlockState dropSupport() {
        return dropSupport;
    }

    @Override
    public boolean canChangeDimensions() {
        return !automatic && super.canChangeDimensions();
    }

    private void landManually() {
        Level level = level();
        BlockPos pos = BlockPos.containing(getX(), Mth.ceil(getY() - 1.0E-5), getZ());
        var crate = Utopia.INDUSTRIAL_CRATE.get().defaultBlockState()
                .setValue(HorizontalDirectionalBlock.FACING, crateDirection());

        if (level.getWorldBorder().isWithinBounds(pos)
                && !level.isOutsideBuildHeight(pos)
                && level.isEmptyBlock(pos)
                && Block.canSupportCenter(level, pos.below(), Direction.UP)
                && level.isUnobstructed(crate, pos, CollisionContext.of(this))
                && level.setBlock(pos, crate, Block.UPDATE_ALL)) {
            discard();
            return;
        }

        if (level.getGameRules().getBoolean(GameRules.RULE_DOENTITYDROPS)) {
            spawnAtLocation(Utopia.INDUSTRIAL_CRATE.get());
        }
        discard();
    }

    public Direction crateDirection() {
        return Direction.fromYRot(getYRot());
    }

    @Override
    public AABB getBoundingBoxForCulling() {
        return getBoundingBox().inflate(1.15, 0.0, 1.15).expandTowards(0.0, 2.5, 0.0);
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distanceSquared) {
        double range = RENDER_DISTANCE * getViewScale();
        return distanceSquared < range * range;
    }

    @Override
    public void lerpTo(double x, double y, double z, float yaw, float pitch, int steps, boolean teleport) {
        if (teleport) {
            super.lerpTo(x, y, z, yaw, pitch, steps, true);
            clientSteps = 0;
            return;
        }

        clientTarget = new Vec3(x, y, z);
        clientYaw = yaw;
        clientSteps = Math.max(1, steps);
    }

    @Override
    protected void defineSynchedData() {
        entityData.define(LIMITED, false);
    }

    public boolean isLimited() {
        return entityData.get(LIMITED);
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        automatic = tag.contains(AUTOMATIC_DROP);
        entityData.set(LIMITED, false);
        flight = null;
        dropSupport = null;
        if (!automatic) return;
        CompoundTag plan = tag.getCompound(AUTOMATIC_DROP);
        Zone zone = Zone.byId(plan.getString("Zone"));
        if (zone != null && plan.contains("Target", Tag.TAG_LONG) && plan.contains("Support", Tag.TAG_COMPOUND)) {
            planDrop(new Flight(zone, BlockPos.of(plan.getLong("Target")), plan.getBoolean("Limited")),
                    NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), plan.getCompound("Support")));
        }
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        if (!automatic) return;
        var plan = new CompoundTag();
        if (flight != null && dropSupport != null) {
            plan.putString("Zone", flight.zone().id);
            plan.putBoolean("Limited", flight.limited());
            plan.putLong("Target", flight.target().asLong());
            plan.put("Support", NbtUtils.writeBlockState(dropSupport));
        }
        tag.put(AUTOMATIC_DROP, plan);
    }

    @Override
    public Packet<ClientGamePacketListener> getAddEntityPacket() {
        return NetworkHooks.getEntitySpawningPacket(this);
    }
}
