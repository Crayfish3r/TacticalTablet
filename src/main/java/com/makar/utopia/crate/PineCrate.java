package com.makar.utopia.crate;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.Incidents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.*;

public final class PineCrate extends Block {
    public static final BooleanProperty OPEN=BooleanProperty.create("open");
    private static final VoxelShape SHAPE=box(0,0,0,16,13,16);
    public PineCrate() {
        super(Properties.of().strength(-1,3600000).noOcclusion().noLootTable().sound(SoundType.WOOD));
        registerDefaultState(defaultBlockState().setValue(OPEN,false));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(OPEN);
    }
    @Override public VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext ctx) {
        return SHAPE;
    }
    public static void pry(ServerPlayer p,BlockPos pos) {
        var stack=p.getMainHandItem();
        if (stack.getItem() instanceof CrowbarItem crowbar && Incidents.collect(p,pos,true))
            crowbar.wearFromOpening(stack,p,InteractionHand.MAIN_HAND);
    }

    @Override public InteractionResult use(BlockState state,Level level,BlockPos pos,Player player,
                                           InteractionHand hand,BlockHitResult hit) {
        if (hand!=InteractionHand.MAIN_HAND || state.getValue(OPEN)) return InteractionResult.PASS;
        if (player instanceof ServerPlayer p) {
            var stack=p.getMainHandItem();
            boolean pry=stack.is(Utopia.CROWBAR.get());
            if (!pry && !stack.isEmpty()) p.displayClientMessage(Component.literal("Пустая рука — взять груз • Монтировка — присвоить еду"),true);
            else if (pry) pry(p,pos);
            else Incidents.collect(p,pos,false);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
