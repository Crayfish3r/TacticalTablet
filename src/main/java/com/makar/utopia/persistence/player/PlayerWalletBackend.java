package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.util.*;

/** Name-keyed backend for the PlayerWallet facade. The lifecycle must supply verified launcher bindings.
 * No direct PlayerDataStore writes, implicit creation, or live registration. */
public final class PlayerWalletBackend {
    private final TransactionCoordinator coordinator;
    private final VerifiedIdentities identities;
    private final Thread owner=Thread.currentThread();
    private final Map<String,Session> sessions=new HashMap<>();
    public static final class Session {
        private final VerifiedIdentities.Binding binding;
        private Session(VerifiedIdentities.Binding binding){this.binding=binding;}
        public Nickname nickname(){return binding.nickname();}
        public UUID vanillaId(){return binding.vanillaId();}
    }
    public PlayerWalletBackend(TransactionCoordinator coordinator,VerifiedIdentities identities){this.coordinator=Objects.requireNonNull(coordinator);this.identities=Objects.requireNonNull(identities);}
    private void thread()throws IOException{if(Thread.currentThread()!=owner)throw new IOException("Wrong server thread");}
    public Session attach(UUID serverId,String serverName)throws IOException{
        thread();var b=identities.verifySession(serverId,serverName);if(sessions.containsKey(b.nickname().key()))throw new IOException("Duplicate online nickname");
        var profile=load(b.nickname());if(!profile.username().equals(b.nickname()))throw new IOException("Canonical profile differs");
        var session=new Session(b);sessions.put(b.nickname().key(),session);return session;
    }
    public void detach(Session session)throws IOException{check(session);sessions.remove(session.nickname().key());}
    private void check(Session session)throws IOException{thread();if(session==null||sessions.get(session.nickname().key())!=session)throw new IOException("Inactive/stale session");}
    public boolean online(Nickname name)throws IOException{thread();return sessions.containsKey(name.key());}
    public PlayerProfile load(Nickname name)throws IOException{thread();var b=identities.byName(name);var p=coordinator.load(b.nickname());if(!p.username().equals(b.nickname()))throw new IOException("Canonical profile differs");NamedOwnership.validateProfile(p);var contacts=TypedNbt.get(p.journal(),"contacts");if(contacts!=null)for(String key:TypedNbt.children(contacts).keySet())if(!identities.keys().contains(key))throw new IOException("Unresolved contact identity: "+key);return p;}
    public PlayerProfile snapshot(Session session)throws IOException{check(session);return load(session.nickname());}
    public long balance(Session session)throws IOException{return snapshot(session).balanceCents();}
    public TypedNbt.Tag journal(Session session)throws IOException{return snapshot(session).journal();}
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
        check(session);if(!expected.username().equals(session.nickname())||!snapshot(session).equals(expected))throw new IOException("Stale/wrong session snapshot");return commitBound(session.binding,txn,prior,expected,next,vanilla,globals,publish);
    }
    TransactionCoordinator.Outcome commitBound(VerifiedIdentities.Binding binding,UUID txn,UUID prior,PlayerProfile expected,PlayerProfile next,byte[] vanilla,Map<TransactionCoordinator.Store,byte[]> globals,TransactionCoordinator.LivePublication publish)throws IOException{
        thread();if(!identities.byName(binding.nickname()).equals(binding)||!binding.nickname().equals(expected.username()))throw new IOException("Wrong identity binding");
        NamedOwnership.validateProfile(next);var contacts=TypedNbt.get(next.journal(),"contacts");if(contacts!=null)for(String key:TypedNbt.children(contacts).keySet())if(!identities.keys().contains(key))throw new IOException("Unresolved contact identity: "+key);
        if(globals.containsKey(TransactionCoordinator.Store.MARKET)&&!NamedOwnership.namedMarket(globals.get(TransactionCoordinator.Store.MARKET)))throw new IOException("Legacy market image forbidden");
        if(globals.containsKey(TransactionCoordinator.Store.SAFES)&&NamedOwnership.safeVersion(globals.get(TransactionCoordinator.Store.SAFES))!=3)throw new IOException("Legacy safe image forbidden");
        if(globals.containsKey(TransactionCoordinator.Store.ANTENNAS)&&NamedOwnership.antennaVersion(globals.get(TransactionCoordinator.Store.ANTENNAS))!=2)throw new IOException("Legacy antenna image forbidden");
        return coordinator.commit(txn,binding.vanillaId(),prior,expected,next,vanilla,globals,publish);
    }
    VerifiedIdentities.Binding offline(Nickname name)throws IOException{thread();if(online(name))throw new IOException("Online profile requires live transaction adapter");return identities.byName(name);}
    TransactionCoordinator coordinator(){return coordinator;}
}
