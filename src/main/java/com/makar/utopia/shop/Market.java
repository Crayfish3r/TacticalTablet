package com.makar.utopia.shop;

import com.google.gson.Gson;
import com.makar.utopia.Utopia;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

import static com.makar.utopia.shop.MarketRules.*;

/** The prepared new market is authoritative iff its transaction ID reached the atomic player save. */
final class Market {
    private static final Gson JSON=new Gson();
    private static final String TX="UtopiaMarketTxn";
    record Ledger(Map<String,Stock> goods,Map<String,Long> orders,long event) {
        Ledger copy() { return new Ledger(new HashMap<>(goods),new HashMap<>(orders),event); }
        Ledger award(long id) { return id<=event?null:new Ledger(goods,orders,id); }
    }
    record Prepared(Ledger previous,Ledger next,UUID player,UUID token) {
        Ledger recover(CompoundTag persisted) {
            return persisted.hasUUID(TX) && persisted.getUUID(TX).equals(token)?next:previous;
        }
    }
    record Change(Shop.Station owner,ShopCatalog.Product product,int units) {}
    record Offer(long cents,int lots) {}
    private static Path file;
    private static Ledger state;
    private static final Map<Shop.Station,List<ShopCatalog.Product>> products=new EnumMap<>(Shop.Station.class);

    static void start(MinecraftServer server) {
        file=server.getWorldPath(LevelResource.ROOT).resolve("data/utopia-market.json");
        products.clear();
        try {
            state=new Ledger(new HashMap<>(),new HashMap<>(),0);
            if (Files.exists(file)) {
                if (Files.size(file)>2_000_000) throw new IOException("Oversized market");
                var record=JSON.fromJson(Files.readString(file),Prepared.class);
                if (record.token==null && record.player==null && record.previous==null) state=record.next;
                else {
                    var player=server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(record.player+".dat");
                    var tag=NbtIo.readCompressed(player.toFile()).getCompound("ForgeData").getCompound(Player.PERSISTED_NBT_TAG);
                    state=record.recover(tag);
                }
                Objects.requireNonNull(state.goods);
                Objects.requireNonNull(state.orders);
            }
            for (var t:Shop.Station.values()) {
                products.put(t,ShopCatalog.special(t));
                for (var item:products.get(t)) state.goods.putIfAbsent(key(t,item),
                        new Stock(policy(t,item).initial(),System.currentTimeMillis()/PERIOD));
            }
            if (Files.notExists(file)) write(new Prepared(null,state,null,null));
        } catch (IOException|RuntimeException ex) {
            state=null;
            throw new IllegalStateException("Cannot restore "+file,ex);
        }
    }

    private static String name(ShopCatalog.Product item) {
        return item.variant().isEmpty()?item.itemId().getPath():item.variant().substring(item.variant().indexOf(':')+1);
    }
    private static String key(Shop.Station t,ShopCatalog.Product item) {
        return t+"/"+item.itemId()+"/"+item.variant();
    }
    private static Policy policy(Shop.Station t,ShopCatalog.Product item) {
        var name=name(item);
        int pack=switch(name) {
            case "canned_salo","hardtack" -> 1;
            case "israeli_bandage" -> 3;
            case "gunpowder" -> 32;
            default -> item.quantity();
        };
        return MarketRules.policy(t.name(),name,pack);
    }
    private static int quantity(Ledger ledger,Shop.Station t,ShopCatalog.Product item,long now) {
        var policy=policy(t,item);
        return available(policy,ledger.goods.getOrDefault(key(t,item),new Stock(policy.initial(),now)),now);
    }
    static Offer offer(Shop.Station t,ShopCatalog.Product item,int rep) {
        int count=quantity(state,t,item,System.currentTimeMillis()/PERIOD);
        return new Offer(ask(item.buyCents(),count,policy(t,item).normal(),rep),count/item.quantity());
    }
    static ShopCatalog.Quote quote(Shop.Station t,ItemStack stack) {
        var q=ShopCatalog.quote(t,stack);
        if (q==null || q.cents()==0) return q;
        var item=ShopCatalog.match(t,stack);
        int n=quantity(state,t,item,System.currentTimeMillis()/PERIOD);
        return new ShopCatalog.Quote(bid(q.cents(),n,policy(t,item).normal()),q.gun(),q.restriction());
    }

