package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.util.*;

/** Detached snapshot: all NBT is copied/validated by the codec before entering the cache. */
public record PlayerProfile(Nickname username,long revision,long balanceCents,TypedNbt.Tag journal,
                            UUID marketReceipt,TypedNbt.Tag boundary) {
    public static final int SCHEMA=1;
    static final Set<String> BOUNDARY_KEYS=Set.of("utopiaPvpVisit","utopiaPendingHillSpawn","utopiaPendingDeathKit");
    public PlayerProfile {
        Objects.requireNonNull(username); Objects.requireNonNull(journal); Objects.requireNonNull(boundary);
        if(revision<0||balanceCents<0)throw new IllegalArgumentException("Negative revision or balance");
    }
    public byte[] encode()throws IOException{
        var root=new LinkedHashMap<String,Object>();root.put("schemaVersion",SCHEMA);root.put("username",username.spelling());root.put("revision",revision);
        root.put("economy",Map.of("balanceCents",balanceCents));root.put("journal",TypedNbt.json(journal));
        root.put("marketReceipt",marketReceipt==null?null:marketReceipt.toString());root.put("boundary",TypedNbt.json(boundary));
        byte[] bytes=StrictJson.encode(root);decode(bytes);return bytes;
    }
    public static PlayerProfile decode(byte[] bytes)throws IOException{
        var m=StrictJson.object(StrictJson.parse(bytes));StrictJson.keys(m,"schemaVersion","username","revision","economy","journal","marketReceipt","boundary");
        if(StrictJson.integer(m.get("schemaVersion"))!=SCHEMA)throw new IOException("Unsupported profile schema");
        var economy=StrictJson.object(m.get("economy"));StrictJson.keys(economy,"balanceCents");
        try{
            var p=new PlayerProfile(new Nickname(StrictJson.string(m.get("username"))),StrictJson.integer(m.get("revision")),StrictJson.integer(economy.get("balanceCents")),TypedNbt.fromJson(m.get("journal")),m.get("marketReceipt")==null?null:canonicalUuid(StrictJson.string(m.get("marketReceipt"))),TypedNbt.fromJson(m.get("boundary")));
            validate(p);return p;
        }catch(IllegalArgumentException ex){throw new IOException("Invalid profile",ex);}
    }
    static UUID canonicalUuid(String s)throws IOException{try{UUID u=UUID.fromString(s);if(u.toString().equals(s))return u;}catch(IllegalArgumentException ignored){}throw new IOException("Invalid UUID");}
    private static void validate(PlayerProfile p)throws IOException{
        var j=TypedNbt.children(p.journal);var b=TypedNbt.children(p.boundary);
        if(j.containsKey(StaffCheckpoint.KEY))try{StaffCheckpoint.decode(stringTag(j.get(StaffCheckpoint.KEY)));}
        catch(IllegalArgumentException ex){throw new IOException("Invalid staff return checkpoint",ex);}
        var statistics=j.get(PlayerStatisticsData.TAG);
        if(statistics!=null){
            var fields=new HashMap<String,Long>();
            for(var e:TypedNbt.children(statistics).entrySet())fields.put(e.getKey(),TypedNbt.number(e.getValue(),4));
            try{PlayerStatisticsData.decode(fields);}catch(IllegalArgumentException ex){throw new IOException("Invalid player statistics",ex);}
        }
        if(!BOUNDARY_KEYS.containsAll(b.keySet()))throw new IOException("Unknown boundary key");
        for(var e:b.entrySet())if(e.getValue().type()!= (e.getKey().equals("utopiaPvpVisit")?10:1))throw new IOException("Invalid boundary tag");
        for(var e:j.entrySet())if(e.getKey().startsWith("rep_")&&e.getValue().type()!=3)throw new IOException("Invalid reputation type");
        if(j.containsKey("active"))for(var e:TypedNbt.children(j.get("active")).entrySet())TypedNbt.children(e.getValue());
        for(String receipt:List.of("safeTxn054","antennaTxn","npe05Completion"))if(j.containsKey(receipt))TypedNbt.uuid(j.get(receipt));
        // Offline structural counterpart of the pinned HEAD validation. The live validators
        // remain authoritative and are not replaced by this check.
        String stage=null;
        if(j.containsKey("delivery31")){
            stage=stringTag(j.get("delivery31"));
            if(!Set.of("INTRO","DOC","OFFER","PORT","RETURN","ROUTE","MARKET","PICKUP","CARRY","RECOVER","CACHE","CACHE_OFFER","END").contains(stage))throw new IOException("Invalid delivery stage");
        }
        boolean complete=stage!=null&&Set.of("END","CACHE","CACHE_OFFER").contains(stage);
        if(j.containsKey("story055")){
            var story=TypedNbt.children(j.get("story055"));int phase=(int)TypedNbt.number(story.get("phase"),3);
            if(stage==null||TypedNbt.uuid(story.get("token")).equals(new UUID(0,0)))throw new IOException("Invalid story token/stage");
            boolean matches=switch(phase){
                case 1->Set.of("INTRO","DOC","OFFER").contains(stage);case 2,4,5->stage.equals("PORT");case 6->stage.equals("RETURN");case 7->stage.equals("ROUTE");case 8->stage.equals("MARKET");case 9,10,11,12->stage.equals("PICKUP");case 13->stage.equals("CARRY");case 14->complete;default->false;
            };
            if(!matches)throw new IOException("Inconsistent story phase");
            if((phase==5||phase==12)&&TypedNbt.number(story.get("openAt"),4)<=0||phase==10&&TypedNbt.number(story.get("radioAt"),4)<=0)throw new IOException("Invalid story timer");
            if(phase==8||phase==13)TypedNbt.uuid(story.get("UtopiaCargo"));
            if(phase==14){if(!Set.of("HILL","MEDICAL","MARKET","FREE").contains(stringTag(j.get("supplySide"))))throw new IOException("Invalid story side");}
            else if(j.containsKey("supplySide"))throw new IOException("Premature story side");
            complete=phase==14;
        }
        if(j.containsKey("npe05Completion")&&(!complete||TypedNbt.uuid(j.get("npe05Completion")).equals(new UUID(0,0))))throw new IOException("Invalid completion receipt");
        if(j.containsKey("npeWelcomePending") && (TypedNbt.number(j.get("npeWelcomePending"),1)!=1 || complete || !"INTRO".equals(stage)
                || !j.containsKey("story055") || TypedNbt.number(TypedNbt.children(j.get("story055")).get("phase"),3)!=1))
            throw new IOException("Invalid welcome state");
        if(j.containsKey("npeCapitalPaid") && (TypedNbt.number(j.get("npeCapitalPaid"),1)!=1 || !complete))
            throw new IOException("Invalid starter capital receipt");
    }
    private static String stringTag(TypedNbt.Tag t)throws IOException{if(t==null||t.type()!=8)throw new IOException("Expected NBT string");return StrictJson.string(t.value());}
    /** No implicit starting balance, no copy of vanilla inventory or foreign ForgeData. */
    public static Optional<PlayerProfile> fromLegacy(Nickname name,UUID legacyId,TypedNbt.Tag root)throws IOException{
        if(!legacyId.equals(TypedNbt.uuid(TypedNbt.get(root,"UUID"))))throw new IOException("Legacy UUID mismatch");
        var forge=TypedNbt.get(root,"ForgeData");if(forge==null)return Optional.empty();
        var persisted=TypedNbt.get(forge,"PlayerPersisted");var data=persisted==null?Map.<String,TypedNbt.Tag>of():TypedNbt.children(persisted);
        var boundary=new LinkedHashMap<String,TypedNbt.Tag>();for(String k:BOUNDARY_KEYS){var t=TypedNbt.get(forge,k);if(t!=null)boundary.put(k,t);}
        var balance=data.get("UtopiaWalletCents");var journal=data.get("UtopiaContracts");var receipt=data.get("UtopiaMarketTxn");
        if(balance==null){if(journal!=null||receipt!=null||!boundary.isEmpty())throw new IOException("Utopia fields without initialized wallet");return Optional.empty();}
        var inv=TypedNbt.get(root,"Inventory");if(inv==null||inv.type()!=9)throw new IOException("Missing legacy inventory evidence");
        for(String k:data.keySet())if(k.toLowerCase(Locale.ROOT).startsWith("utopia")&&!Set.of("UtopiaWalletCents","UtopiaContracts","UtopiaMarketTxn").contains(k))throw new IOException("Unclassified Utopia persisted field: "+k);
        for(String k:TypedNbt.children(forge).keySet())if(k.toLowerCase(Locale.ROOT).startsWith("utopia")&&!BOUNDARY_KEYS.contains(k))throw new IOException("Unclassified Utopia ForgeData field: "+k);
        long cents=TypedNbt.number(balance,4);if(cents<0)throw new IOException("Negative legacy balance");
        var p=new PlayerProfile(name,0,cents,journal==null?TypedNbt.compound(Map.of()):journal,receipt==null?null:TypedNbt.uuid(receipt),TypedNbt.compound(boundary));
        return Optional.of(decode(p.encode()));
    }
}
