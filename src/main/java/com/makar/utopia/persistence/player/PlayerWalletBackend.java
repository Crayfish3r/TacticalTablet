package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.util.*;

/** Name-keyed backend. The verified mapping locates vanilla files; it is not the profile key.
 * One server-thread session per canonical nickname; snapshots advance only after commit. */
public final class PlayerWalletBackend {
    private final TransactionCoordinator coordinator;
    private VerifiedIdentities identities;
    private final Thread owner=Thread.currentThread();
    private final Map<String,Session> sessions=new HashMap<>();
    private boolean closed;
    public static final class Session {
        private final VerifiedIdentities.Binding binding;
        private PlayerProfile current;
        private Session(VerifiedIdentities.Binding binding,PlayerProfile current){this.binding=binding;this.current=current;}
        public Nickname nickname(){return binding.nickname();}
        public UUID vanillaId(){return binding.vanillaId();}
    }
    public PlayerWalletBackend(TransactionCoordinator coordinator,VerifiedIdentities identities){this.coordinator=Objects.requireNonNull(coordinator);this.identities=Objects.requireNonNull(identities);}
    private void thread()throws IOException{if(closed||Thread.currentThread()!=owner)throw new IOException("Closed wallet backend or wrong server thread");}
    public Session attach(UUID serverId,String serverName)throws IOException{
        thread();var b=identities.verifySession(serverId,serverName);if(sessions.containsKey(b.nickname().key()))throw new IOException("Duplicate online nickname");
        var profile=load(b.nickname());
        var session=new Session(b,profile);sessions.put(b.nickname().key(),session);return session;
    }
    public void detach(Session session)throws IOException{
        check(session);sessions.remove(session.nickname().key());
        coordinator.unloadProfile(session.nickname());
    }
    private void check(Session session)throws IOException{thread();if(session==null||sessions.get(session.nickname().key())!=session)throw new IOException("Inactive/stale session");}
    public boolean online(Nickname name)throws IOException{thread();return sessions.containsKey(name.key());}
    private PlayerProfile validated(Nickname name,PlayerProfile p)throws IOException{
        if(!p.username().equals(name))throw new IOException("Canonical profile differs");
        NamedOwnership.validateProfile(p);
        for(String field:List.of("contacts","peopleBlocks")){
            var links=TypedNbt.get(p.journal(),field);
            if(links!=null)for(String key:TypedNbt.children(links).keySet())
                if(!identities.keys().contains(key))throw new IOException("Unresolved contact identity: "+key);
        }
        return p;
    }
    public PlayerProfile load(Nickname name)throws IOException{
        thread();var b=identities.byName(name);var s=sessions.get(b.nickname().key());
        if(s!=null)return snapshot(s);
        // Offline reads and reconnect must not reuse a cache from an older session.
        coordinator.unloadProfile(b.nickname());
        try{return validated(b.nickname(),coordinator.load(b.nickname()));}
        finally{coordinator.unloadProfile(b.nickname());}
    }
    public PlayerProfile snapshot(Session session)throws IOException{check(session);coordinator.checkCachedRead();return session.current;}
    public long balance(Session session)throws IOException{return snapshot(session).balanceCents();}
    public TypedNbt.Tag journal(Session session)throws IOException{return snapshot(session).journal();}
    /** Login-only check; no I/O on ordinary balance/journal/receipt reads. No recreation of a missing .dat. */
    public void verifyVanilla(Session session,UUID liveReceipt)throws IOException{
        check(session);byte[] image=coordinator.vanillaImage(session.vanillaId());
        if(!Objects.equals(liveReceipt,InventoryReceipt.read(image,session.vanillaId())))throw new IOException("Live/vanilla inventory receipt mismatch");
        var root=InventoryReceipt.compressed(image);var forge=TypedNbt.get(root,"ForgeData");
        if(forge==null)return;
        for(String key:PlayerProfile.BOUNDARY_KEYS)if(TypedNbt.get(forge,key)!=null)throw new IOException("Legacy boundary data still present: "+key);
        var persisted=TypedNbt.get(forge,"PlayerPersisted");
        if(persisted!=null)for(String key:List.of("UtopiaWalletCents","UtopiaContracts","UtopiaMarketTxn"))if(TypedNbt.get(persisted,key)!=null)throw new IOException("Legacy wallet still present: "+key);
    }
    public PlayerProfile next(PlayerProfile old,long cents,TypedNbt.Tag journal,UUID txn,Set<TransactionCoordinator.Store> stores)throws IOException{
        thread();if(old.revision()==Long.MAX_VALUE||cents<0||txn==null)throw new IOException("Invalid wallet transition");
        var j=new LinkedHashMap<>(TypedNbt.children(journal));
        if(stores.contains(TransactionCoordinator.Store.SAFES))j.put("safeTxn054",uuidTag(txn));
        if(stores.contains(TransactionCoordinator.Store.ANTENNAS))j.put("antennaTxn",uuidTag(txn));
        var p=new PlayerProfile(old.username(),old.revision()+1,cents,TypedNbt.compound(j),stores.contains(TransactionCoordinator.Store.MARKET)?txn:old.marketReceipt(),old.boundary());
        NamedOwnership.validateProfile(p);return PlayerProfile.decode(p.encode());
    }
    static TypedNbt.Tag uuidTag(UUID id){long a=id.getMostSignificantBits(),b=id.getLeastSignificantBits();return new TypedNbt.Tag(11,List.of((int)(a>>>32),(int)a,(int)(b>>>32),(int)b));}
    public TransactionCoordinator.Outcome commit(Session session,UUID txn,UUID prior,PlayerProfile expected,PlayerProfile next,byte[] vanilla,Map<TransactionCoordinator.Store,byte[]> globals,TransactionCoordinator.LivePublication publish)throws IOException{
        check(session);if(!expected.username().equals(session.nickname())||!snapshot(session).equals(expected))throw new IOException("Stale/wrong session snapshot");
        // Freeze before prepare; cache publication after COMMITTED cannot itself require disk I/O.
        var frozen=PlayerProfile.decode(next.encode());
        var result=commitCandidate(session.binding,txn,prior,expected,frozen,vanilla,globals,publish);
        if(result==TransactionCoordinator.Outcome.COMMITTED)session.current=frozen;
        return result;
    }
    /** Pair candidates use two active bindings under the same coordinator lock. */
    public record Participant(Session session,PlayerProfile expected,PlayerProfile next,UUID prior,byte[] image) {}