    private static void supply(Ledger ledger,Shop.Station t,long now) {
        String key=t.name();
        long last=ledger.orders.getOrDefault(key+"Time",now);
        long total=1+(now-last>=4 ? 0 : ledger.orders.getOrDefault(key,0L));
        ledger.orders.put(key,total);
        ledger.orders.put(key+"Time",now);
        Set<String> seen=new HashSet<>();
        for (var item:products.get(t)) {
            var rule=policy(t,item);
            if (!seen.add(key(t,item)) || !unlock(total,rule)) continue;
            int n=quantity(ledger,t,item,now);
            if (n<rule.normal()) ledger.goods.put(key(t,item),new Stock(n+rule.pack(),now));
        }
    }

    static boolean eventClaimed(long id) { return state.event>=id; }

    static boolean commit(ServerPlayer p, Map<Integer,ItemStack> changes,long balance,CompoundTag journal,Change trade) {
        var before=PlayerWallet.journal(p);
        if (balance<0) return false;
        if (journal==null && trade==null) return PlayerWallet.persist(p,changes,balance,null,null);
        var next=state.copy();
        long now=System.currentTimeMillis()/PERIOD;
        boolean modified=trade!=null;
        if (trade!=null) {
            var rule=policy(trade.owner,trade.product);
            int n=adjust(quantity(next,trade.owner,trade.product,now),trade.units,rule);
            if (n<0) return false;
            next.goods.put(key(trade.owner,trade.product),new Stock(n,now));
            if (journal==null) journal=before.copy();
            if (!TrustStory.progress(journal,TrustStory.Goal.TRADE,trade.owner.name()))
                TrustStory.work(journal,false,System.currentTimeMillis());
        }
        if (journal!=null) {
            for (var job:Contracts.book.jobs()) {
                String id="done_"+job.id();
                if (journal.contains(id) && (!before.contains(id)||before.getLong(id)!=journal.getLong(id))
                        && !journal.getBoolean("kept_"+job.id())) {
                    supply(next,Shop.Station.valueOf(job.trader()),now);
                    modified=true;
                }
            }
            if (!before.contains("supplySide") && journal.contains("supplySide") && !journal.getString("supplySide").equals("FREE")) {
                supply(next,Shop.Station.valueOf(journal.getString("supplySide")),now);
                modified=true;
            }
            long event=journal.getLong("radioWin");
            if (event!=before.getLong("radioWin")) {
                next=next.award(event);
                if (next==null) return false;
                modified=true;
            }
        }
        if (!modified) return PlayerWallet.persist(p,changes,balance,journal,null);
        var tx=UUID.randomUUID();
        try {
            write(new Prepared(state,next,p.getUUID(),tx));
        } catch (IOException|RuntimeException e) {
            Utopia.LOGGER.error("Cannot save market",e);
            return false;
        }
        if (!PlayerWallet.persist(p,changes,balance,journal,tx)) return false;
        state=next;
        return true;
    }
    private static void write(Prepared record) throws IOException {
        Files.createDirectories(file.getParent());
        var tmp=Files.createTempFile(file.getParent(),"market-",".tmp");
        try {
            Files.writeString(tmp,JSON.toJson(record));
            Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }

    static void stop() {
        if (state==null || file==null) return;
        try { write(new Prepared(null,state,null,null)); }
        catch (IOException|RuntimeException ex) { Utopia.LOGGER.error("Market checkpoint failed, retaining transaction log",ex); }
        finally { state=null; products.clear(); }
    }
    private Market() {}
}
