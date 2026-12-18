package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.UUID;

public final class SafeBlock extends HorizontalDirectionalBlock implements EntityBlock {
    public static final BooleanProperty OPEN=BooleanProperty.create("open");
    public static final BooleanProperty UPPER=BooleanProperty.create("upper");
    private static final VoxelShape NS=box(1.33,0,1.8,14.67,16,14.2), EW=box(1.8,0,1.33,14.2,16,14.67);
    private static final VoxelShape NS_TOP=box(1.33,0,1.8,14.67,8,14.2), EW_TOP=box(1.8,0,1.33,14.2,8,14.67);
    private static final VoxelShape NS_LEGACY=box(3.2,0,4.0,12.8,16,12.0), EW_LEGACY=box(4.0,0,3.2,12.0,16,12.8);
    public SafeBlock() {
        super(BlockBehaviour.Properties.of().strength(-1,3600000).noLootTable().noOcclusion().dynamicShape().pushReaction(PushReaction.BLOCK));
        registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH).setValue(OPEN,false).setValue(UPPER,false));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> b) { b.add(FACING,OPEN,UPPER); }
    @Override public RenderShape getRenderShape(BlockState state) { return RenderShape.INVISIBLE; }
    @Override public VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext ctx) {
        boolean ns=state.getValue(FACING).getAxis()==Direction.Axis.Z;
        if(state.getValue(UPPER)) return ns?NS_TOP:EW_TOP;
        return hasUpper(level,pos)?(ns?NS:EW):(ns?NS_LEGACY:EW_LEGACY);
    }
    public static boolean hasUpper(BlockGetter level,BlockPos pos) {
        var above=level.getBlockState(pos.above());
        return above.is(Utopia.SAFE.get()) && above.getValue(UPPER);
    }
    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state) { return new Marker(pos,state); }
    @Override public InteractionResult use(BlockState state,Level level,BlockPos pos,Player player,InteractionHand hand,BlockHitResult hit) {
        if(hand!=InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if(level instanceof ServerLevel server && player instanceof ServerPlayer p) Safes.use(server,pos,p);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
    @Override public void onRemove(BlockState state,Level level,BlockPos pos,BlockState next,boolean moving) {
        if(!next.is(this) && level instanceof ServerLevel server) Safes.removed(server,pos);
        super.onRemove(state,level,pos,next,moving);
    }
    public static final class Marker extends BlockEntity {
        UUID id;
        public Marker(BlockPos pos,BlockState state) { super(Utopia.SAFE_MARKER.get(),pos,state); }
        void bind(UUID id) { this.id=id; setChanged(); }
        @Override public void load(CompoundTag tag) { super.load(tag); id=tag.hasUUID("SafeId")?tag.getUUID("SafeId"):null; }
        @Override protected void saveAdditional(CompoundTag tag) { super.saveAdditional(tag); if(id!=null) tag.putUUID("SafeId",id); }
        // Never send the owner, UUID or inventory in client block-entity data.
        @Override public CompoundTag getUpdateTag() { return new CompoundTag(); }
        @Override public AABB getRenderBoundingBox() { return new AABB(worldPosition).inflate(1.0); }
    }
}
