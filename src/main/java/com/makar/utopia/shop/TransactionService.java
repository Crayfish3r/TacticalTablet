package com.makar.utopia.shop;

import com.makar.utopia.boundary.CityBoundaries;
import com.makar.utopia.inventory.InventoryPlan;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.List;
import java.util.Map;

/** Server-thread entry points. Build one disposable journal copy and plan per action.
 * A failed attempt must be rebuilt from the live player, never retried with the same plan. */
final class TransactionService {
    enum Result {
        COMMITTED, BUSY, WALLET_UNAVAILABLE, INVALID_DATA, BALANCE_LIMIT,
        CONFLICT, MARKET_WRITE_FAILED, PLAYER_WRITE_FAILED, ANTENNA_WRITE_FAILED;

        boolean ok() { return this==COMMITTED; }
    }

    static Result payment(ServerPlayer payer,ServerPlayer payee,java.util.UUID tx,long fromRevision,long toRevision,
                          long cents,String comment,long now) {
        if(!PlayerWallet.jsonActive() || !Shop.PEOPLE_TRANSFERS.get() || payer==payee)return Result.WALLET_UNAVAILABLE;
        return Market.guardedPair(payer,payee,()->NamedPlayerTransactions.payment(
                payer,payee,tx,fromRevision,toRevision,cents,comment,now));
    }

    private TransactionService() {}

    static CompoundTag journal(ServerPlayer player) {
        return PlayerWallet.journal(player).copy();
    }

    static long balance(ServerPlayer player) {
        return PlayerWallet.balance(player);
    }

    static int reputation(CompoundTag journal,String trader,int delta) {
        String key="rep_"+trader;
        int updated=DeliveryRules.reputation(journal.getInt(key),delta);
        journal.putInt(key,updated);
        return updated;
    }

    enum Reward { PLANNED, MISSING_ITEM, NO_SPACE, INVALID_COUNT }

    static Reward reward(InventoryPlan plan,String itemId,int count) {
        var key=ResourceLocation.tryParse(itemId);
        var item=key==null?null:ForgeRegistries.ITEMS.getValue(key);
        if (item==null || item==Items.AIR) return Reward.MISSING_ITEM;
        if (count<=0) return Reward.INVALID_COUNT;
        return plan.add(new ItemStack(item,count))?Reward.PLANNED:Reward.NO_SPACE;
    }

    static Result commitBatch(ServerPlayer player,BatchSale.Plan plan) {
        return Market.commitBatch(player,plan);
    }

    // Menu, wallet-only or migration writes. These callers own their notification lifecycle.
    static Result commit(ServerPlayer player,Map<Integer,ItemStack> changes,long cents,
                         CompoundTag journal,Market.Change trade) {
        return Market.commit(player,changes,cents,journal,trade,List.of(),null);
    }

    /** Close an already validated job. No independent publication of its reward or stock. */
    static Result finish(ServerPlayer player,CompoundTag journal,InventoryPlan plan,long cents,
                         String id,ContractOutcome outcome,long now,String notice) {
        var job=Contracts.book.find(id);
        var live=PlayerWallet.journal(player).getCompound("active").getCompound(id);
        var run=journal.getCompound("active").getCompound(id);
        if (!outcome.closesRotation || job==null || !live.hasUUID(ContractAttempt.KEY)
                || !ContractAttempt.matches(run,live.getUUID(ContractAttempt.KEY))
                || Contracts.expired(job,live,now)
                || !id.equals(FieldWork.EVENT) && Contracts.completed(PlayerWallet.journal(player),job,ContractBook.rotationAt(now)))
            return Result.CONFLICT;
        outcome.apply(journal,id,now);
        PlayerStatistics.record(journal,com.makar.utopia.persistence.player.PlayerStatisticsData.Key.CONTRACT_CENTS,
                com.makar.utopia.persistence.player.PlayerStatisticsData.balanceIn(PlayerWallet.balance(player),cents));
        if (outcome.advancesStory) {
            var before=TrustStory.state(journal);
            TrustStory.order(journal,job.trader(),now);
            var after=TrustStory.state(journal);
            if (!before.equals(after) && (after.phase()!=TrustStory.Phase.OFFER || NewPlayerExperience.canStart(journal)))
                notice=TrustTasks.notice(after)+"\n"+notice;
        }
        var delivery=outcome.restocks?Shop.Station.valueOf(job.trader()):null;
        return progress(player,journal,plan,cents,notice,List.of(),null,delivery);
    }

    static Result progress(ServerPlayer player,CompoundTag journal,InventoryPlan plan,String notice) {
        return progress(player,journal,plan,balance(player),notice);
    }

    static Result progress(ServerPlayer player,CompoundTag journal,InventoryPlan plan,long cents,String notice) {
        return progress(player,journal,plan,cents,notice,List.of(),null,null);
    }

    static Result progress(ServerPlayer player,CompoundTag journal,InventoryPlan plan,long cents,String notice,
                           List<Shop.Station> missed,Antennas.Change change,Shop.Station supply) {
        if (cents<0) return Result.BALANCE_LIMIT;
        var oldLease=Market.port();
        var oldPressure=Market.pressure();
        var result=Antennas.commit(player,journal,change,
                ()->Market.commit(player,plan.changes(),cents,journal,null,missed,supply));
        if (!result.ok()) {
            Contracts.saveFailed(player,result);
            return result;
        }
        if (CityBoundaries.isLesetsk(player.serverLevel())) {
            if (oldLease!=Market.port()) PortStore.refresh(player.serverLevel());
            if (oldPressure!=Market.pressure())
                Pressure.barrels(player.serverLevel(),Market.pressure(),System.currentTimeMillis());
        }
        player.inventoryMenu.broadcastChanges();
        if (player.containerMenu instanceof ShopMenu menu && menu.stillValid(player)) {
            menu.sync();
            menu.refreshConversation();
        }
        Contracts.sync(player,notice);
        return result;
    }
}
