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
import java.util.concurrent.ThreadLocalRandom;

import static com.makar.utopia.shop.MarketRules.*;

/** The prepared new market is authoritative iff its transaction ID reached the atomic player save. */
public final class Market {
    private static final Gson JSON=new Gson();
    private static final String TX="UtopiaMarketTxn";
    record Ledger(Map<String,Stock> goods,Map<String,Long> orders,long event,PortLease port,PressureRun pressure) {
        Ledger(Map<String,Stock> goods,Map<String,Long> orders,long event) { this(goods,orders,event,null,null); }
        Ledger copy() { return new Ledger(new HashMap<>(goods),new HashMap<>(orders),event,port,pressure); }
        Ledger award(long id) { return id<=event?null:new Ledger(goods,orders,id,port,pressure); }
        Ledger withPort(PortLease lease) { return new Ledger(goods,orders,event,lease,pressure); }
        Ledger withPressure(PressureRun run) { return new Ledger(goods,orders,event,port,run); }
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
                var trainingBackup=file.resolveSibling("utopia-market.before-050.json");
                if (!state.goods.containsKey("MARKET/utopia:trainer_token/") && Files.notExists(trainingBackup)) {
                    var tmp=Files.createTempFile(file.getParent(),"before-training-",".tmp");
                    try {
                        Files.copy(file,tmp,StandardCopyOption.REPLACE_EXISTING);
                        Files.move(tmp,trainingBackup,StandardCopyOption.ATOMIC_MOVE);
                    } finally { Files.deleteIfExists(tmp); }
                }
                var backup=file.resolveSibling("utopia-market.before-048.json");
                if (Files.notExists(backup)) {
                    var tmp=Files.createTempFile(file.getParent(),"before-port-",".tmp");
                    try {
                        Files.copy(file,tmp,StandardCopyOption.REPLACE_EXISTING);
                        Files.move(tmp,backup,StandardCopyOption.ATOMIC_MOVE);
                    } finally { Files.deleteIfExists(tmp); }
                }
            }
            long now=System.currentTimeMillis();
            if (state.port!=null && !state.port.bulk() && state.port.taken()==0) {
                var port=state.port;
                state=state.withPort(new PortLease(port.id(),port.until(),port.spare(),port.bonus(),port.stocked(),0));
            }
            var random=ThreadLocalRandom.current();
            boolean changed=false;
            for (var t:Shop.Station.values()) {
                products.put(t,ShopCatalog.special(t));
                for (var item:products.get(t)) {
                    if (state.goods.containsKey(key(t,item))) continue;
                    state.goods.put(key(t,item),at(policy(t,item).initial(random),now));
                    changed=true;
                }
            }
            if (changed || Files.notExists(file)) write(new Prepared(null,state,null,null));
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
        return MarketRules.policy(t.name(),item.category().name(),name,pack);
    }
    private static int quantity(Ledger ledger,Shop.Station t,ShopCatalog.Product item,long now) {
        var policy=policy(t,item);
        var stock=ledger.goods.getOrDefault(key(t,item),at(policy.orders()>1?0:policy.normal(),now));
        if (t==Shop.Station.HILL && policy.orders()==0 && stock.tick()<ledger.orders.getOrDefault("hillMissed",0L))
            now=Math.max(stock.tick()*PERIOD,now-PERIOD);
        return available(policy,stock,now);
    }

    static boolean tag(ShopCatalog.Product p) {
        return p!=null && p.itemId().getNamespace().equals("utopia")
                && Set.of("raider_tag","north_tag","looter_tag").contains(name(p));
    }

    public static boolean critical(Shop.Station owner) {
        if (state==null) return false;
        long now=System.currentTimeMillis();
        int available=0, total=0;
        for (var item:products.get(owner)) {
            var rule=policy(owner,item);
            if (owner==Shop.Station.MEDICAL ? rule.orders()==0 : rule.orders()>0) continue;
            total++;
            if (quantity(state,owner,item,now)*4>=rule.normal()) available++;
        }
        return total>0 && available*4<total;
    }

    public static boolean resolve(Shop.Station t, UUID run, boolean success) {
        if (state==null) return false;
        if (Objects.equals(state.orders.get("incidentHi"),run.getMostSignificantBits())
                && Objects.equals(state.orders.get("incidentLo"),run.getLeastSignificantBits())) return true;
        var next=state.copy();
        long now=System.currentTimeMillis();
        next.orders.put("incidentHi",run.getMostSignificantBits());
        next.orders.put("incidentLo",run.getLeastSignificantBits());
        if (success) {
            next.orders.remove(t+"Blocked");
            next.orders.remove(t+"Skip");
            if (t==Shop.Station.HILL) next.orders.remove("hillMissed");
            supply(next,t,now);
        } else {
            if (t==Shop.Station.MEDICAL) next.orders.put(t+"Skip",1L);
            else next.orders.put(t+"Blocked",now+(t==Shop.Station.HILL?60:45)*60000L);
            Set<String> seen=new HashSet<>();
            for (var item:products.get(t)) {
                if (!seen.add(key(t,item))) continue;
                var rule=policy(t,item);
                if (t==Shop.Station.MEDICAL && rule.orders()==0) continue;
                int n=quantity(next,t,item,now);
                int kept=MarketRules.afterLoss(t.name(),item.category()==ShopMenu.Category.FOOD,n);
                next.goods.put(key(t,item),at(kept,now));
            }
            if (t==Shop.Station.HILL) next.orders.put("hillMissed",now/PERIOD+1);
        }
        try { write(new Prepared(null,next,null,null)); }
        catch (IOException|RuntimeException ex) { Utopia.LOGGER.error("Incident settlement failed",ex); return false; }
        state=next;
        return true;
    }

    public static void participation(ServerPlayer player,Shop.Station owner) {
        if (!PlayerWallet.initialize(player)) return;
        var journal=PlayerWallet.journal(player).copy();
        String key="rep_"+owner.name();
        if (journal.getInt(key)<Integer.MAX_VALUE) journal.putInt(key,journal.getInt(key)+1);
        if (commit(player,Map.of(),PlayerWallet.balance(player),journal,null))
            Contracts.sync(player,"Зачистка • +1 репутации");
        else player.sendSystemMessage(net.minecraft.network.chat.Component.literal("Не удалось сохранить репутацию"));

    }
    static Offer offer(Shop.Station t,ShopCatalog.Product item,int rep) {
        int count=quantity(state,t,item,System.currentTimeMillis());
        return new Offer(ask(item.buyCents(),count,policy(t,item).normal(),rep),count/item.quantity());
    }
    static ShopCatalog.Quote quote(Shop.Station t,ItemStack stack) {
        var q=ShopCatalog.quote(t,stack);
        if (q==null || q.cents()==0) return q;
        var item=ShopCatalog.match(t,stack);
        if (tag(item)) return com.makar.utopia.boundary.Incidents.fighting(t)?null:q;
        int n=quantity(state,t,item,System.currentTimeMillis());
        var rule=policy(t,item);
        long value=bid(q.cents(),n,rule.normal());
        if (t==Shop.Station.MEDICAL && rule.orders()>0 && n<rule.normal())
            value=MarketRules.medicalBid(value,n,rule.normal(),item.buyCents(),item.quantity());
        return new ShopCatalog.Quote(value,q.gun(),q.restriction());
    }

    private static void supply(Ledger ledger,Shop.Station t,long now) {
        String key=t.name();
        long tick=now/PERIOD;
        boolean skip=ledger.orders.remove(t+"Skip")!=null;
        boolean blocked=ledger.orders.getOrDefault(t+"Blocked",0L)>now;
        long last=ledger.orders.getOrDefault(key+"Time",tick);
        long total=1+(tick-last>=4 ? 0 : ledger.orders.getOrDefault(key,0L));
        ledger.orders.put(key,total);
        ledger.orders.put(key+"Time",tick);
        Set<String> seen=new HashSet<>();
        for (var item:products.get(t)) {
            var rule=policy(t,item);
            if (rule.orders()>0 && (skip || blocked && (t!=Shop.Station.MARKET || total%8!=0))) continue;
            if (!seen.add(key(t,item)) || !unlock(total,rule)) continue;
            int n=quantity(ledger,t,item,now);
            if (n<rule.normal()) ledger.goods.put(key(t,item),at(Math.min(rule.normal(),n+rule.pack()),now));
        }
    }

    private static boolean missedContract(Ledger ledger,Shop.Station station,long now) {
        var candidates=new ArrayList<>(products.get(station));
        Collections.shuffle(candidates,ThreadLocalRandom.current());
        Set<String> affected=new HashSet<>();
        for (var item:candidates) {
            String key=key(station,item);
            if (affected.contains(key)) continue;
            int current=quantity(ledger,station,item,now);
            int remaining=afterMissedContract(policy(station,item),current);
            if (current<item.quantity() || remaining==current) continue;
            ledger.goods.put(key,at(remaining,now));
            affected.add(key);
            if (affected.size()==2) break;
        }
        return !affected.isEmpty();
    }

    public static long collected(UUID id) {
        return Objects.equals(state.orders.get("shipmentHi"),id.getMostSignificantBits())
                && Objects.equals(state.orders.get("shipmentLo"),id.getLeastSignificantBits())
                ?state.orders.getOrDefault("shipmentTaken",0L):0L;
    }

    private static void restockFood(Ledger ledger,int loads,long now) {
        Set<String> seen=new HashSet<>();
        for (var item:products.get(Shop.Station.HILL)) {
            String key=key(Shop.Station.HILL,item);
            if (item.category()!=ShopMenu.Category.FOOD || !seen.add(key)) continue;
            var rule=policy(Shop.Station.HILL,item);
            if (rule.orders()>0) continue;
            int n=quantity(ledger,Shop.Station.HILL,item,now);
            if (n<rule.normal()) ledger.goods.put(key,at(Math.min(rule.normal(),n+loads*rule.pack()),now));
        }
    }

    static boolean eventClaimed(long id) { return state.event>=id; }

    static PortLease port() { return state==null?null:state.port; }
    public static PressureRun pressure() { return state==null?null:state.pressure; }

    static boolean updatePort(PortLease lease) {
        var next=state.withPort(lease);
        try { write(new Prepared(null,next,null,null)); }
        catch (IOException ex) { Utopia.LOGGER.error("Cannot save port store",ex); return false; }
        state=next;
        return true;
    }

    static boolean commit(ServerPlayer p, Map<Integer,ItemStack> changes,long balance,CompoundTag journal,Change trade) {
        return commit(p,changes,balance,journal,trade,List.of());
    }

    static boolean commit(ServerPlayer p, Map<Integer,ItemStack> changes,long balance,CompoundTag journal,Change trade,
                          List<Shop.Station> missed) {
        var before=PlayerWallet.journal(p);
        if (balance<0) return false;
        if (journal==null && trade==null && missed.isEmpty()) return PlayerWallet.persist(p,changes,balance,null,null);
        var next=state.copy();
        long now=System.currentTimeMillis();
        boolean modified=trade!=null;
        if (trade!=null) {
            var rule=policy(trade.owner,trade.product);
            int n=adjust(quantity(next,trade.owner,trade.product,now),trade.units,rule);
            if (n<0) return false;
            next.goods.put(key(trade.owner,trade.product),at(n,now));
            if (journal==null) journal=before.copy();
            if (!TrustStory.progress(journal,TrustStory.Goal.TRADE,trade.owner.name()))
                TrustStory.work(journal,false,System.currentTimeMillis());
        }
        if (journal!=null) {
            var oldRun=PortStore.run(before);
            var oldPressure=Pressure.run(before);
            var newPressure=Pressure.run(journal);
            var current=state.pressure;
            if (!oldPressure.hasUUID(Pressure.KEY) && newPressure.hasUUID(Pressure.KEY)) {
                if (current!=null && current.live(now)) return false;
                next=next.withPressure(new PressureRun(newPressure.getUUID(Pressure.KEY),p.getUUID(),newPressure.getLong("until"),0));
                modified=true;
            } else if (current!=null && oldPressure.hasUUID(Pressure.KEY)
                    && current.id().equals(oldPressure.getUUID(Pressure.KEY)) && current.owner().equals(p.getUUID())) {
                if (!newPressure.hasUUID(Pressure.KEY)) {
                    next=next.withPressure(current.release());
                    modified=true;
                } else if (oldPressure.getInt("step")==0 && newPressure.getInt("step")==1) {
                    if (!current.searching(now)) return false;
                    next=next.withPressure(current.finish(now));
                    modified=true;
                }
            }
            var newRun=PortStore.run(journal);
            if (newRun.hasUUID(PortStore.KEY) && !oldRun.hasUUID(PortStore.KEY)) {
                if (state.port!=null && state.port.live(now)) return false;
                next=next.withPort(new PortLease(newRun.getUUID(PortStore.KEY),newRun.getLong("until"),
                        ThreadLocalRandom.current().nextInt(3),newRun.getBoolean("bonus"),false,0));
                modified=true;
            } else if (oldRun.hasUUID(PortStore.KEY) && !newRun.hasUUID(PortStore.KEY)
                    && state.port!=null && state.port.id().equals(oldRun.getUUID(PortStore.KEY))) {
                next=next.withPort(state.port.end());
                modified=true;
            }
            if (journal.hasUUID("portPickup") && (!before.hasUUID("portPickup")
                    || !journal.getUUID("portPickup").equals(before.getUUID("portPickup"))
                    || journal.getInt("portSlot")!=before.getInt("portSlot"))) {
                int slot=journal.getInt("portSlot");
                if (state.port==null || !state.port.fits(journal.getUUID("portPickup"),now)
                        || !state.port.available(slot,now) || slot==state.port.spare()) return false;
                next=next.withPort(state.port.take(slot,now));
                modified=true;
            }
            if (journal.hasUUID(Shipment.RUN) && (!before.hasUUID(Shipment.RUN)
                    || !before.getUUID(Shipment.RUN).equals(journal.getUUID(Shipment.RUN))
                    || before.getInt(Shipment.SLOT)!=journal.getInt(Shipment.SLOT))) {
                UUID run=journal.getUUID(Shipment.RUN);
                int slot=journal.getInt(Shipment.SLOT);
                long mask=collected(run);
                if (!FieldRules.available(mask,slot)) return false;
                next.orders.put("shipmentHi",run.getMostSignificantBits());
                next.orders.put("shipmentLo",run.getLeastSignificantBits());
                next.orders.put("shipmentTaken",mask | (1L<<slot));
                modified=true;
            }
            int delivered=before.getInt(Shipment.LOAD)-journal.getInt(Shipment.LOAD);
            if (delivered>0 && delivered<=3) {
                restockFood(next,delivered,now);
                modified=true;
            }
            for (var job:Contracts.book.jobs()) {
                String id="done_"+job.id();
                if (journal.contains(id) && (!before.contains(id)||before.getLong(id)!=journal.getLong(id))
                        && !journal.getBoolean("kept_"+job.id())) {
                    int count=journal.contains("completedCount")?journal.getInt("completedCount"):People.contracts(before);
                    if (count<Integer.MAX_VALUE) journal.putInt("completedCount",count+1);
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
        for (var station:missed) modified|=missedContract(next,station,now);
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