    private Participant freeze(Participant part)throws IOException {
        var s=part.session;
        if(!snapshot(s).equals(part.expected) || !s.nickname().equals(part.expected.username())
                || !identities.verifySession(s.vanillaId(),s.nickname().spelling()).equals(s.binding))
            throw new IOException("Wrong or stale pair session");
        var next=validated(s.nickname(),PlayerProfile.decode(part.next.encode()));
        for(var row:PaymentHistory.read(part.expected))
            if(!identities.byName(row.peer()).nickname().equals(row.peer()))
                throw new IOException("Unverified payment history identity");
        return new Participant(s,part.expected,next,part.prior,part.image.clone());
    }

    public TransactionCoordinator.Outcome commitPair(UUID tx,Participant payer,Participant payee,
                                                       TransactionCoordinator.LivePublication install)throws IOException {
        var a=freeze(payer);
        var b=freeze(payee);
        if(a.session==b.session || a.session.vanillaId().equals(b.session.vanillaId()))
            throw new IOException("Pair requires distinct owners");
        Objects.requireNonNull(install);
        return coordinator.commitPair(tx,a,b,()->{
            // The coordinator still blocks all wallet reads and saves until both caches are installed.
            install.publish();
            a.session.current=a.next;
            b.session.current=b.next;
        });
    }

