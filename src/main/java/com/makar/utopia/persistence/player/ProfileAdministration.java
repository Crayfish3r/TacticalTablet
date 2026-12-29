package com.makar.utopia.persistence.player;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Maintenance backend for a stopped, migrated copy of a world. Never use concurrently with
 * the Minecraft server. Future server command gateway must supply a live adapter for online actors. */
public final class ProfileAdministration {
    public record Operator(String name,int level) {
        public Operator {if(name==null||name.isBlank()||name.length()>64||name.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Invalid operator");}
    }
    public record Info(String username,long revision,long balanceCents,Map<String,Integer> reputation,boolean online){}
    public record AuditStatus(int pending){}
    public record RenamePreview(int profilesChanged,int profilesScanned,boolean executable){}
    private static final Set<String> STATIONS=Set.of("HILL","MEDICAL","MARKET");
    private final PlayerWalletBackend wallet;
    private final NamedOwnership.CashObserver cashObserver;
    @FunctionalInterface public interface LivePrepare{TransactionCoordinator.LivePublication prepare(UUID locator,PlayerProfile before,UUID txn,Map<TransactionCoordinator.Store,byte[]> globals)throws IOException;}
    private final LivePrepare livePrepare;
    @FunctionalInterface public interface LiveCommit { TransactionCoordinator.Outcome commit() throws IOException; }
    @FunctionalInterface public interface OnlinePrepare { LiveCommit prepare(VerifiedIdentities.Binding binding,PlayerProfile before,PlayerProfile next,UUID txn,Map<TransactionCoordinator.Store,byte[]> globals)throws IOException; }
    private final OnlinePrepare onlinePrepare;
    private final java.util.function.Consumer<Exception> uncertain;
    public ProfileAdministration(PlayerWalletBackend wallet,NamedOwnership.CashObserver cashObserver){this(wallet,cashObserver,(id,before,txn,images)->()->{},failure->{});}
    public ProfileAdministration(PlayerWalletBackend wallet,NamedOwnership.CashObserver cashObserver,LivePrepare livePrepare,java.util.function.Consumer<Exception> uncertain){this(wallet,cashObserver,livePrepare,uncertain,(binding,before,next,txn,globals)->{throw new IOException("Online adapter unavailable");});}
    public ProfileAdministration(PlayerWalletBackend wallet,NamedOwnership.CashObserver cashObserver,LivePrepare livePrepare,java.util.function.Consumer<Exception> uncertain,OnlinePrepare onlinePrepare){this.wallet=Objects.requireNonNull(wallet);this.cashObserver=Objects.requireNonNull(cashObserver);this.livePrepare=Objects.requireNonNull(livePrepare);this.uncertain=Objects.requireNonNull(uncertain);this.onlinePrepare=Objects.requireNonNull(onlinePrepare);}
    private static void authorize(Operator op)throws IOException{if(op==null||op.level()<4)throw new IOException("OP level 4 required");}
    public static long parseCents(String input)throws IOException{
        if(input==null||input.length()>22||!input.matches("[0-9]+(?:\\.[0-9]{1,2})?"))throw new IOException("Use nonnegative dollars, up to 2 decimals, dot separator");
        try{return new java.math.BigDecimal(input).movePointRight(2).longValueExact();}catch(ArithmeticException ex){throw new IOException("Balance overflow",ex);}
    }
    private static String reason(String reason)throws IOException{if(reason==null||reason.isBlank()||reason.length()>160||reason.chars().anyMatch(Character::isISOControl))throw new IOException("Reason required (max 160 chars)");return reason;}
    public Info info(Operator op,Nickname name)throws IOException{
        authorize(op);var p=wallet.load(name);var reps=new TreeMap<String,Integer>();for(String station:STATIONS){var t=TypedNbt.get(p.journal(),"rep_"+station);reps.put(station,t==null?0:(int)TypedNbt.number(t,3));}
        return new Info(p.username().spelling(),p.revision(),p.balanceCents(),Map.copyOf(reps),wallet.online(name));
    }
    public void validate(Operator op,Nickname name)throws IOException{authorize(op);wallet.load(name);}
    public void backup(Operator op,Nickname name)throws IOException{authorize(op);ensureAuditClean();wallet.coordinator().backupProfile(wallet.load(name));}
    public UUID balance(Operator op,Nickname name,long cents,String reason)throws IOException{
        authorize(op);if(cents<0)throw new IOException("Negative balance");return change(op,name,"balanceCents",cents,reason);
    }
    public UUID adjustBalance(Operator op,Nickname name,long cents,boolean add,String reason)throws IOException{
        authorize(op);if(cents<=0)throw new IOException("Positive adjustment required");
        long before=wallet.load(name).balanceCents();
        final long after;try{after=PlayerStatisticsData.adjustBalance(before,cents,add);}catch(IllegalArgumentException ex){throw new IOException("Balance limit or insufficient funds",ex);}
        return balance(op,name,after,reason);
    }
    public UUID reputation(Operator op,Nickname name,String station,int value,String reason)throws IOException{
        authorize(op);if(!STATIONS.contains(station)||value<0)throw new IOException("Invalid station/reputation");return change(op,name,"rep_"+station,value,reason);
    }
    private void ensureAuditClean()throws IOException{if(!wallet.coordinator().pendingAdminAudit().isEmpty())throw new IOException("Unresolved administrative audit; recover before changes");}
    private UUID change(Operator op,Nickname name,String field,long value,String why)throws IOException{
        why=reason(why);ensureAuditClean();boolean online=wallet.online(name);var binding=online?wallet.identities().byName(name):wallet.offline(name);var old=wallet.load(name);
        boolean balance=field.equals("balanceCents");var journal=new LinkedHashMap<>(TypedNbt.children(old.journal()));
        var previousTag=journal.get(field);long previous=balance?old.balanceCents():previousTag==null?0:TypedNbt.number(previousTag,3);
        if(previous==value)throw new IOException("No change");if(!balance)journal.put(field,new TypedNbt.Tag(3,(int)value));
        var txn=UUID.randomUUID();var participants=balance?Set.of(TransactionCoordinator.Store.MARKET):Set.<TransactionCoordinator.Store>of();
        var next=wallet.next(old,balance?value:old.balanceCents(),TypedNbt.compound(journal),txn,participants);
        var coordinator=wallet.coordinator();long now=System.currentTimeMillis();
        var globals=balance?Map.of(TransactionCoordinator.Store.MARKET,NamedOwnership.balanceMarket(coordinator.marketImage(),old,value,txn,now,cashObserver)):Map.<TransactionCoordinator.Store,byte[]>of();
        var audit=new LinkedHashMap<String,Object>();audit.put("txn",txn.toString());audit.put("operator",op.name());audit.put("username",old.username().spelling());audit.put("time",now);audit.put("reason",why);audit.put("field",field);audit.put("old",previous);audit.put("new",value);audit.put("revisionBefore",old.revision());audit.put("revisionAfter",next.revision());audit.put("beforeHash",PlayerDataStore.hash(old.encode()));audit.put("afterHash",PlayerDataStore.hash(next.encode()));
        // The live server validates the candidate and freezes RAM publication BEFORE intent.
        final LiveCommit commit;
        if(online)commit=Objects.requireNonNull(onlinePrepare.prepare(binding,old,next,txn,globals));
        else {
            var image=coordinator.vanillaImage(binding.vanillaId());UUID prior=InventoryReceipt.read(image,binding.vanillaId());
            byte[] vanilla=receiptImage(image,txn);
            var publish=Objects.requireNonNull(livePrepare.prepare(binding.vanillaId(),old,txn,globals));
            commit=()->wallet.commitBound(binding,txn,prior,old,next,vanilla,globals,publish);
        }
        try{
            coordinator.auditWrite(txn,false,StrictJson.encode(audit));
            var result=commit.commit();
            if(result!=TransactionCoordinator.Outcome.COMMITTED)throw new IOException("Administrative commit not confirmed");
            finish(txn,"COMMITTED");return txn;
        }catch(IOException|RuntimeException ex){uncertain.accept(ex);throw ex;}
    }
    static byte[] receiptImage(byte[] old,UUID txn)throws IOException{
        var root=new LinkedHashMap<>(TypedNbt.children(InventoryReceipt.compressed(old)));var forge=new LinkedHashMap<String,TypedNbt.Tag>();
        if(root.containsKey("ForgeData"))forge.putAll(TypedNbt.children(root.get("ForgeData")));
        var persisted=new LinkedHashMap<String,TypedNbt.Tag>();if(forge.containsKey("PlayerPersisted"))persisted.putAll(TypedNbt.children(forge.get("PlayerPersisted")));
        for(String key:List.of("UtopiaWalletCents","UtopiaContracts","UtopiaMarketTxn"))if(persisted.containsKey(key))throw new IOException("Legacy wallet still present");
        for(String key:PlayerProfile.BOUNDARY_KEYS)if(forge.containsKey(key))throw new IOException("Legacy boundary state still present");
        persisted.put(InventoryReceipt.KEY,PlayerWalletBackend.uuidTag(txn));forge.put("PlayerPersisted",TypedNbt.compound(persisted));root.put("ForgeData",TypedNbt.compound(forge));
        var b=new ByteArrayOutputStream();try(var gzip=new GZIPOutputStream(b)){gzip.write(TypedNbt.write(TypedNbt.compound(root)));}return b.toByteArray();
    }
    private void finish(UUID txn,String status)throws IOException{wallet.coordinator().auditWrite(txn,true,StrictJson.encode(Map.of("txn",txn.toString(),"result",status,"time",System.currentTimeMillis())));}
    public AuditStatus audit(Operator op)throws IOException{authorize(op);return new AuditStatus(wallet.coordinator().pendingAdminAudit().size());}
    /** Call only after coordinator.recover(), before gameplay can advance any profile. */
    public int recoverAudit(Operator op)throws IOException{
        authorize(op);int n=0;for(var e:wallet.coordinator().pendingAdminAudit().entrySet()){
            var intent=StrictJson.object(StrictJson.parse(e.getValue()));var name=new Nickname(StrictJson.string(intent.get("username")));wallet.offline(name);var p=wallet.load(name);String hash=PlayerDataStore.hash(p.encode());
            String result;if(hash.equals(StrictJson.string(intent.get("beforeHash")))&&p.revision()==StrictJson.integer(intent.get("revisionBefore")))result="ABORTED";
            else if(hash.equals(StrictJson.string(intent.get("afterHash")))&&p.revision()==StrictJson.integer(intent.get("revisionAfter")))result="COMMITTED";
            else throw new IOException("Cannot resolve audit generation: "+e.getKey());
            finish(e.getKey(),result);n++;
        }return n;
    }
    public RenamePreview rename(Operator op,Nickname from,Nickname to)throws IOException{
        authorize(op);ensureAuditClean();wallet.offline(from);if(wallet.online(to))throw new IOException("Target online");var c=wallet.coordinator();var all=c.allProfiles();
        var plan=NamedOwnership.previewRename(from,to,all,c.marketImage(),c.safeImage(),c.antennaImage());int changed=0;for(int i=0;i<all.size();i++)if(!all.get(i).equals(plan.profiles().get(i)))changed++;
        return new RenamePreview(changed,all.size(),false); // NEVER execute rename until complete cross-reference migration.
    }
}
