package com.makar.utopia.shop;

import com.makar.utopia.persistence.player.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** JSON implementation of the PlayerWallet facade. Stage 06.1 is not an activation point.
 * Identity maps bind the current entity object, not durable ownership, to a name session. */
final class Stage03Wallet {
    private final PlayerWalletBackend backend;
    private record Decoded(long revision,CompoundTag journal) {}
    private final Map<ServerPlayer,PlayerWalletBackend.Session> sessions=new IdentityHashMap<>();
    private final Map<PlayerWalletBackend.Session,Decoded> decoded=new IdentityHashMap<>();
    private final Map<PlayerWalletBackend.Session,CompoundTag> boundaries=new IdentityHashMap<>(), savedBoundaries=new IdentityHashMap<>();
    private static CompoundTag decodeTag(TypedNbt.Tag tag)throws IOException{
        var out=new ByteArrayOutputStream();try(var gzip=new GZIPOutputStream(out)){gzip.write(TypedNbt.write(tag));}
        return NbtIo.readCompressed(new ByteArrayInputStream(out.toByteArray()));
    }
    private static TypedNbt.Tag encodeTag(CompoundTag tag)throws IOException{var out=new ByteArrayOutputStream();NbtIo.writeCompressed(tag,out);return InventoryReceipt.compressed(out.toByteArray());}
    Stage03Wallet(PlayerWalletBackend backend){this.backend=Objects.requireNonNull(backend);}
    private static void thread(ServerPlayer p)throws IOException{if(!p.server.isSameThread())throw new IOException("Wrong server thread");}
    private static CompoundTag persisted(ServerPlayer p)throws IOException{
        var forge=p.getPersistentData();
        if(forge.contains(Player.PERSISTED_NBT_TAG)&&!forge.contains(Player.PERSISTED_NBT_TAG,Tag.TAG_COMPOUND))throw new IOException("Malformed PlayerPersisted");
        var data=forge.getCompound(Player.PERSISTED_NBT_TAG);
        for(String key:List.of("UtopiaWalletCents","UtopiaContracts",PlayerWallet.TX))if(data.contains(key))throw new IOException("Legacy wallet still present: "+key);
        for(String key:List.of("utopiaPvpVisit","utopiaPendingHillSpawn","utopiaPendingDeathKit"))if(forge.contains(key))throw new IOException("Legacy boundary still present: "+key);
        return data;
    }
    private static UUID receipt(CompoundTag data)throws IOException{
        if(!data.contains(InventoryReceipt.KEY))return null;
        if(!data.hasUUID(InventoryReceipt.KEY))throw new IOException("Malformed inventory receipt");
        var id=data.getUUID(InventoryReceipt.KEY);if(id.equals(new UUID(0,0)))throw new IOException("Zero inventory receipt");return id;
    }
    static CompoundTag decode(PlayerProfile profile)throws IOException{
        var out=new ByteArrayOutputStream();try(var gzip=new GZIPOutputStream(out)){gzip.write(TypedNbt.write(profile.journal()));}
        var journal=NbtIo.readCompressed(new ByteArrayInputStream(out.toByteArray()));
        if(!PlayerWallet.validJournal(journal))throw new IOException("Invalid gameplay journal");return journal;
    }
    void attach(ServerPlayer p)throws IOException{
        thread(p);if(sessions.containsKey(p))throw new IOException("Player already attached");
        UUID prior=receipt(persisted(p));var s=backend.attach(p.getUUID(),p.getGameProfile().getName());
        try{
            var profile=backend.snapshot(s);PersistenceRuntime.ensureBaseline(p,profile,prior);
            backend.verifyVanilla(s,prior);var journal=decode(profile);var boundary=decodeTag(profile.boundary());
            sessions.put(p,s);decoded.put(s,new Decoded(profile.revision(),journal));boundaries.put(s,boundary);savedBoundaries.put(s,boundary.copy());
            PlayerStatistics.start(p,journal);
        }catch(IOException|RuntimeException ex){PlayerStatistics.stop(p);sessions.remove(p);decoded.remove(s);boundaries.remove(s);savedBoundaries.remove(s);try{backend.detach(s);}catch(IOException cleanup){ex.addSuppressed(cleanup);}throw ex;}
    }
    boolean attached(ServerPlayer p){return sessions.containsKey(p);}
    void detach(ServerPlayer p)throws IOException{
        thread(p);var s=sessions.remove(p);if(s==null)return;PlayerStatistics.stop(p);decoded.remove(s);boundaries.remove(s);savedBoundaries.remove(s);backend.detach(s);
    }
    private PlayerWalletBackend.Session session(ServerPlayer p)throws IOException{
        thread(p);var s=sessions.get(p);if(s==null||!p.getUUID().equals(s.vanillaId())||!p.getGameProfile().getName().equals(s.nickname().spelling()))throw new IOException("Missing verified player session");return s;
    }
    /** Forge Clone may replace the entity for death or returning from the End. Keep the same
     * session/profile; copy only the technical inventory receipt if Forge has not copied it. */
    void transfer(ServerPlayer original,ServerPlayer replacement)throws IOException{
        thread(original);thread(replacement);if(!attached(original))return;
        var s=session(original);backend.snapshot(s);
        if(original==replacement||original.server!=replacement.server||sessions.containsKey(replacement)
                ||!replacement.getUUID().equals(s.vanillaId())||!replacement.getGameProfile().getName().equals(s.nickname().spelling()))throw new IOException("Invalid player clone identity");
        UUID old=receipt(persisted(original));var data=persisted(replacement);UUID next=receipt(data);
        if(next!=null&&!Objects.equals(old,next))throw new IOException("Conflicting clone inventory receipt");
        if(next==null&&old!=null){var copy=data.copy();copy.putUUID(InventoryReceipt.KEY,old);replacement.getPersistentData().put(Player.PERSISTED_NBT_TAG,copy);}
        sessions.remove(original);sessions.put(replacement,s);
        PlayerStatistics.rebind(original,replacement);
    }
    Nickname owner(ServerPlayer p)throws IOException{return session(p).nickname();}
    long balance(ServerPlayer p)throws IOException{return backend.balance(session(p));}
    PlayerProfile snapshot(ServerPlayer p)throws IOException{return backend.snapshot(session(p));}
    CompoundTag journal(ServerPlayer p)throws IOException{
        var s=session(p);var profile=backend.snapshot(s);var cached=decoded.get(s);
        if(cached==null||cached.revision()!=profile.revision()){cached=new Decoded(profile.revision(),decode(profile));decoded.put(s,cached);}
        return cached.journal().copy();
    }
    VerifiedIdentities register(UUID locator,String name,long cents)throws IOException{return backend.register(locator,name,cents);}
    VerifiedIdentities identities()throws IOException{return backend.identities();}
    byte[] namedImage(TransactionCoordinator.Store store)throws IOException{return backend.namedImage(store);}
    void namedCheckpoint(TransactionCoordinator.Store store,byte[] image)throws IOException{backend.namedCheckpoint(store,image);}
    void recoverSafe(VerifiedIdentities.Binding owner,ItemStack replacement,UUID oldToken,byte[] safes,
                     TransactionCoordinator.LivePublication publish)throws IOException {
        backend.recoverSafe(owner,encodeTag(replacement.save(new CompoundTag())),oldToken,safes,publish);
    }
    PlayerProfile offlineProfile(UUID locator)throws IOException{return backend.load(backend.identities().byId(locator).nickname());}
    CompoundTag offlineJournal(UUID locator)throws IOException{return decode(offlineProfile(locator));}
    boolean usable(){return backend.usable();}
    CompoundTag boundary(ServerPlayer p)throws IOException{var s=session(p);backend.snapshot(s);return boundaries.get(s);}
    void flushBoundary(ServerPlayer p)throws IOException{
        var s=session(p);backend.snapshot(s);if(!boundaries.get(s).equals(savedBoundaries.get(s)))commitBoundary(p,Map.of());
    }
    void flushBeforeSave(ServerPlayer p)throws IOException{
        var s=session(p);backend.snapshot(s);if(!boundaries.get(s).equals(savedBoundaries.get(s))||PlayerStatistics.dirty(p)&&p.containerMenu==p.inventoryMenu&&p.inventoryMenu.getCarried().isEmpty())commitBoundary(p,Map.of());
    }
    void commitBoundary(ServerPlayer p,Map<Integer,ItemStack> changes)throws IOException{
        var expected=snapshot(p);if(commit(p,expected,expected.balanceCents(),journal(p),UUID.randomUUID(),changes,Map.of(),()->{})!=TransactionCoordinator.Outcome.COMMITTED)throw new IOException("Boundary commit not confirmed");
    }
    ProfileAdministration administration(){return new ProfileAdministration(backend,InfoStats::cash,Market::adminPublication,PersistenceRuntime::poison,this::prepareAdministration);}
    private ProfileAdministration.LiveCommit prepareAdministration(VerifiedIdentities.Binding binding,PlayerProfile before,
            PlayerProfile next,UUID txn,Map<TransactionCoordinator.Store,byte[]> globals)throws IOException{
        ServerPlayer player=null;
        for(var entry:sessions.entrySet())if(entry.getValue().vanillaId().equals(binding.vanillaId())){player=entry.getKey();break;}
        if(player==null||!player.isAlive()||player.hasDisconnected()||player.server.getPlayerList().getPlayer(binding.vanillaId())!=player
                ||!PersistenceRuntime.registered(player.getGameProfile())||player.containerMenu!=player.inventoryMenu
                ||!player.inventoryMenu.getCarried().isEmpty())throw new IOException("Online target must be alive, verified and outside containers with empty cursor");
        if(!Market.consistent(player))throw new IOException("Market/online profile receipt mismatch");
        var side=prepare(player,before,next,txn);
        var market=Market.adminOnlinePublication(binding.vanillaId(),before,txn,globals);
        verify(side);
        return ()->{
            verify(side);
            var part=side.participant();
            return backend.commit(part.session(),txn,part.prior(),before,next,part.image(),globals,()->{
                verify(side);install(side);market.publish();
            });
        };
    }
    /** Only the unified transaction path may call this, with validated candidates. Callback
     * may publish precomputed RAM state only, and must not read the wallet while WAL is pending. */
    TransactionCoordinator.Outcome commit(ServerPlayer p,PlayerProfile expected,long cents,CompoundTag journal,UUID txn,
            Map<Integer,ItemStack> changes,Map<TransactionCoordinator.Store,byte[]> globals,
            TransactionCoordinator.LivePublication installStores)throws IOException{
        var session=session(p);Objects.requireNonNull(installStores);receipt(persisted(p));
        var statisticsJournal=PlayerStatistics.merge(p,journal);
        PlayerStatistics.balance(statisticsJournal,expected.balanceCents(),cents);
        var candidate=Stage02TransactionImages.nextProfile(expected,cents,statisticsJournal,txn,globals.keySet());
        var boundary=boundaries.get(session).copy();
        var next=PlayerProfile.decode(new PlayerProfile(candidate.username(),candidate.revision(),candidate.balanceCents(),candidate.journal(),candidate.marketReceipt(),encodeTag(boundary)).encode());
        // Validate and decode before prepare. No fallible decode or I/O after commit.
        var nextJournal=decode(next);
        var frozen=new HashMap<Integer,ItemStack>();var originals=new HashMap<Integer,CompoundTag>();
        for(var e:changes.entrySet()){
            if(e.getKey()==null||e.getKey()<0||e.getKey()>=p.getInventory().getContainerSize()||e.getValue()==null)throw new IOException("Invalid planned slot");
            var copy=com.makar.utopia.inventory.InventoryPlan.freezeStack(e.getValue());
            frozen.put(e.getKey(),copy);
            originals.put(e.getKey(),p.getInventory().getItem(e.getKey()).save(new CompoundTag()));
        }
        var image=Stage02InventoryImage.build(p,session.nickname(),txn,frozen);
        var result=backend.commit(session,txn,image.priorReceipt(),expected,next,image.image(),globals,()->{
            var data=persisted(p);
            if(!boundary.equals(boundaries.get(session)))throw new IOException("Boundary changed during commit");
            if(!Objects.equals(receipt(data),image.priorReceipt()))throw new IOException("Live receipt changed");
            for(var e:originals.entrySet())if(!e.getValue().equals(p.getInventory().getItem(e.getKey()).save(new CompoundTag())))throw new IOException("Live inventory changed");
            var updated=data.copy();updated.putUUID(InventoryReceipt.KEY,txn);p.getPersistentData().put(Player.PERSISTED_NBT_TAG,updated);frozen.forEach(p.getInventory()::setItem);p.getInventory().setChanged();installStores.publish();
        });
        // The frozen profile has the same revision and typed journal as the validated candidate.
        // No post-commit I/O or checked exception is introduced by this cache update.
        if(result==TransactionCoordinator.Outcome.COMMITTED){decoded.put(session,new Decoded(next.revision(),nextJournal));savedBoundaries.put(session,boundary);PlayerStatistics.committed(p);}
        return result;
    }
    private record Prepared(ServerPlayer player,PlayerWalletBackend.Participant participant,
                            Decoded decoded,CompoundTag persisted,CompoundTag publication) {}

