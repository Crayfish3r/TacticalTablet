package com.makar.utopia.crate;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.Incidents;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.*;

import java.util.UUID;

public final class PineCrate extends Block implements EntityBlock {
    // Unlabelled map blocks predate this update. A replacement always gets a new identity.
    public static final UUID ORIGINAL=new UUID(0,0);
    public record Identity(UUID id,boolean delivery) {}
    static final Identity MAP=new Identity(ORIGINAL,false);

    public static final class Label extends BlockEntity {
        private Identity identity=MAP;
        public Label(BlockPos pos,BlockState state) { super(Utopia.PINE_LABEL.get(),pos,state); }
        Identity identity() { return identity; }
        void assign(ServerLevel level,Identity value) {
            identity=value;
            setChanged();
            CrateDrops.pineChanged(level,worldPosition,value);
        }
        @Override public void load(CompoundTag tag) {
            super.load(tag);
            identity=read(tag);
        }
        static Identity read(CompoundTag tag) {
            return tag.hasUUID("PineId") ? new Identity(tag.getUUID("PineId"),tag.getBoolean("Delivery")) : MAP;
        }
        @Override protected void saveAdditional(CompoundTag tag) {
            super.saveAdditional(tag);
            tag.putUUID("PineId",identity.id);
            tag.putBoolean("Delivery",identity.delivery);
        }
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state) { return new Label(pos,state); }

    @Override public void onPlace(BlockState state,Level level,BlockPos pos,BlockState previous,boolean moving) {
        super.onPlace(state,level,pos,previous,moving);
        if (!previous.is(this) && level instanceof ServerLevel server && server.getServer().isSameThread()
                && server.getBlockEntity(pos) instanceof Label label)
            label.assign(server,new Identity(com.makar.utopia.shop.HillContractBlocks.marked(server,pos)
                    ?com.makar.utopia.shop.HillContractBlocks.QUEST_PINE_ID:UUID.randomUUID(),false));
    }

    @Override public void onRemove(BlockState state,Level level,BlockPos pos,BlockState replacement,boolean moving) {
        if (!replacement.is(this) && level instanceof ServerLevel server && server.getServer().isSameThread())
            CrateDrops.pineChanged(server,pos,null);
        super.onRemove(state,level,pos,replacement,moving);
    }

    public static void shipment(ServerLevel level,BlockPos pos,UUID id) {
        if (level.getBlockEntity(pos) instanceof Label label) label.assign(level,new Identity(id,true));
    }

    public static Identity identity(ServerLevel level,BlockPos pos) {
        return level.getBlockEntity(pos) instanceof Label label ? label.identity : MAP;
    }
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
        if (com.makar.utopia.shop.StoryRework.tutorialTool(stack)) {
            p.displayClientMessage(Component.literal("Учебная монтировка предназначена для личного сюжетного ящика"),true); return;
        }
        if (stack.getItem() instanceof CrowbarItem crowbar && Incidents.collect(p,pos,true))
            crowbar.wearFromOpening(stack,p,InteractionHand.MAIN_HAND);
    }

    @Override public InteractionResult use(BlockState state,Level level,BlockPos pos,Player player,
                                           InteractionHand hand,BlockHitResult hit) {
        if (hand!=InteractionHand.MAIN_HAND || state.getValue(OPEN)) return InteractionResult.PASS;
        if (player instanceof ServerPlayer p) {
            var stack=p.getMainHandItem();
            boolean pry=stack.is(Utopia.CROWBAR.get());
            if (!pry && !stack.isEmpty()) p.displayClientMessage(Component.literal("Пустой рукой • ПКМ — груз • Shift + ПКМ — подсчёт • Монтировка — еда"),true);
            else if (pry) pry(p,pos);
            else if (!p.isShiftKeyDown()) Incidents.collect(p,pos,false);
            else p.displayClientMessage(Component.literal("Для подсчёта нужен заказ Бодяна • ПКМ без Shift — взять груз"),true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