    TransactionCoordinator.Outcome commitBound(VerifiedIdentities.Binding binding,UUID txn,UUID prior,PlayerProfile expected,PlayerProfile next,byte[] vanilla,Map<TransactionCoordinator.Store,byte[]> globals,TransactionCoordinator.LivePublication publish)throws IOException{
        thread();if(online(binding.nickname()))throw new IOException("Online profile requires live session commit");
        return commitCandidate(binding,txn,prior,expected,next,vanilla,globals,publish);
    }
    private TransactionCoordinator.Outcome commitCandidate(VerifiedIdentities.Binding binding,UUID txn,UUID prior,PlayerProfile expected,PlayerProfile next,byte[] vanilla,Map<TransactionCoordinator.Store,byte[]> globals,TransactionCoordinator.LivePublication publish)throws IOException{
        thread();if(!identities.byName(binding.nickname()).equals(binding)||!binding.nickname().equals(expected.username()))throw new IOException("Wrong identity binding");
        validated(binding.nickname(),next);
        if(globals.containsKey(TransactionCoordinator.Store.MARKET)&&!NamedOwnership.namedMarket(globals.get(TransactionCoordinator.Store.MARKET)))throw new IOException("Legacy market image forbidden");
        if(globals.containsKey(TransactionCoordinator.Store.SAFES)&&NamedOwnership.safeVersion(globals.get(TransactionCoordinator.Store.SAFES))<3)throw new IOException("Legacy safe image forbidden");
        if(globals.containsKey(TransactionCoordinator.Store.ANTENNAS)&&NamedOwnership.antennaVersion(globals.get(TransactionCoordinator.Store.ANTENNAS))!=2)throw new IOException("Legacy antenna image forbidden");
        return coordinator.commit(txn,binding.vanillaId(),prior,expected,next,vanilla,globals,publish);
    }
    VerifiedIdentities.Binding offline(Nickname name)throws IOException{thread();if(online(name))throw new IOException("Online profile requires live transaction adapter");return identities.byName(name);}
    /** Issue one replacement into a free main slot, preserving all other offline NBT and receipts. */
    public void recoverSafe(VerifiedIdentities.Binding owner,TypedNbt.Tag replacement,UUID oldToken,
                            byte[] safes,TransactionCoordinator.LivePublication publish)throws IOException {
        if(!offline(owner.nickname()).equals(owner))throw new IOException("Wrong safe owner");
        var old=load(owner.nickname());
        if(TypedNbt.get(old.journal(),StaffCheckpoint.KEY)!=null)throw new IOException("Pending staff restoration");
        UUID txn=UUID.randomUUID();
        byte[] before=coordinator.vanillaImage(owner.vanillaId());
        UUID prior=InventoryReceipt.read(before,owner.vanillaId());
        var root=new LinkedHashMap<>(TypedNbt.children(InventoryReceipt.compressed(ProfileAdministration.receiptImage(before,txn))));
        var inventory=new ArrayList<>(((TypedNbt.Sequence)root.get("Inventory").value()).elements());
        var occupied=new BitSet();
        for(var stack:inventory){
            int slot=(int)TypedNbt.number(TypedNbt.get(stack,"Slot"),1)&255;
            if(occupied.get(slot)||slot>=36&&(slot<100||slot>103)&&slot!=150)throw new IOException("Invalid inventory slot");
            occupied.set(slot);
            var tag=TypedNbt.get(stack,"tag");
            if(tag==null)continue;
            var token=TypedNbt.get(tag,"UtopiaSafeToken");
            if(token==null)token=TypedNbt.get(tag,"UtopiaSafeId");
            if(token!=null&&oldToken.equals(TypedNbt.uuid(token)))throw new IOException("Safe already in inventory");
        }
        int free=occupied.nextClearBit(0);
        if(free>=36)throw new IOException("Inventory full");
        var item=new LinkedHashMap<>(TypedNbt.children(replacement));
        if(!"utopia:player_safe".equals(item.get("id").value())||TypedNbt.number(item.get("Count"),1)!=1)
            throw new IOException("Invalid replacement");
        item.put("Slot",new TypedNbt.Tag(1,free));
        inventory.add(TypedNbt.compound(item));
        root.put("Inventory",new TypedNbt.Tag(9,new TypedNbt.Sequence(10,inventory)));
        var bytes=new java.io.ByteArrayOutputStream();
        try(var gzip=new java.util.zip.GZIPOutputStream(bytes)){gzip.write(TypedNbt.write(TypedNbt.compound(root)));}
        var globals=Map.of(TransactionCoordinator.Store.SAFES,safes);
        var next=next(old,old.balanceCents(),old.journal(),txn,globals.keySet());
        if(commitBound(owner,txn,prior,old,next,bytes.toByteArray(),globals,publish)!=TransactionCoordinator.Outcome.COMMITTED)
            throw new IOException("Recovery not committed");
    }

    public VerifiedIdentities register(UUID locator,String name,long cents)throws IOException{
        thread();identities=coordinator.register(identities,locator,name,cents);return identities;
    }
    public VerifiedIdentities identities()throws IOException{thread();return identities;}
    public byte[] namedImage(TransactionCoordinator.Store store)throws IOException{
        thread();return switch(store){case MARKET->coordinator.marketImage();case SAFES->coordinator.safeImage();case ANTENNAS->coordinator.antennaImage();};
    }
    public void namedCheckpoint(TransactionCoordinator.Store store,byte[] image)throws IOException{
        thread();if(coordinator.checkpoint(store,image,()->{})!=TransactionCoordinator.Outcome.COMMITTED)throw new IOException("Standalone checkpoint not committed");
    }
    public boolean usable(){return !closed&&coordinator.usableOnOwnerThread();}
    TransactionCoordinator coordinator(){return coordinator;}
    /** Called by the eventual server owner. Never recover, commit or save at shutdown. */
    public void close()throws IOException{thread();closed=true;sessions.clear();coordinator.close();}
}
