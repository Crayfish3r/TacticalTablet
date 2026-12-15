package com.makar.utopia.shop;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/** Short-lived props only occupy verified air. Scheduled cleanup survives unloaded chunks. */
public class FieldBlock extends Block {
    public static final BooleanProperty LOCKED=BooleanProperty.create("locked");
    private static Properties props() { return Properties.of().strength(-1,3600000).noOcclusion().noLootTable(); }

    public FieldBlock() {
        super(props());
        registerDefaultState(defaultBlockState().setValue(LOCKED,false));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(LOCKED);
    }
    @Override public void tick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        level.removeBlock(pos,false);
    }

    public static final class Cargo extends Block {
        public Cargo() { super(props()); }
        @Override public void tick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
            level.removeBlock(pos,false);
        }
    }
}
