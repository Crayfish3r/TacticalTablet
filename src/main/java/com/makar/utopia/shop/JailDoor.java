package com.makar.utopia.shop;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class JailDoor extends DoorBlock {
    public JailDoor() {
        super(Properties.of().strength(-1,3600000).noOcclusion().noLootTable(),BlockSetType.IRON);
    }

    @Override public void neighborChanged(BlockState s,Level level,BlockPos pos,Block block,BlockPos from,boolean moving) {
        // Quest handlers control these sliding doors. Ignore redstone.
    }

    @Override public VoxelShape getShape(BlockState s,BlockGetter level,BlockPos pos,CollisionContext ctx) {
        var face=s.getValue(FACING);
        boolean alongX=face.getAxis()==Direction.Axis.Z;
        boolean high=(face==Direction.SOUTH || face==Direction.WEST)==(s.getValue(HINGE)==DoorHingeSide.LEFT);
        int start=s.getValue(OPEN) && high?11:0;
        int end=s.getValue(OPEN) && !high?5:16;
        return alongX?box(start,0,7,end,16,9):box(7,0,start,9,16,end);
    }

    @Override public InteractionResult use(BlockState state,Level level,BlockPos pos,Player player,
                                           InteractionHand hand,BlockHitResult hit) {
        if (player instanceof ServerPlayer p && !p.isSpectator() && p.isAlive()) {
            var bottom=state.getValue(HALF)==DoubleBlockHalf.LOWER?pos:pos.below();
            if (AmbulanceQuest.door(bottom) && com.makar.utopia.boundary.CityBoundaries.isLesetsk(p.serverLevel())) {
                if (hand==InteractionHand.MAIN_HAND) ContractMechanics.hint(p,"Дверь скорой заперта");
                return InteractionResult.CONSUME;
            }
            if (PortStore.unlock(p,bottom,p.getItemInHand(hand)))
                setOpen(p,level,level.getBlockState(bottom),bottom,!state.getValue(OPEN));
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
