package com.makar.utopia.shop;

import com.makar.utopia.inventory.InventoryPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/** First handler to recognize the interaction consumes it, even if its save failed. */
final class ContractMechanics {
    @FunctionalInterface
    private interface BlockUse {
        boolean use(ServerPlayer player,BlockPos pos,Direction face,BlockState state);
    }

    private static final List<BlockUse> BLOCKS=List.of(
            AmbulanceQuest::use, DocJobs::use, BodyanJobs::use, FieldWork::use,
            (p,pos,face,state)->Delivery.point(p,pos,p.isShiftKeyDown()),
            (p,pos,face,state)->Contracts.inspect(p,pos));

    private ContractMechanics() {}

    static boolean use(ServerPlayer player,BlockPos pos,Direction face) {
        if (!pos.closerToCenterThan(player.position(),6) || !Antennas.loaded(player.serverLevel(),pos)) return false;
        var state=player.serverLevel().getBlockState(pos);
        if (Safes.route(player,pos,face,state)) return true;
        for (var handler:BLOCKS) if (handler.use(player,pos,face,state)) return true;
        return false;
    }

    static void hint(ServerPlayer player,String text) {
        player.displayClientMessage(Component.literal(text),true);
    }

    static int personalSlots(CompoundTag journal) {
        return FieldWork.contractCount(journal.getCompound("active"))+(RefugeeQuest.busy(journal)?1:0);
    }

    /** Caller validates the requested card and revision before modifying a journal copy. */
    static void toggleTracking(CompoundTag journal,String id) {
        if (id.equals(journal.getString("track"))) journal.remove("track");
        else journal.putString("track",id);
    }

    /** Advance only the specified FIELD objective on an authorized action. The caller
     * validates its own target and supplies a fresh journal copy and inventory plan. */
    static TransactionService.Result advanceField(ServerPlayer player,String id,int step,
                                                   CompoundTag journal,InventoryPlan plan,String notice) {
        if (!Contracts.eligible(player)) return TransactionService.Result.CONFLICT;
        var job=Contracts.book.find(id);
        var live=PlayerWallet.journal(player).getCompound("active").getCompound(id);
        var run=journal.getCompound("active").getCompound(id);
        if (Contracts.expired(job,live,System.currentTimeMillis())
                || !live.hasUUID(ContractAttempt.KEY) || !ContractAttempt.matches(run,live.getUUID(ContractAttempt.KEY))
                || step!=live.getInt("step") || step!=run.getInt("step")
                || job.step(step)==null || job.step(step).kind()!=ContractBook.Kind.FIELD
                || !ContractItems.consumeCargo(player,live,null)) return TransactionService.Result.CONFLICT;
        var before=new ContractBook.Progress(step,live.getInt("count"));
        var after=job.advance(before,ContractBook.Kind.FIELD,"*",1);
        if (after.equals(before)) return TransactionService.Result.CONFLICT;
        run.putInt("step",after.step());
        if (after.count()==0) run.remove("count");
        else run.putInt("count",after.count());
        return TransactionService.progress(player,journal,plan,notice);
    }
}