    private Prepared prepare(ServerPlayer p,PlayerProfile old,PlayerProfile next,UUID tx)throws IOException {
        var s=session(p);
        if(!backend.snapshot(s).equals(old))throw new IOException("Stale payment profile");
        var journal=new Decoded(next.revision(),decode(next));
        var before=persisted(p).copy();
        var image=Stage02InventoryImage.build(p,s.nickname(),tx,Map.of());
        if(!Objects.equals(receipt(before),image.priorReceipt()))throw new IOException("Stale live pair receipt");
        var after=before.copy();
        after.putUUID(InventoryReceipt.KEY,tx);
        var participant=new PlayerWalletBackend.Participant(s,old,next,image.priorReceipt(),image.image());
        return new Prepared(p,participant,journal,before,after);
    }

    private void verify(Prepared side)throws IOException {
        if(session(side.player)!=side.participant.session() || !side.persisted.equals(persisted(side.player)))
            throw new IOException("Pair session or live receipt changed");
    }
    private void install(Prepared side) {
        side.player.getPersistentData().put(Player.PERSISTED_NBT_TAG,side.publication);
        decoded.put(side.participant.session(),side.decoded);
    }

    TransactionCoordinator.Outcome commitPair(ServerPlayer payer,PlayerProfile from,ServerPlayer payee,PlayerProfile to,
                                               UUID tx,long now,long cents,String comment)throws IOException {
        var plan=PaymentHistory.plan(from,to,tx,now,cents,comment);
        var a=prepare(payer,from,plan.debit(),tx);
        var b=prepare(payee,to,plan.credit(),tx);
        verify(a);
        verify(b);
        if(!MoneyTransfers.available(payer) || !MoneyTransfers.available(payee))
            throw new IOException("Payment session unavailable");
        // Preserve the saved boundary and any independently dirty live boundary. No slot mutation.
        return backend.commitPair(tx,a.participant,b.participant,()->{
            verify(a);
            verify(b);
            install(a);
            install(b);
        });
    }

    void close()throws IOException{backend.close();sessions.clear();decoded.clear();boundaries.clear();savedBoundaries.clear();}
}
