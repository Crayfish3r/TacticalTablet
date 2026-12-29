package com.makar.utopia.crate;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.Incidents;
import com.makar.utopia.shop.PortStore;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class IndustrialCrateBlock extends HorizontalDirectionalBlock {
    private static final int OPENING_TICKS = 40;
    private static final EnumProperty<Lid> LID = EnumProperty.create("lid", Lid.class);

    /** Render-only model state for personal tutorial crates; never installed into a real chunk. */
    public static BlockState storyState(boolean opening,boolean finished) {
        return Utopia.INDUSTRIAL_CRATE.get().defaultBlockState().setValue(LID,opening?(finished?Lid.OPEN:Lid.OPENING):Lid.CLOSED);
    }
    private static final VoxelShape CLOSED_SHAPE = box(1, 0, 1, 15, 14, 15);
    private static final VoxelShape OPEN_SHAPE = box(1, 0, 1, 15, 12, 15);

    public IndustrialCrateBlock() {
        super(Properties.of().mapColor(MapColor.WOOD).strength(2.5f).sound(SoundType.WOOD).noOcclusion());
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(LID, Lid.CLOSED));
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (state.is(Utopia.INDUSTRIAL_CRATE.get()) && level instanceof ServerLevel server
                && com.makar.utopia.shop.HillContractBlocks.reconcileSupplyClaim(server,pos)) return InteractionResult.CONSUME;
        if (state.is(Utopia.INCIDENT_CRATE.get()) && player instanceof ServerPlayer p
                && !com.makar.utopia.shop.NewPlayerExperience.canStart(p)) {
            com.makar.utopia.shop.NewPlayerExperience.hint(p,com.makar.utopia.shop.NewPlayerExperience.LOCKED);
            return InteractionResult.CONSUME;
        }
        if (state.is(Utopia.INCIDENT_CRATE.get()) && state.getValue(LID)==Lid.CLOSED && level instanceof ServerLevel server
                && !Incidents.unlocked(server,pos)) {
            player.displayClientMessage(net.minecraft.network.chat.Component.literal("Ящик закрыт. Доступен после зачистки, пока идёт сбор добычи"),true);
            return InteractionResult.CONSUME;
        }
        var stack = player.getItemInHand(hand);
        if (state.is(Utopia.LIMITED.get())) {
            if (state.getValue(LID)!=Lid.CLOSED || player.isSpectator()) return InteractionResult.PASS;
            if (!(player instanceof ServerPlayer p)) return InteractionResult.SUCCESS;
            if (!stack.is(com.makar.utopia.shop.QuestItem.MASTER_KEY.item())
                    || com.makar.utopia.shop.AmbulanceQuest.bound(stack)) {
                p.displayClientMessage(net.minecraft.network.chat.Component.literal("Редкий ящик • нужна связка ключей в основной руке"),true);
                return InteractionResult.CONSUME;
            }
            if (startOpening(p.serverLevel(),pos,state)) {
                if (!p.isCreative()) stack.shrink(1);
                com.makar.utopia.shop.Contracts.openCrate(p,pos);
                com.makar.utopia.shop.PlayerStatistics.crateOpened(p);
            }
            return InteractionResult.CONSUME;
        }
        if (state.getValue(LID) != Lid.CLOSED || player.isSpectator()
                || !(stack.getItem() instanceof CrowbarItem crowbar)) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (com.makar.utopia.shop.StoryRework.tutorialTool(stack)) {
            player.displayClientMessage(net.minecraft.network.chat.Component.literal("Учебная монтировка предназначена для личного сюжетного ящика"),true);
            return InteractionResult.CONSUME;
        }
        if (state.is(Utopia.INDUSTRIAL_CRATE.get()) && player instanceof ServerPlayer fieldPlayer
                && com.makar.utopia.shop.SupplyContracts.openCrate(fieldPlayer,pos)) return InteractionResult.CONSUME;
        if (!(player instanceof ServerPlayer serverPlayer) || !(level instanceof ServerLevel serverLevel)
                || state.is(Utopia.INDUSTRIAL_CRATE.get()) && PortStore.at(serverLevel,pos)
                && (serverLevel.getBlockTicks().hasScheduledTick(pos,this) || !PortStore.pry(serverPlayer,pos))
                || !startOpening(serverLevel, pos, state)) {
            return InteractionResult.PASS;
        }

        crowbar.wearFromOpening(stack, serverPlayer, hand);
        com.makar.utopia.shop.Contracts.openCrate(serverPlayer, pos);
        com.makar.utopia.shop.PlayerStatistics.crateOpened(serverPlayer);
        if (state.is(Utopia.INDUSTRIAL_CRATE.get())) com.makar.utopia.shop.TutorialService.observed(serverPlayer,
                com.makar.utopia.tutorial.TutorialRules.Step.CROWBAR);
        return InteractionResult.CONSUME;
    }

    private boolean startOpening(ServerLevel level, BlockPos pos, BlockState state) {
        // An old tick can remain at this position if a crate was removed mid-opening.
        if (level.getBlockTicks().hasScheduledTick(pos, this)) return false;
        if (state.is(Utopia.LIMITED.get()) && !com.makar.utopia.shop.PortStore.allowRare(level,pos)) return false;
        if (!level.setBlock(pos, state.setValue(LID, Lid.OPENING), UPDATE_ALL)) return false;
        if (state.is(Utopia.INCIDENT_CRATE.get()) && !Incidents.beginOpening(level,pos)) {
            if (incidentOpening(level.getBlockState(pos)) && !level.setBlock(pos,state,UPDATE_ALL))
                level.scheduleTick(pos,this,20);
            return false;
        }
        com.makar.utopia.shop.HillContractBlocks.clearFallen(level,pos);
        // A lid change keeps the same block. Release its quotas even if placement hooks were skipped.
        CrateDrops.blockChanged(level, pos, level.getBlockState(pos));

        level.scheduleTick(pos, this, OPENING_TICKS);
        var sound = level.random.nextBoolean() ? Utopia.CRATE_OPEN_1.get() : Utopia.CRATE_OPEN_2.get();
        level.playSound(null, pos, sound, SoundSource.BLOCKS, 1.0f, 1.0f);
        return true;
    }

    public static net.minecraft.world.item.ItemStack trainingSample(ServerLevel level,BlockPos pos) {
        var random=level.getRandom();
        for (int attempt=0;attempt<3;attempt++) {
            for (var item:CrateOpeningLoot.roll(level,pos,random))
                if (item.is(net.minecraft.world.item.Items.GUNPOWDER)) return item.copyWithCount(1);
        }
        return new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GUNPOWDER);
    }

    @Override
    public void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (state.is(Utopia.INDUSTRIAL_CRATE.get())
                && com.makar.utopia.shop.HillContractBlocks.reconcileSupplyClaim(level,pos)) return;
        if (state.getValue(LID) != Lid.OPENING) return;
        BlockState opened = state.setValue(LID, Lid.OPEN);
        if (state.is(Utopia.INCIDENT_CRATE.get())) {
            var result=Incidents.finishOpening(level,pos);
            if (level.getBlockState(pos)!=state) return;
            if (result==Incidents.Claim.SAVE_FAILED || result==Incidents.Claim.RETRY) {
                level.scheduleTick(pos,this,20);
                return;
            }
            BlockState target=result==Incidents.Claim.DENIED ? state.setValue(LID,Lid.CLOSED) : opened;
            if (!level.setBlock(pos,target,UPDATE_ALL) && level.getBlockState(pos)==state)
                level.scheduleTick(pos,this,20);
            return;
        }
        if (level.setBlock(pos, opened, UPDATE_ALL) && level.getBlockState(pos) == opened) {
            if (state.is(Utopia.LIMITED.get())) {
                for (var item:com.makar.utopia.shop.FieldLoot.roll(random,true)) Block.popResource(level,pos.above(),item);
            } else if (!PortStore.at(level,pos)) CrateOpeningLoot.eject(level, pos, opened.getValue(FACING), random);
        }
    }

    /** The WAL already granted the cargo. Project only an empty opened crate, not loot. */
    public static boolean projectSupplyClaim(ServerLevel level,BlockPos pos) {
        var current=level.getBlockState(pos);
        if (!current.is(Utopia.INDUSTRIAL_CRATE.get())) return false;
        var target=current.setValue(LID,Lid.OPEN);
        if (current!=target && (!level.setBlock(pos,target,UPDATE_ALL) || level.getBlockState(pos)!=target)) return false;
        CrateDrops.blockChanged(level,pos,target);
        OpenCrateTimers.changed(level,pos,true);
        return true;
    }
    public static boolean incidentOpening(BlockState state) {
        return state.is(Utopia.INCIDENT_CRATE.get()) && state.getValue(LID)==Lid.OPENING;
    }

    /** Reconcile an independently saved chunk with the incident journal, without charging again. */
    public static boolean restoreIncident(ServerLevel level,BlockPos pos,boolean pending,boolean claimed) {
        var block=Utopia.INCIDENT_CRATE.get();
        var current=level.getBlockState(pos);
        if (!current.is(block) && (claimed || !current.isAir())) return claimed;
        var target=(current.is(block)?current:block.defaultBlockState())
                .setValue(LID,claimed?Lid.OPEN:pending?Lid.OPENING:Lid.CLOSED);
        if (target!=current && !level.setBlockAndUpdate(pos,target)) return false;
        if (pending && !level.getBlockTicks().hasScheduledTick(pos,block))
            level.scheduleTick(pos,block,OPENING_TICKS);
        return true;
    }

    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState previous, boolean moving) {
        super.onPlace(state, level, pos, previous, moving);
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread()) return;
        CrateDrops.blockChanged(server, pos, state);
        if (isOpen(state) != isOpen(previous)) OpenCrateTimers.changed(server, pos, isOpen(state));
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState replacement, boolean moving) {
        super.onRemove(state, level, pos, replacement, moving);
        if (replacement.is(this) || !(level instanceof ServerLevel server) || !server.getServer().isSameThread()) return;
        com.makar.utopia.shop.HillContractBlocks.clearFallen(server,pos);
        if (isClosed(state)) CrateDrops.blockChanged(server, pos, replacement);
        if (isOpen(state)) OpenCrateTimers.changed(server, pos, false);
    }

    static boolean isClosed(BlockState state) {
        return state.getBlock() instanceof IndustrialCrateBlock && !state.is(Utopia.INCIDENT_CRATE.get()) && state.getValue(LID) == Lid.CLOSED;
    }

    static boolean isOpen(BlockState state) {
        return state.getBlock() instanceof IndustrialCrateBlock && state.getValue(LID) == Lid.OPEN;
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return rotate(state, mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(LID) == Lid.OPEN ? OPEN_SHAPE : CLOSED_SHAPE;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, LID);
    }

    private enum Lid implements StringRepresentable {
        CLOSED("closed"),
        OPENING("opening"),
        OPEN("open");

        private final String name;

        Lid(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }
}
