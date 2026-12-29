package com.makar.utopia.shop;

import com.makar.utopia.persistence.player.*;
import com.makar.utopia.persistence.player.TransactionCoordinator.Store;
import com.makar.utopia.shop.TransactionService.Result;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import java.io.IOException;
import java.util.*;
import java.util.function.Supplier;

/** Shared final publication point. Upstream domain code still validates every action and builds
 * its immutable candidate. No legacy prepare, direct disk write or client notification here. */
final class NamedPlayerTransactions {
    private NamedPlayerTransactions(){}
    @FunctionalInterface interface Image { byte[] encode()throws IOException; }
    private record Participant(Store store,Image image,TransactionCoordinator.LivePublication install){}
    // Created on the server thread on first use; released on server stop (integrated server too).
    private static ParticipantScope<ServerPlayer,Participant> scope;
    static void stop(){scope=null;}
    static boolean adminIdle(){return scope==null||!scope.busy();}
    private static void thread(ServerPlayer p){if(!p.server.isSameThread())throw new IllegalStateException("Wrong transaction thread");}
    private static ParticipantScope<ServerPlayer,Participant> scope(ServerPlayer p){thread(p);if(scope==null)scope=new ParticipantScope<>();return scope;}
    private static Result stage(ServerPlayer p,Participant participant,Supplier<Result> action){
        var s=scope(p);if(s.busy())return Result.BUSY;
        s.begin(p,participant);
        try{var result=action.get();if(result.ok()&&!s.consumed())throw new IllegalStateException("Committed action skipped its participant");return result;}
        finally{s.end();}
    }
    static Result withSafe(ServerPlayer actor,SafeStore store,Map<SafeStore.Key,SafeStore.Safe> next,Supplier<Result> action){
        var frozen=Map.copyOf(next);
        return stage(actor,new Participant(Store.SAFES,()->NamedOwnership.safesFromLegacy(SafeStore.stage02Checkpoint(frozen),PlayerWallet.identities()),()->store.committed(frozen)),action);
    }
    static Result withAntenna(ServerPlayer actor,AntennaStore store,AntennaStore.Snapshot next,Supplier<Result> action){
        var frozen=next.copy();
        return stage(actor,new Participant(Store.ANTENNAS,()->NamedOwnership.antennasFromLegacy(AntennaStore.stage02Checkpoint(frozen),PlayerWallet.identities()),()->store.committed(frozen)),action);
    }
    static Result payment(ServerPlayer payer,ServerPlayer payee,UUID tx,long fromRevision,long toRevision,
                          long cents,String comment,long now) {
        thread(payer);
        if(scope(payer).busy())return Result.BUSY;
        if(!MoneyTransfers.available(payer) || !MoneyTransfers.available(payee) || payer.server!=payee.server)
            return Result.WALLET_UNAVAILABLE;
        try {
            var a=PlayerWallet.jsonSnapshot(payer);
            var b=PlayerWallet.jsonSnapshot(payee);
            if(a.revision()!=fromRevision || b.revision()!=toRevision)return Result.CONFLICT;
            if(PlayerWallet.commitPair(payer,a,payee,b,tx,now,cents,comment)!=TransactionCoordinator.Outcome.COMMITTED)
                throw PersistenceRuntime.fatal(new IOException("Unexpected pair outcome"));
            return Result.COMMITTED;
        } catch(IOException|RuntimeException ex) {
            // Once publication of the intent begins the writer stays blocked on every exception.
            PlayerWallet.requireKnownOutcome(ex);
            PlayerWallet.reportFailure("Payment preflight failed",ex);
            if(ex instanceof TransactionCoordinator.PairDurabilityException)return Result.PLAYER_WRITE_FAILED;
            return Result.INVALID_DATA;
        }
    }

    static Result commit(ServerPlayer actor,Map<Integer,ItemStack> changes,long cents,CompoundTag journal,
                         MarketStore market,Market.Ledger next,java.util.function.Consumer<UUID> installMarket){
        thread(actor);if(!PlayerWallet.jsonActive())throw new IllegalStateException("Named transaction without named authority");
        if(cents<0)return Result.BALANCE_LIMIT;
        PlayerProfile expected;Participant participant;
        var txn=UUID.randomUUID();var images=new EnumMap<Store,byte[]>(Store.class);
        try{
            expected=PlayerWallet.jsonSnapshot(actor);participant=scope(actor).consume(actor);
            if(next!=null)images.put(Store.MARKET,NamedOwnership.marketFromLegacy(market.stage02Checkpoint(next,actor.getUUID(),expected.marketReceipt(),txn),PlayerWallet.identities()));
            if(participant!=null)images.put(participant.store(),participant.image().encode());
        }catch(IOException|RuntimeException ex){PlayerWallet.reportFailure("Cannot build named transaction candidate",ex);return Result.INVALID_DATA;}
        // A coordinator exception is NOT a normal refusal: a durable receipt may already select
        // next. 06.3 must install a pre-save fail-stop and recovery lifecycle before activation.
        try{
            var outcome=PlayerWallet.commitJson(actor,expected,changes,cents,journal,txn,images,()->{
                if(next!=null)installMarket.accept(txn);
                if(participant!=null)participant.install().publish();
            });
            if(outcome!=TransactionCoordinator.Outcome.COMMITTED)throw new IOException("Unexpected named commit outcome: "+outcome);
            return Result.COMMITTED;
        }catch(IOException|RuntimeException ex){throw PersistenceRuntime.fatal(ex);}
    }
}
