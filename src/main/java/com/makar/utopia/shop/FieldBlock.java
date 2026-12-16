package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

import java.util.UUID;

public class FieldBlock extends FieldProp {
    public static final BooleanProperty LOCKED=BooleanProperty.create("locked");

    public FieldBlock() {
        registerDefaultState(defaultBlockState().setValue(LOCKED,false));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(LOCKED);
    }

    @Override public void onRemove(BlockState state,Level level,BlockPos pos,BlockState replacement,boolean moving) {
        if (!replacement.is(this) && level instanceof ServerLevel server && server.getServer().isSameThread()
                && level.getBlockEntity(pos) instanceof Marker marker && marker.id!=null)
            Antennas.removed(server,pos,marker.id);
        super.onRemove(state,level,pos,replacement,moving);
    }

    public static final class Cargo extends FieldProp {
        @Override public void onPlace(BlockState state,Level level,BlockPos pos,BlockState previous,boolean moving) {
            if (level instanceof ServerLevel server && server.getServer().isSameThread() && !previous.is(this)
                    && level.getBlockEntity(pos) instanceof Marker marker)
                marker.bind(UUID.randomUUID(),level.getGameTime()+600);
        }
    }

    /** Saved in the same chunk as the block. The independent journal decides ownership. */
    public static final class Marker extends BlockEntity {
        private UUID id;
        private long expires;
        private boolean invalid;

        public Marker(BlockPos pos,BlockState state) { super(Utopia.FIELD_MARKER.get(),pos,state); }

        UUID id() { return id; }
        boolean legacy() { return id==null && !invalid; }
        void bind(UUID installation,long deadline) {
            id=installation;
            expires=deadline;
            setChanged();
            if (level instanceof ServerLevel server && !getBlockState().is(Utopia.CARGO.get()))
                server.scheduleTick(worldPosition,getBlockState().getBlock(),
                        (int)Math.max(1,Math.min(Antennas.SEARCH_TICKS,deadline-server.getGameTime())));
        }

        @Override protected void saveAdditional(CompoundTag tag) {
            super.saveAdditional(tag);
            if (id!=null) {
                tag.putUUID("Installation",id);
                tag.putLong("Expires",expires);
            } else if (invalid) tag.putBoolean("Invalid",true);
        }

        @Override public void load(CompoundTag tag) {
            super.load(tag);
            id=tag.hasUUID("Installation")?tag.getUUID("Installation"):null;
            expires=tag.getLong("Expires");
            invalid=tag.getBoolean("Invalid") || id==null && (tag.contains("Installation") || tag.contains("Expires"));
        }

        void check(ServerLevel level,boolean scheduled) {
            if (invalid || isRemoved() || level.getBlockEntity(worldPosition)!=this) return;
            if (id==null) {
                // Only pre-upgrade blocks rely on the original scheduled tick.
                if (scheduled) level.removeBlock(worldPosition,false);
                else if (getBlockState().is(Utopia.PLACED_ANTENNA.get()))
                    Antennas.checkMarker(level,worldPosition,null);
            } else if (getBlockState().is(Utopia.CARGO.get())) {
                if (level.getGameTime()>=expires) level.removeBlock(worldPosition,false);
            } else Antennas.checkMarker(level,worldPosition,id);
        }
    }
}

abstract class FieldProp extends Block implements EntityBlock {
    FieldProp() { super(Properties.of().strength(-1,3600000).noOcclusion().noLootTable()); }

    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state) {
        return new FieldBlock.Marker(pos,state);
    }

    @Override public void tick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if (level.getBlockEntity(pos) instanceof FieldBlock.Marker marker) marker.check(level,true);
    }

    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level,BlockState state,BlockEntityType<T> type) {
        if (level.isClientSide || type!=Utopia.FIELD_MARKER.get()) return null;
        return (world,pos,current,entity)-> {
            if (world instanceof ServerLevel server && world.getGameTime()%20==0
                    && entity instanceof FieldBlock.Marker marker) marker.check(server,false);
        };
    }
}
