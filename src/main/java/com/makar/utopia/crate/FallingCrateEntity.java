package com.makar.utopia.crate;

import com.makar.utopia.Utopia;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraftforge.network.NetworkHooks;

public final class FallingCrateEntity extends Entity {
    private static final Vec3 DESCENT = new Vec3(0, -0.12, 0);
    private static final double RENDER_DISTANCE = 112.0;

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

        move(MoverType.SELF, DESCENT);
        if (onGround()) {
            land();
        } else if (getY() < level().getMinBuildHeight() - 16) {
            discard();
        }
    }

    private void land() {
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
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
    }

    @Override
    public Packet<ClientGamePacketListener> getAddEntityPacket() {
        return NetworkHooks.getEntitySpawningPacket(this);
    }
}
