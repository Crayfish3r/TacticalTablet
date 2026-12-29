package com.makar.utopia.shop;

import com.makar.utopia.shop.TransactionService.Result;
import com.makar.utopia.Performance;
import com.makar.utopia.Utopia;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

import static com.makar.utopia.shop.MarketRules.*;

/** The prepared new market is authoritative iff its transaction ID reached the atomic player save. */
public final class Market {
    record Ledger(Map<String,Stock> goods,Map<String,Long> orders,long event,PortLease port,PressureRun pressure,
                  Map<String,UsedStock.Lot> used) {
        Ledger(Map<String,Stock> goods,Map<String,Long> orders,long event) { this(goods,orders,event,null,null,new HashMap<>()); }
        Ledger(Map<String,Stock> goods,Map<String,Long> orders,long event,PortLease port,PressureRun pressure) { this(goods,orders,event,port,pressure,new HashMap<>()); }
        Ledger copy() {
            long perfStarted = Performance.Time.MARKET_LEDGER_COPY.start();
            try {
                return new Ledger(new HashMap<>(goods),new HashMap<>(orders),event,port,pressure,new HashMap<>(used));
            } finally { Performance.Time.MARKET_LEDGER_COPY.end(perfStarted); }
        }
        Ledger award(long id) { return id<=event?null:new Ledger(goods,orders,id,port,pressure,used); }
        Ledger withPort(PortLease lease) { return new Ledger(goods,orders,event,lease,pressure,used); }
        Ledger withPressure(PressureRun run) { return new Ledger(goods,orders,event,port,run,used); }
    }
    record Prepared(Ledger previous,Ledger next,UUID player,UUID token) {
        Ledger recover(CompoundTag persisted) {
            return persisted.hasUUID(PlayerWallet.TX) && persisted.getUUID(PlayerWallet.TX).equals(token)?next:previous;
        }
    }
    record Change(Shop.Station owner,ShopCatalog.Product product,int units,int expectedStock,ItemStack source,String lotId,long payment) {
        Change(Shop.Station owner,ShopCatalog.Product product,int units,int expectedStock,ItemStack source,String lotId) {
            this(owner,product,units,expectedStock,source,lotId,-1);
        }
        Change(Shop.Station owner,ShopCatalog.Product product,int units,int expectedStock) { this(owner,product,units,expectedStock,null,null); }
        Change(Shop.Station owner,ShopCatalog.Product product,int units) { this(owner,product,units,-1); }
    }
    record UsedOffer(String id,UsedStock.Lot lot,ShopCatalog.Product product,long cents,int shelf) {}

    /** Keep the live generation private. Only the disposable copy can be changed by the planner. */
    static final class SaleDraft {
        private final Ledger base=state;
        final Ledger candidate=base.copy();
        Sale original(Shop.Station station,ItemStack stack,long now) {
            return sale(base,station,stack,now);
        }
    }

    // Share the reentrancy guard without entering finish(), InfoStats or any market checkpoint.
    static Result guardedPair(ServerPlayer payer,ServerPlayer payee,java.util.function.Supplier<Result> operation) {
        return guarded(payer,()->PlayerWallet.ready(payee) && consistent(payee)?operation.get():Result.WALLET_UNAVAILABLE);
    }

    static SaleDraft saleDraft() { return state==null || committing?null:new SaleDraft(); }
    static boolean acceptsExact() { return state!=null && UsedStock.room(state.used); }
    static boolean fitsExact(String nbt) { return acceptsExact() && UsedStock.bytes(state.used)+nbt.length()<=UsedStock.MAX_ENCODED; }
    static boolean needsExact(Shop.Station station,ItemStack stack) {
        var item=ShopCatalog.match(station,stack);
        var offers=item==null?null:offersByKey.get(key(station,item));
        return offers!=null && UsedItems.requiresLot(stack,offers);
    }
    static ItemStack usedStack(UsedOffer offer) {
        var stack=UsedItems.forPurchase(offer.id(),offer.lot());
        return TradeCondition.exact(offer.product(),stack)?stack:ItemStack.EMPTY;
    }
    // One disposable read index per refresh, never a cache of prices or ItemStacks.
    record RefreshStock(Ledger source,ShopReadIndex index) {}
    static RefreshStock refreshStock() {
        var source=state;
        if (source==null || source.used.isEmpty()) return null;
        return new RefreshStock(source,new ShopReadIndex(source.used));
    }
    static List<UsedOffer> usedOffers(Shop.Station station,int reputation,boolean special) {
        return usedOffers(station,reputation,special,null);
    }
    static List<UsedOffer> usedOffers(Shop.Station station,int reputation,boolean special,RefreshStock refresh) {
        long perfStarted = Performance.Time.MARKET_USED_OFFERS.start();
        try {
            if (state==null) return List.of();
            long now=System.currentTimeMillis();
            var result=new ArrayList<UsedOffer>();
            Collection<Map.Entry<String,UsedStock.Lot>> entries=refresh!=null && refresh.source()==state
                    ?refresh.index().ready(station.name()):state.used.entrySet();
            Performance.Counter.MARKET_LOTS_VISITED.add(entries.size());
            Performance.Gauge.MARKET_USED_LOTS.set(state.used.size());
            for (var entry:entries) {
                var lot=entry.getValue();
                if (!lot.ready() || !lot.sku().startsWith(station.name()+"/")) continue;
                var offers=offersByKey.get(lot.sku());
                if (offers==null || offers.get(0).paired() || offers.get(0).buybackOnly()) continue;
                var stack=UsedItems.restore(entry.getKey(),lot);
                if (!UsedItems.requiresLot(stack,offers)) continue;
                var item=ShopCatalog.match(station,stack);
                var quote=ShopCatalog.quote(station,stack);
                if (item==null || !key(station,item).equals(lot.sku()) || quote==null || quote.restriction()!=ShopMenu.Result.NONE) continue;
                var parts=ShopCatalog.pricedAttachments(item,stack);
                if (parts==null) continue;
                long attachmentAsk=0, attachmentBid=0;
                for (var part:parts) {
                    attachmentAsk=Math.addExact(attachmentAsk,PriceGuard.attachmentAsk(part));
                    attachmentBid=Math.addExact(attachmentBid,PriceGuard.maxBid(part));
                }
                int shelf=quantity(state,station,item,now),total=owned(state,station,item,now);
                long price=Long.MAX_VALUE;
                ShopCatalog.Product selected=null;
                for (var product:offers) if (permitted(station,product,special)) {
                    long ask=EconomyMath.ask(product.buyCents(),total,policy(station,product).normal(),ContractBook.discount(reputation),config.rates);
                    long cost=(ask*lot.units()+product.quantity()-1)/product.quantity();
                    // Condition discounts only the base item, not separately valued attachments.
                    if (item.sellCents()>0 && quote.cents()<item.sellCents())
                        cost=Math.max(1,cost*quote.cents()/item.sellCents());
                    cost=Math.addExact(cost,Math.multiplyExact(attachmentAsk,lot.units()));
                    if (cost<price) { price=cost; selected=product; }
                }
                if (selected==null) continue;
                // Floor also protects cross-trader and disassembly liquidation at maximum bid.
                long ammo=item.category()==ShopMenu.Category.WEAPONS?PriceGuard.ammoLiquidationBound(stack):0;
                long baseRefund=item.category()==ShopMenu.Category.WEAPONS?PriceGuard.maxBid(item)
                        :Math.min(PriceGuard.maxBid(item),EconomyMath.bid(quote.cents(),0,1,config.rates));
                long refund=Math.multiplyExact(Math.addExact(Math.addExact(baseRefund,attachmentBid),ammo),lot.units());
                long floor=UsedStock.minimumPrice(refund,config.rates.spread());
                result.add(new UsedOffer(entry.getKey(),lot,selected,Math.max(1,Math.max(price,floor)),shelf));
            }
            result.sort(Comparator.comparingLong((UsedOffer o)->o.lot().acceptedAt()).thenComparing(UsedOffer::id));
            return List.copyOf(result);
        } finally { Performance.Time.MARKET_USED_OFFERS.end(perfStarted); }
    }
    private static int largestPack(List<ShopCatalog.Product> offers) {
        return offers.stream().mapToInt(ShopCatalog.Product::quantity).max().orElseThrow();
    }
    private static long marginal(long base,int stock,int normal,List<ShopCatalog.Product> offers) {
        return marginal(base,stock,normal,offers,largestPack(offers));
    }
    private static long marginal(long base,int stock,int normal,List<ShopCatalog.Product> offers,int largest) {
        long unit=EconomyMath.bid(base,stock,normal,config.rates);
        for (var offer:offers) {
            long ask=EconomyMath.ask(offer.buyCents(),stock+largest,normal,ContractBook.discount(1000),config.rates);
            unit=Math.min(unit,EconomyMath.cap(ask,offer.quantity(),config.rates));
        }
        return unit;
    }
    record Offer(long cents,int lots,int units,int normal,boolean resale,
                 int pending,int intakeMinutes,int planned,int supplyMinutes,int reason,int moved,boolean delayed) {}
    record Sale(ShopCatalog.Quote quote,List<Long> totals,int stock,int normal,int capacity) {
        Sale { totals=List.copyOf(totals); }
    }
    private static MarketConfig config;
    private static LogisticsConfig logistics;
    private static long nextLogisticsAt=Long.MAX_VALUE,retryLogisticsAt;
    private static long nextInfoAt=Long.MAX_VALUE;
    private static int supplyClaimWarningLevel;
    private static Ledger infoCacheState;
    private static final Map<Shop.Station,EconomyNetwork.Brief> infoCache=new EnumMap<>(Shop.Station.class);
    private static final Map<Shop.Station,List<ShopCatalog.Product>> catalogs=new EnumMap<>(Shop.Station.class);
    private static final Map<Shop.Station,Set<ShopCatalog.Product>> specialOnly=new EnumMap<>(Shop.Station.class);
    private static final Map<String,List<ShopCatalog.Product>> offersByKey=new HashMap<>();
    private static final Set<String> resaleKeys=new HashSet<>();
    private static final Map<String,Policy> policies=new HashMap<>();
    private static final Map<String,Integer> capacities=new HashMap<>();

    static List<ShopCatalog.Product> catalog(Shop.Station station) { return catalogs.getOrDefault(station,List.of()); }
    static boolean permitted(Shop.Station station,ShopCatalog.Product product,boolean special) {
        return !product.buybackOnly() && (special || !specialOnly.getOrDefault(station,Set.of()).contains(product));
    }
    static boolean visible(Shop.Station station,ShopCatalog.Product product,boolean special,Offer offer) {
        return permitted(station,product,special) && (!offer.resale() || offer.units()>0 || offer.pending()>0);
    }
    private static void buildCatalogs() {
        products.clear(); catalogs.clear(); specialOnly.clear(); offersByKey.clear(); resaleKeys.clear();
        policies.clear(); capacities.clear();
        for (var t:Shop.Station.values()) {
            var base=ShopCatalog.purchases(t);
            var all=new ArrayList<>(ShopCatalog.special(t));
            var extras=new HashSet<>(all); extras.removeAll(base);
            specialOnly.put(t,Set.copyOf(extras));
            // Supply and incident logic sees only the original catalogue, never player-only resales.
            products.put(t,all.stream().filter(p->!Safes.product(p)).toList());
            for (var p:products.get(t)) offersByKey.computeIfAbsent(key(t,p),k->new ArrayList<>()).add(p);
            for (var p:ShopCatalog.accepted(t)) {
                String k=key(t,p);
                if (p.buybackOnly() || p.sellCents()<=0 || Safes.product(p) || tag(p) || offersByKey.containsKey(k)
                        || p.newStack().isEmpty()) continue;
                var resale=p.resale(config.resaleBase(p.buyCents(),p.sellCents(),p.quantity()));
                all.add(resale);
                offersByKey.put(k,List.of(resale));
                resaleKeys.add(k);
            }
            if (all.size()>256) throw new IllegalStateException("Economy catalogue exceeds protocol limit: "+t);
            catalogs.put(t,List.copyOf(all));
        }
        var known=new HashSet<>(offersByKey.keySet());
        // Keep overrides for optional content dormant until the item or variant returns.
        for (var t:Shop.Station.values()) for (var product:ShopCatalog.accepted(t)) {
            if (!tag(product) && !product.buybackOnly() && !Safes.product(product)
                    && !offersByKey.containsKey(key(t,product)) && product.newStack().isEmpty())
                known.add(key(t,product));
        }
        config.validateKeys(known);
        for (var t:Shop.Station.values()) for (var p:catalog(t)) {
            if (Safes.product(p)) continue;
            String k=key(t,p);
            if (policies.containsKey(k)) continue;
            Policy rule=config.policy(k,basePolicy(t,p));
            int capacity=config.capacity(k,rule);
            int largest=offersByKey.get(k).stream().mapToInt(ShopCatalog.Product::quantity).max().orElseThrow();
            if (capacity<largest || rule.normal()<largest) throw new IllegalArgumentException("Stock norm/capacity below purchase bundle: "+k);
            policies.put(k,rule); capacities.put(k,capacity);
        }
        PriceGuard.rebuild(catalogs,config.rates,config.resaleMarkup);
    }
    private static MarketStore store;
    private static boolean committing;
    private static Ledger state;
    private static final Map<Shop.Station,List<ShopCatalog.Product>> products=new EnumMap<>(Shop.Station.class);

    // A replacement ledger is published for every durable mutation. Reference equality therefore
    // also rejects a preview invalidated by an unrelated trade, delivery or global checkpoint.
    private record Wipe(UUID token,UUID player,MinecraftServer server,Ledger snapshot,long until) {}
    private static Wipe wipe;
    private static long shopEpoch;
    static long shopEpoch() { return shopEpoch; }

    private static int opening(Shop.Station station,ShopCatalog.Product item) {
        return MarketRules.opening(policy(station,item),name(item),item.category().name(),item.quantity());
    }

    private static boolean wipeReady() {
        return !committing && state!=null && store!=null && LogisticsLedger.active(state.orders)
                && InfoStats.active(state.orders) && (!PlayerWallet.jsonActive() || PlayerWallet.namedUsable());
    }

    private static long count(Map<String,Long> orders,String prefix) {
        return orders.entrySet().stream().filter(e->e.getKey().startsWith(prefix)).mapToLong(Map.Entry::getValue).sum();
    }

    private static List<String> resetShelves(Ledger next,long now,boolean schedule) {
        var lines=new ArrayList<String>();
        for (var t:List.of(Shop.Station.HILL,Shop.Station.MEDICAL,Shop.Station.MARKET)) {
            String prefix=t.name()+"/";
            long shelf=next.goods.entrySet().stream().filter(e->e.getKey().startsWith(prefix))
                    .mapToLong(e->e.getValue().count()).sum();
            long pending=count(next.orders,"logistics/pending/"+prefix);
            long imports=count(next.orders,"logistics/import/"+prefix);
            var lots=next.used.values().stream().filter(l->l.sku().startsWith(prefix)).toList();
            long tail=PlateStock.clear(next.orders,t.name());
            LogisticsLedger.resetStock(next.orders,t.name());
            next.used.values().removeIf(l->l.sku().startsWith(prefix));
            next.goods.replaceAll((sku,previous)->sku.startsWith(prefix)?at(0,now):previous);
            int after=0,positions=0;
            for (var product:uniqueProducts(t)) {
                int n=opening(t,product);
                next.goods.put(key(t,product),at(n,now));
                after=Math.addExact(after,n);
                if (n>0) positions++;
            }
            if (schedule) planImport(next,t,now);
            lines.add(t+" • полки "+shelf+", на приёмке "+pending+", с рук "+lots.size()+" лот. ("
                    +lots.stream().mapToInt(UsedStock.Lot::units).sum()+" ед. в этих остатках), непарные пластины "
                    +tail+", старый план "+imports+" ед. После сброса "+after+" ед. / "+positions+" поз.");
        }
        return lines;
    }

    static List<String> previewWipe(MinecraftServer server,UUID player) {
        if (!wipeReady()) return List.of();
        var lines=resetShelves(state.copy(),System.currentTimeMillis(),false);
        wipe=new Wipe(UUID.randomUUID(),player,server,state,net.minecraft.Util.getMillis()+60_000);
        lines.add("Будут потеряны и ранее принятые от игроков товары. Деньги и задания сохраняются.");
        lines.add("Подтверждение в течение 60 сек. /utopia economy wipe confirm "+wipe.token);
        return lines;
    }

    static java.nio.file.Path confirmWipe(MinecraftServer server,UUID player,String token) throws IOException {
        var request=wipe;
        if (request==null || request.server!=server || !Objects.equals(request.player,player)
                || !request.token.toString().equals(token)) return null;
        wipe=null;
        if (!wipeReady() || state!=request.snapshot || net.minecraft.Util.getMillis()>=request.until) return null;
        committing=true;
        try {
            var next=state.copy();
            resetShelves(next,System.currentTimeMillis(),true);
            validateLogistics(next);
            InfoStats.validate(next.orders);
            var backup=store.archiveBeforeWipe(state);
            store.write(new Prepared(null,next,null,null),null);
            state=next;
            shopEpoch++;
            UsedItems.clear();
            infoCache.clear();
            infoCacheState=null;
            retryLogisticsAt=0;
            rearm();
            return backup;
        } catch (IOException|RuntimeException failure) {
            PlayerWallet.requireKnownOutcome(failure);
            throw failure;
        } finally { committing=false; }
    }

    static void start(MinecraftServer server) {
        var data=server.getWorldPath(LevelResource.ROOT).resolve("data");
        store=new MarketStore(data,server.getWorldPath(LevelResource.PLAYER_DATA_DIR));
        try {
            config=MarketConfig.load(server);
            logistics=LogisticsConfig.load(server);
            buildCatalogs();
            UsedItems.clear();
            state=store.load();
            var recovered=state;
            if (state!=null) state=state.copy();
            boolean changed=state==null || store.needsMigration();
            if (state==null) state=new Ledger(new HashMap<>(),new HashMap<>(),0);
            if (recovered!=null && retireAcacia(state)) {
                store.archiveBeforeEconomy(recovered);
                changed=true;
            }
            long now=System.currentTimeMillis();
            if (state.port!=null && !state.port.bulk() && state.port.taken()==0) {
                var port=state.port;
                state=state.withPort(new PortLease(port.id(),port.until(),port.spare(),port.bonus(),port.stocked(),0));
                changed=true;
            }
            boolean expanded=false;
            for (var t:Shop.Station.values()) {
                for (var item:products.get(t)) {
                    String sku=key(t,item);
                    if (state.goods.containsKey(sku)) continue;
                    int units=LogisticsLedger.pending(state.orders,sku)>0?0:opening(t,item);
                    state.goods.put(sku,at(units,now));
                    expanded=true;
                    changed=true;
                }
            }
            if (expanded && recovered!=null) store.archiveBeforeExpansion(recovered);
            LogisticsLedger.validate(state.orders);
            if (!LogisticsLedger.active(state.orders)) {
                // Freeze the effective stage-01 balance once, rather than replaying its virtual decay/refills forever.
                store.archiveBeforeLogistics();
                var seen=new HashSet<String>();
                for (var t:Shop.Station.values()) for (var item:products.get(t)) {
                    String k=key(t,item);
                    if (!seen.add(k)) continue;
                    int n=quantity(state,t,item,now);
                    state.goods.put(k,at(n,now));
                }
                state.orders.put(LogisticsLedger.VERSION,1L);
                for (var t:Shop.Station.values()) if (t!=Shop.Station.EDIK) planImport(state,t,now);
                changed=true;
            } else {
                // A newly installed optional mod may introduce new SKUs; never erase old paid receipts.
                for (var t:Shop.Station.values()) if (t!=Shop.Station.EDIK && LogisticsLedger.next(state.orders,t.name())==0) {
                    planImport(state,t,now); changed=true;
                }
            }
            validateLogistics(state);
            changed|=SupplyClaimLedger.indexCount(state.orders);
            if (recovered!=null && migrateStock(state,now)) {
                validateLogistics(state);
                store.archiveBeforePolish(recovered);
                changed=true;
            }
            if (!InfoStats.active(state.orders)) {
                store.archiveBeforeInformation();
                InfoStats.initialize(state.orders,now);
                changed=true;
            }
            changed|=sampleInfo(state,now);
            InfoStats.validate(state.orders);
            if (changed) store.write(new Prepared(null,state,null,null),null);
            nextInfoAt=InfoStats.nextSample(now);
            UsedItems.clear();
            retryLogisticsAt=0;
            Utopia.LOGGER.info("Utopia supply claim ledger: {}/{} positions",SupplyClaimLedger.positionCount(state.orders),SupplyClaimLedger.MAX_POSITIONS);
            rearm();
        } catch (IOException|RuntimeException ex) {
            state=null;
            throw new IllegalStateException("Cannot restore "+data,ex);
        }
    }

    private static boolean retireAcacia(Ledger ledger) {
        boolean changed=false;
        for (String item:TradeBalance.LOOT_ONLY) for (String station:List.of("HILL","MARKET")) {
            String sku=station+"/"+item+"/";
            boolean removed=ledger.goods.remove(sku)!=null;
            removed|=ledger.used.entrySet().removeIf(entry->entry.getValue().sku().equals(sku));
            removed|=LogisticsLedger.retire(ledger.orders,sku);
            if (removed) Utopia.LOGGER.info("Retired Acacia stock {} (previous checkpoint archived before commit)",sku);
            changed|=removed;
        }
        return changed;
    }

    static boolean historicalPowder(String sku) {
        return sku.equals("HILL/minecraft:gunpowder/") || sku.equals("MARKET/minecraft:gunpowder/");
    }

    static boolean historicalBuyback(String sku) {
        if (historicalPowder(sku)) return true;
        for (String item:TradeBalance.LOOT_ONLY)
            if (sku.equals("HILL/"+item+"/") || sku.equals("MARKET/"+item+"/")) return true;
        return false;
    }

    static boolean migrateStock(Ledger ledger,long now) {
        validateUsed(ledger);
        PlateStock.validate(ledger.orders);
        boolean changed=false;
        for (String sku:List.of("HILL/minecraft:gunpowder/","MARKET/minecraft:gunpowder/")) {
            int pending=LogisticsLedger.pending(ledger.orders,sku);
            if (ledger.goods.containsKey(sku) || pending>0) {
                Utopia.LOGGER.info("Historical stock hidden {} shelf={} intake={} exactUnits={}",sku,
                        ledger.goods.getOrDefault(sku,at(0,now)).count(),pending,
                        UsedStock.units(ledger.used,sku,true)+UsedStock.units(ledger.used,sku,false));
                changed|=ledger.orders.putIfAbsent("polish01/powder/"+sku,1L)==null;
            }
        }
        // Ready units first. A pair completed by an intake unit retains that receipt's deadline.
        for (boolean ready:new boolean[]{true,false}) {
            var entries=ledger.used.entrySet().iterator();
            while (entries.hasNext()) {
                var entry=entries.next();
                var lot=entry.getValue();
                String sku=lot.sku();
                if (lot.ready()!=ready || historicalBuyback(sku)) continue;
                var offers=offersByKey.get(sku);
                var station=Shop.Station.valueOf(sku.substring(0,sku.indexOf('/')));
                if (offers==null) {
                    Utopia.LOGGER.warn("Retained unavailable paid lot {} {} for review",entry.getKey(),sku);
                    continue;
                }
                var item=offers.get(0);
                boolean recycle, pair;
                try {
                    var stack=UsedItems.forPurchase(entry.getKey(),lot);
                    var match=ShopCatalog.match(station,stack);
                    var quote=ShopCatalog.quote(station,stack);
                    if (match==null || !key(station,match).equals(sku) || quote==null
                            || quote.restriction()!=ShopMenu.Result.NONE || UsedItems.bound(stack)
                            || item.plate() && !UsedItems.recoverablePlate(stack,item)) {
                        Utopia.LOGGER.warn("Retained ineligible paid lot {} {} for review",entry.getKey(),sku);
                        continue;
                    }
                    if (UsedItems.requiresLot(stack,offers)) continue;
                    recycle=TradeCondition.recycleOnly(item,stack);
                    pair=TradeCondition.pairIntake(item,stack);
                } catch (RuntimeException unavailable) {
                    Utopia.LOGGER.warn("Retained incompatible paid lot {} {} for review",entry.getKey(),sku,unavailable);
                    continue;
                }
                // Retire used-up stock. Ready and intake quantities must fall with the exact lot.
                int removed=recycle?lot.units():pair
                        ?lot.units()-PlateStock.recycle(ledger.orders,sku,lot.units()):0;
                if (removed>0) {
                    if (ready) ledger.goods.put(sku,at(ledger.goods.get(sku).count()-removed,now));
                    else LogisticsLedger.reducePending(ledger.orders,sku,removed);
                }
                Utopia.LOGGER.info("Market migration candidate {} {} ready={} units={} stockDelta={}",
                        entry.getKey(),sku,ready,lot.units(),-removed);
                entries.remove();
                changed=true;
            }
        }
        validateUsed(ledger);
        return changed;
    }

    private static String name(ShopCatalog.Product item) {
        return item.variant().isEmpty()?item.itemId().getPath():item.variant().substring(item.variant().indexOf(':')+1);
    }
    static String key(Shop.Station t,ShopCatalog.Product item) {
        return t+"/"+item.itemId()+"/"+item.variant();
    }
    private static Policy basePolicy(Shop.Station t,ShopCatalog.Product item) {
        var name=name(item);
        int pack=switch(name) {
            case "canned_salo","hardtack" -> 1;
            case "israeli_bandage" -> 3;
            case "gunpowder" -> 32;
            default -> item.quantity();
        };
        return MarketRules.policy(t.name(),item.category().name(),name,pack);
    }
    private static Policy policy(Shop.Station t,ShopCatalog.Product item) {
        var rule=policies.get(key(t,item));
        if (rule==null) throw new IllegalStateException("Missing market policy: "+key(t,item));
        return rule;
    }
    private static int capacity(Shop.Station t,ShopCatalog.Product item) { return capacities.get(key(t,item)); }
    private static int quantity(Ledger ledger,Shop.Station t,ShopCatalog.Product item,long now) {
        String k=key(t,item);
        var policy=policy(t,item);
        // Before migration only, calculate the effective old balance. Afterwards reads are pure.
        if (LogisticsLedger.active(ledger.orders) || resaleKeys.contains(k)) {
            var actual=ledger.goods.get(k);
            return actual==null?0:actual.count();
        }
        var stock=ledger.goods.getOrDefault(k,at(policy.orders()>1?0:policy.normal(),now));
        if (t==Shop.Station.HILL && policy.orders()==0 && stock.tick()<ledger.orders.getOrDefault("hillMissed",0L))
            now=Math.max(stock.tick()*PERIOD,now-PERIOD);
        return available(policy,stock,now);
    }

    private static int owned(Ledger ledger,Shop.Station t,ShopCatalog.Product item,long now) {
        String sku=key(t,item);
        return LogisticsLedger.owned(quantity(ledger,t,item,now),ledger.orders,sku)
                +(item.paired()?PlateStock.remainder(ledger.orders,sku):0);
    }
    private static void movement(Ledger ledger,Shop.Station t,ShopCatalog.Product item,int next,
                                 LogisticsLedger.Reason reason,long now) {
        int before=quantity(ledger,t,item,now);
        if (next==before) return;
        String k=key(t,item);
        ledger.goods.put(k,at(next,now));
        LogisticsLedger.moved(ledger.orders,k,reason,Math.abs(next-before),now);
    }
    private static void addSupply(Ledger ledger,Shop.Station t,ShopCatalog.Product item,int requested,
                                  LogisticsLedger.Reason reason,long now) {
        int n=LogisticsLedger.importUnits(requested,owned(ledger,t,item,now),policy(t,item).normal());
        if (n>0) movement(ledger,t,item,quantity(ledger,t,item,now)+n,reason,now);
    }
    private static void validateLogistics(Ledger ledger) {
        LogisticsLedger.validate(ledger.orders);
        SupplyClaimLedger.validate(ledger.orders);
        validateUsed(ledger);
        PlateStock.validate(ledger.orders);
        // A paid receipt is never silently clipped, even if an administrator lowered capacity.
        for (String k:offersByKey.keySet()) {
            var stock=ledger.goods.get(k);
            if (LogisticsLedger.owned(stock==null?0:stock.count(),ledger.orders,k)+PlateStock.remainder(ledger.orders,k)>LogisticsLedger.LIMIT)
                throw new IllegalStateException("Logistics exceeds storage limit: "+k);
        }
    }
    static void validateUsed(Ledger ledger) {
        var shelf=new HashMap<String,Integer>();
        var pending=new HashMap<String,Integer>();
        for (var lot:ledger.used.values()) {
            var k=lot.sku(); var stock=ledger.goods.get(k);
            shelf.put(k,stock==null?0:stock.count());
            pending.put(k,LogisticsLedger.pending(ledger.orders,k));
        }
        UsedStock.validate(ledger.used,shelf,pending);
    }
    private static List<ShopCatalog.Product> uniqueProducts(Shop.Station t) {
        var seen=new HashSet<String>();
        return new ArrayList<>(products.get(t).stream().filter(p->seen.add(key(t,p))).toList());
    }
    record DeficitOrder(String sku,ItemStack stack,int units) {}
    private record DeficitPools(List<DeficitOrder> normal,List<DeficitOrder> special) {}
    private static DeficitPools deficitPools() {
        if (state==null) return new DeficitPools(List.of(),List.of());
        var station=Shop.Station.HILL; long now=System.currentTimeMillis();
        var normal=new ArrayList<DeficitOrder>(); var special=new ArrayList<DeficitOrder>();
        for (var item:uniqueProducts(station)) {
            String sku=key(station,item);
            if (!offersByKey.containsKey(sku) || item.buyCents()<=0 || item.plate() || item.buybackOnly() || Safes.product(item)) continue;
            boolean uncommon=item.category()==ShopMenu.Category.ATTACHMENTS && item.buyCents()>=1800;
            if (!uncommon && item.category()!=ShopMenu.Category.FOOD && item.category()!=ShopMenu.Category.AMMO) continue;
            int missing=policy(station,item).normal()-owned(state,station,item,now);
            if (missing<=0) continue;
            var stack=item.newStack(); if (stack.isEmpty()) continue;
            int units=Math.min(missing,Math.min(3*stack.getCount(),3*stack.getMaxStackSize()));
            if (units<=0) continue;
            (uncommon?special:normal).add(new DeficitOrder(sku,stack.copyWithCount(1),units));
        }
        return new DeficitPools(normal,special);
    }
    /** A normal candidate must exist so the unchanged 90% normal roll cannot fail. */
    static boolean hasDeficitOrder() {
        return state!=null && SupplyClaimLedger.hasRoom(state.orders) && !deficitPools().normal().isEmpty();
    }
    static DeficitOrder deficitOrder(boolean rare) {
        if (state==null || !SupplyClaimLedger.hasRoom(state.orders)) return null;
        var pools=deficitPools();
        var pool=rare && !pools.special().isEmpty()?pools.special():pools.normal();
        return pool.isEmpty()?null:pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }

    private static void planImport(Ledger ledger,Shop.Station t,long now) {
        var route=logistics.route(t);
        var random=ThreadLocalRandom.current();
        LogisticsLedger.clearPlan(ledger.orders,t.name());
        LogisticsLedger.next(ledger.orders,t.name(),now+60000L*random.nextInt(route.minMinutes(),route.maxMinutes()+1));
        var candidates=new ArrayList<LogisticsLedger.Candidate>();
        for (var p:uniqueProducts(t)) {
            var rule=policy(t,p);
            if (rule.orders()>0) continue;
            candidates.add(new LogisticsLedger.Candidate(key(t,p),owned(ledger,t,p,now),rule.normal(),rule.pack(),
                    rule.passive(),uncommon(name(p))));
        }
        var manifest=LogisticsLedger.manifest(candidates,route.lines(),route.minPacks(),route.maxPacks(),random);
        manifest.forEach((k,n)->LogisticsLedger.plan(ledger.orders,k,n));
    }
    private static void rearm() {
        nextLogisticsAt=Long.MAX_VALUE;
        if (state==null) return;
        int claims=SupplyClaimLedger.positionCount(state.orders);
        int warning=SupplyClaimLedger.warningLevel(claims);
        if (warning>supplyClaimWarningLevel) {
            Utopia.LOGGER.warn("Utopia supply claim ledger: {}/{} positions; at capacity new deficit jobs are suspended. Do not delete claim records.",claims,SupplyClaimLedger.MAX_POSITIONS);
            supplyClaimWarningLevel=warning;
        }
        for (String k:offersByKey.keySet()) {
            long due=LogisticsLedger.due(state.orders,k);
            if (due>0) nextLogisticsAt=Math.min(nextLogisticsAt,due);
        }
        for (var t:Shop.Station.values()) if (t!=Shop.Station.EDIK) {
            long due=LogisticsLedger.next(state.orders,t.name());
            if (due>0) nextLogisticsAt=Math.min(nextLogisticsAt,due);
        }
    }
    /** Only the server thread invokes this. No scanning or I/O when no deadline is due. */
    static void logisticsTick() {
        if (Performance.enabled() && state!=null) {
            Performance.Gauge.MARKET_USED_LOTS.set(state.used.size());
            if (store!=null) store.samplePerformance();
        }
        long now=System.currentTimeMillis();
        if (state==null || committing || now<nextLogisticsAt || now<retryLogisticsAt) return;
        committing=true;
        try {
            var next=state.copy();
            for (String k:offersByKey.keySet()) {
                var receipt=LogisticsLedger.release(next.orders,k,now);
                if (receipt.units()==0) continue;
                var stock=next.goods.get(k);
                int current=stock==null?0:stock.count();
                int n=Math.addExact(current,receipt.units());
                if (n>LogisticsLedger.LIMIT) throw new IllegalStateException("Receipt overflow: "+k);
                next.goods.put(k,at(n,now));
                UsedStock.release(next.used,k);
            }
            for (var t:Shop.Station.values()) {
                if (t==Shop.Station.EDIK || LogisticsLedger.next(next.orders,t.name())>now) continue;
                long blocked=next.orders.getOrDefault(t+"Blocked",0L);
                if (blocked>now) {
                    // Same saved manifest; the incident postpones it, it does not reroll it.
                    LogisticsLedger.next(next.orders,t.name(),blocked);
                    continue;
                }
                for (var p:uniqueProducts(t)) {
                    int n=LogisticsLedger.planned(next.orders,key(t,p));
                    if (n>0) addSupply(next,t,p,n,LogisticsLedger.Reason.IMPORT,now);
                }
                // A filled warehouse returns unused imports to the supplier. One overdue delivery,
                // not an unbounded replay of every missed interval while the server was offline.
                planImport(next,t,now);
            }
            validateLogistics(next);
            store.write(new Prepared(null,next,null,null),null);
            state=next;
            retryLogisticsAt=0;
            rearm();
        } catch (IOException|RuntimeException ex) {
            PlayerWallet.requireKnownOutcome(ex);
            retryLogisticsAt=now+10000;
            PlayerWallet.reportFailure("Cannot commit logistics delivery",ex);
        } finally { committing=false; }
    }

    /** One canonical, public offer per SKU. Special/personal offers stay private. */
    private static List<ShopCatalog.Product> infoProducts(Shop.Station station) {
        var result=new ArrayList<ShopCatalog.Product>(); var seen=new HashSet<String>();
        for (var item:catalog(station)) {
            if (Safes.product(item) || !permitted(station,item,false) || !item.available() || !seen.add(key(station,item))) continue;
            result.add(item);
        }
        return result;
    }
    private static long infoAsk(Ledger ledger,Shop.Station station,ShopCatalog.Product item,long now) {
        return EconomyMath.ask(item.buyCents(),owned(ledger,station,item,now),policy(station,item).normal(),0,config.rates);
    }
    private static boolean sampleInfo(Ledger ledger,long now) {
        if (!InfoStats.due(ledger.orders,now)) return false;
        var quotes=new TreeMap<String,Long>();
        for (var station:Shop.Station.values()) {
            if (station==Shop.Station.EDIK) continue;
            for (var item:infoProducts(station)) {
                String k=key(station,item);
                if (resaleKeys.contains(k) && owned(ledger,station,item,now)==0) continue;
                quotes.put(InfoStats.quoteKey(k,item.quantity()),infoAsk(ledger,station,item,now));
            }
        }
        return InfoStats.sample(ledger.orders,now,quotes);
    }
    /** A single bounded snapshot at each two-hour boundary. No writes on requests. */
    static void infoTick() {
        long now=System.currentTimeMillis();
        if (state==null || committing || now<nextInfoAt) return;
        committing=true;
        try {
            var next=state.copy();
            if (sampleInfo(next,now)) {
                InfoStats.validate(next.orders);
                store.write(new Prepared(null,next,null,null),null);
                state=next;
            }
            nextInfoAt=InfoStats.nextSample(now);
        } catch (IOException|RuntimeException ex) {
            PlayerWallet.requireKnownOutcome(ex);
            nextInfoAt=now+60000;
            PlayerWallet.reportFailure("Cannot commit economy price observation",ex);
        } finally { committing=false; }
    }
    static EconomyNetwork.Brief infoBrief(Shop.Station station,long nonce) {
        if (state==null || station==Shop.Station.EDIK) return null;
        long now=System.currentTimeMillis();
        if (infoCacheState!=state) { infoCache.clear(); infoCacheState=state; }
        var cached=infoCache.get(station);
        if (cached!=null && now>=cached.at() && now-cached.at()<2000)
            return new EconomyNetwork.Brief(station.ordinal(),nonce,cached.at(),cached.since(),cached.rows());
        var rows=new ArrayList<EconomyNetwork.Row>();
        for (var item:infoProducts(station)) {
            String k=key(station,item);
            var price=offer(station,item,0);
            int shelf=quantity(state,station,item,now), normal=policy(station,item).normal(), cap=capacity(station,item);
            if (price.resale() && shelf==0 && price.pending()==0) continue;
            var sample=item.newStack();
            var sale=sale(state,station,sample,now);
            long bid=sale!=null && sale.quote().restriction()==ShopMenu.Result.NONE?sale.quote().cents():0;
            // Retained paired lots are quarantined. Never advertise them as purchasable.
            if (item.paired()) shelf=price.units();
            String label=item.variant().isEmpty()?sample.getItem().getDescriptionId():name(item);
            var history=InfoStats.history(state.orders,InfoStats.quoteKey(k,item.quantity()),now).stream()
                    .map(p->new EconomyNetwork.Point(p.at(),p.cents())).toList();
            rows.add(new EconomyNetwork.Row(k,label,item.quantity(),shelf,price.units(),shelf-price.units(),price.pending(),normal,cap,
                    price.planned(),price.intakeMinutes(),price.supplyMinutes(),price.delayed(),price.resale(),price.cents(),Math.max(0,bid),history));
        }
        rows.sort(Comparator.comparingLong((EconomyNetwork.Row r)->1000L*r.shelf()/r.normal()).thenComparing(EconomyNetwork.Row::sku));
        var brief=new EconomyNetwork.Brief(station.ordinal(),nonce,now,InfoStats.since(state.orders),rows);
        infoCache.put(station,brief); return brief;
    }
    static long infoSince() { return state==null?0:InfoStats.since(state.orders); }
    static InfoStats.Cash infoCash() { return InfoStats.cash(state.orders); }
    static InfoStats.Cash infoRecent() { return InfoStats.recent(state.orders,System.currentTimeMillis()); }
    static InfoStats.Trade infoTrade(Shop.Station station) { return InfoStats.trade(state.orders,station.name()); }
    static Map<String,InfoStats.Trade> infoItems(Shop.Station station) { return InfoStats.items(state.orders,station.name()); }
    static String infoAudit() {
        if (state==null) return "Market unavailable";
        validateLogistics(state); InfoStats.validate(state.orders);
        long ready=state.used.values().stream().filter(UsedStock.Lot::ready).count();
        long pending=0;
        for (String k:offersByKey.keySet()) pending+=LogisticsLedger.pending(state.orders,k);
        return "SKU: "+offersByKey.size()+"; on intake: "+pending+"; exact lots: "+state.used.size()+" (ready "+ready+"); invariants OK; Economy Polish flows (cents): "+InfoStats.flows(state.orders);
    }

    static boolean tag(ShopCatalog.Product p) {
        return p!=null && p.itemId().getNamespace().equals("utopia")
                && TrophyPrices.IDS.contains(name(p));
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
        if (state==null || committing) return false;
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
            supply(next,t,now,LogisticsLedger.Reason.EVENT);
        } else {
            if (t==Shop.Station.MEDICAL) next.orders.put(t+"Skip",1L);
            else next.orders.put(t+"Blocked",now+(t==Shop.Station.HILL?60:45)*60000L);
            Set<String> seen=new HashSet<>();
            for (var item:products.get(t)) {
                if (!seen.add(key(t,item))) continue;
                var rule=policy(t,item);
                if (t==Shop.Station.MEDICAL && rule.orders()==0) continue;
                int n=quantity(next,t,item,now);
                int used=UsedStock.units(next.used,key(t,item),true);
                int kept=used+MarketRules.afterLoss(t.name(),item.category()==ShopMenu.Category.FOOD,n-used);
                movement(next,t,item,kept,LogisticsLedger.Reason.INCIDENT_LOSS,now);
            }
            if (t==Shop.Station.HILL) next.orders.put("hillMissed",now/PERIOD+1);
        }
        try { store.write(new Prepared(null,next,null,null),null); }
        catch (IOException|RuntimeException ex) { PlayerWallet.requireKnownOutcome(ex); Utopia.LOGGER.error("Incident settlement failed",ex); return false; }
        state=next;
        rearm();
        return true;
    }

    public static void participation(ServerPlayer player,Shop.Station owner) {
        if (!NewPlayerExperience.canStart(player) || !PlayerWallet.initialize(player)) return;
        var journal=TransactionService.journal(player);
        TransactionService.reputation(journal,owner.name(),1);
        if (TransactionService.commit(player,Map.of(),PlayerWallet.balance(player),journal,null).ok())
            Contracts.sync(player,"Зачистка • +1 репутации");
        else player.sendSystemMessage(net.minecraft.network.chat.Component.literal("Не удалось сохранить репутацию"));

    }
    static Offer offer(Shop.Station t,ShopCatalog.Product item,int rep) {
        return offer(t,item,rep,null);
    }
    static Offer offer(Shop.Station t,ShopCatalog.Product item,int rep,RefreshStock refresh) {
        if (item.buybackOnly()) return new Offer(0,0,0,0,true,0,0,0,0,0,0,false);
        if (Safes.product(item)) return new Offer(Safes.price(t),1,1,0,false,0,0,0,0,0,0,false);
        long now=System.currentTimeMillis();
        String k=key(t,item);
        int count=quantity(state,t,item,now);
        int normal=policy(t,item).normal();
        int pending=LogisticsLedger.pending(state.orders,k);
        int planned=LogisticsLedger.planned(state.orders,k);
        long routeDue=LogisticsLedger.next(state.orders,t.name());
        long blocked=state.orders.getOrDefault(t+"Blocked",0L);
        long supplyDue=Math.max(routeDue,blocked);
        var last=LogisticsLedger.movement(state.orders,k);
        // Intake stock affects quotes and capacity now, but is not yet available to buy.
        long price=EconomyMath.ask(item.buyCents(),count+pending+(item.paired()?PlateStock.remainder(state.orders,k):0),normal,ContractBook.discount(rep),config.rates);
        int generic=refresh!=null && refresh.source()==state
                ?refresh.index().generic(count,k):UsedStock.generic(count,state.used,k);
        return new Offer(price,generic/item.quantity(),generic,normal,resaleKeys.contains(k),pending,
                LogisticsLedger.minutes(LogisticsLedger.due(state.orders,k),now),planned,
                planned==0?0:LogisticsLedger.minutes(supplyDue,now),last.reason().ordinal(),last.units(),planned>0 && blocked>now && blocked>=routeDue);
    }
    static ShopCatalog.Quote quote(Shop.Station t,ItemStack stack) {
        var sale=sale(t,stack);
        return sale==null?null:sale.quote();
    }
    static Sale sale(Shop.Station t,ItemStack stack) {
        return sale(state,t,stack,System.currentTimeMillis());
    }
    static Sale sale(Ledger ledger,Shop.Station t,ItemStack stack,long now) {
        var q=ShopCatalog.quote(t,stack);
        if (q==null) return null;
        var item=ShopCatalog.match(t,stack);
        boolean ambush=ShopCatalog.ambushTag(t,stack);
        // Preserve the active-incident gate for historical faction trophies only.
        if (!ambush && tag(item) && Set.of("raider_tag","north_tag","looter_tag").contains(name(item))
                && com.makar.utopia.boundary.Incidents.fighting(t)) return null;
        var offers=item==null?null:offersByKey.get(key(t,item));
        boolean recycle=TradeCondition.recycleOnly(item,stack);
        boolean stocked=!recycle && !ambush && !tag(item) && offers!=null;
        int n=stocked?owned(ledger,t,item,now):0;
        int normal=stocked?policy(t,item).normal():0;
        int cap=stocked?capacity(t,item):0;
        int count=Math.min(64,stack.getCount());
        boolean plate=stocked && TradeCondition.pairIntake(item,stack);
        int tail=plate?PlateStock.remainder(ledger.orders,key(t,item)):0;
        if (stocked) count=Math.min(count,plate?PlateStock.room(n,cap,tail):EconomyMath.room(n,cap));
        var restriction=q.restriction();
        if (!recycle && item!=null && item.paired() && !stocked) restriction=ShopMenu.Result.NO_VALUE;
        if ((stocked || item!=null && item.buybackOnly()) && restriction==ShopMenu.Result.NONE && UsedItems.bound(stack)) restriction=ShopMenu.Result.BOUND_ITEM;
        if (stocked && restriction==ShopMenu.Result.NONE && !UsedStock.room(ledger.used)) {
            try { if (UsedItems.requiresLot(stack,offers)) restriction=ShopMenu.Result.SECONDARY_FULL; }
            catch (RuntimeException ex) { restriction=ShopMenu.Result.SECONDARY_DATA; }
        }
        if (restriction==ShopMenu.Result.NONE && count==0) restriction=ShopMenu.Result.STOCK_FULL;
        var totals=new ArrayList<Long>();
        long total=0, first=0;
        int largest=restriction==ShopMenu.Result.NONE && count>0 && stocked?largestPack(offers):0;
        long partsBid=0;
        if (restriction==ShopMenu.Result.NONE && item!=null) {
            var parts=ShopCatalog.pricedAttachments(item,stack);
            if (parts==null) restriction=ShopMenu.Result.REMOVE_ATTACHMENTS;
            else for (var part:parts) partsBid=Math.addExact(partsBid,PriceGuard.attachmentBid(part));
        }
        if (restriction==ShopMenu.Result.NONE) for (int i=0;i<count;i++) {
            long unit=stocked?marginal(q.cents(),n+(plate?PlateStock.extra(i,tail):i),normal,offers,largest):q.cents();
            if (item!=null && !tag(item)) unit=PriceGuard.limit(item,unit);
            unit=Math.addExact(unit,partsBid);
            if (unit<=0) break;
            if (i==0) first=unit;
            total=Math.addExact(total,unit);
            totals.add(total);
        }
        if (restriction==ShopMenu.Result.NONE && totals.isEmpty()) restriction=ShopMenu.Result.NO_VALUE;
        return new Sale(new ShopCatalog.Quote(first,q.gun(),restriction),totals,n,normal,cap);
    }

    private static void supply(Ledger ledger,Shop.Station t,long now,LogisticsLedger.Reason reason) {
        String key=t.name();
        long tick=now/PERIOD;
        boolean skip=ledger.orders.remove(t+"Skip")!=null;
        boolean blocked=ledger.orders.getOrDefault(t+"Blocked",0L)>now;
        long last=ledger.orders.getOrDefault(key+"Time",tick);
        long total=1+(tick-last>=4 ? 0 : ledger.orders.getOrDefault(key,0L));
        ledger.orders.put(key,total);
        ledger.orders.put(key+"Time",tick);
        var candidates=uniqueProducts(t);
        var random=ThreadLocalRandom.current();
        Collections.shuffle(candidates,random);
        // Retain order-gated imports, preferring those when their threshold has been reached.
        candidates.sort(Comparator.<ShopCatalog.Product,Boolean>comparing(p->policy(t,p).orders()==0)
                .thenComparingInt(p->(int)(100L*owned(ledger,t,p,now)/policy(t,p).normal())));
        int limit=reason==LogisticsLedger.Reason.EVENT?logistics.eventLines:logistics.contractLines;
        int supplied=0;
        for (var item:candidates) {
            var rule=policy(t,item);
            if (rule.orders()>0 && (skip || blocked && (t!=Shop.Station.MARKET || total%8!=0))) continue;
            if (!unlock(total,rule) || owned(ledger,t,item,now)>=rule.normal()) continue;
            addSupply(ledger,t,item,rule.pack(),reason,now);
            if (++supplied>=limit) break;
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
            int used=UsedStock.units(ledger.used,key,true);
            int remaining=used+afterMissedContract(policy(station,item),current-used);
            if (current-used<item.quantity() || remaining==current) continue;
            movement(ledger,station,item,remaining,LogisticsLedger.Reason.MISSED,now);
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
            addSupply(ledger,Shop.Station.HILL,item,loads*rule.pack(),LogisticsLedger.Reason.CRATES,now);
        }
    }

    static boolean eventClaimed(long id) { return state.event>=id; }

    static long nextSupplyGeneration(net.minecraft.server.level.ServerLevel level,net.minecraft.core.BlockPos pos) {
        return state==null?0:SupplyClaimLedger.nextGeneration(state.orders,level.dimension().location().toString(),pos.asLong());
    }
    static boolean supplyClaimed(net.minecraft.server.level.ServerLevel level,net.minecraft.core.BlockPos pos,long generation) {
        return state!=null && SupplyClaimLedger.claimed(state.orders,level.dimension().location().toString(),pos.asLong(),generation);
    }
    static boolean supplyClaimAvailable(net.minecraft.server.level.ServerLevel level,net.minecraft.core.BlockPos pos,long generation) {
        return state!=null && SupplyClaimLedger.canClaim(state.orders,level.dimension().location().toString(),pos.asLong(),generation);
    }
    static PortLease port() { return state==null?null:state.port; }
    public static PressureRun pressure() { return state==null?null:state.pressure; }

    static boolean updatePort(PortLease lease) {
        if (committing) return false;
        var next=state.withPort(lease);
        try { store.write(new Prepared(null,next,null,null),null); }
        catch (IOException|RuntimeException ex) { PlayerWallet.requireKnownOutcome(ex); Utopia.LOGGER.error("Cannot save port store",ex); return false; }
        state=next;
        return true;
    }

    static Result commit(ServerPlayer p, Map<Integer,ItemStack> changes,long balance,CompoundTag journal,
                         Change trade,List<Shop.Station> missed,Shop.Station delivery) {
        return guarded(p,()->apply(p,changes,balance,journal,trade,missed,delivery,null));
    }
    static Result commitRedemption(ServerPlayer p,Map<Integer,ItemStack> changes,long balance,String source) {
        if (!source.equals("trophy") && !source.equals("trainer")) return Result.INVALID_DATA;
        return guarded(p,()->apply(p,changes,balance,null,null,List.of(),null,source));
    }

    static Result commitBatch(ServerPlayer p,BatchSale.Plan plan) {
        return guarded(p,()->{
            if (state!=plan.draft().base || !plan.current(p)) return Result.CONFLICT;
            long commodities=0;
            for (var total:plan.totals().values()) commodities=Math.addExact(commodities,total.cents());
            long trophies=plan.quote().payment()-commodities;
            return finish(p,plan.inventory().changes(),plan.balance(),plan.journal(),null,List.of(),null,
                    plan.draft().candidate,plan.now(),true,plan.totals(),"trophy",trophies);
        });
    }

    private static Result guarded(ServerPlayer p,java.util.function.Supplier<Result> operation) {
        if (committing) return Result.BUSY;
        if (state==null || StaffMode.active(p) || !PlayerWallet.ready(p) || !consistent(p)) return Result.WALLET_UNAVAILABLE;
        long started=Performance.Time.TRANSACTION.start();
        committing=true;
        try {
            var result=operation.get();
            if (result.ok()) Performance.committed();
            return result;
        } finally {
            committing=false;
            Performance.Time.TRANSACTION.end(started);
        }
    }

    static boolean consistent(ServerPlayer player) {
        if (store!=null && store.consistent(player.getUUID(),PlayerWallet.token(player))) return true;
        PlayerWallet.reportFailure("Market transaction mismatch for "+player.getUUID(),
                new IOException("Cannot reconcile live wallet with market"));
        return false;
    }

    // Apply just the inventory-backed market movement. No publication or journal side effects here.
    static Result applyTrade(ServerPlayer p,Ledger next,Change trade,Map<Integer,ItemStack> changes,long now) {
        // Recycling is a cash-only redemption; no generic stock, intake or exact lot is created.
        if (trade.units>0 && trade.source!=null && TradeCondition.recycleOnly(trade.product,trade.source)) {
            if (trade.lotId!=null || trade.expectedStock!=-1 || UsedItems.bound(trade.source)
                    || !trade.product.equals(ShopCatalog.match(trade.owner,trade.source)) || changes.size()!=1)
                return Result.CONFLICT;
            var bid=sale(next,trade.owner,trade.source,now);
            if (bid==null || bid.quote().restriction()!=ShopMenu.Result.NONE
                    || trade.units>bid.totals().size() || trade.payment!=bid.totals().get(trade.units-1))
                return Result.CONFLICT;
            var change=changes.entrySet().iterator().next();
            var actual=p.getInventory().getItem(change.getKey());
            if (!ItemStack.matches(actual,trade.source)
                    || !actual.save(new CompoundTag()).equals(trade.source.save(new CompoundTag()))
                    || !UsedItems.preservesRemainder(actual,change.getValue(),actual.getCount()-trade.units))
                return Result.CONFLICT;
            return Result.COMMITTED;
        }
        String k=key(trade.owner,trade.product);
        if (offersByKey.containsKey(k)) {
            int beforeTrade=quantity(next,trade.owner,trade.product,now);
            boolean plate=trade.product.paired();
            int total=owned(next,trade.owner,trade.product,now);
            if (plate && (trade.lotId!=null || trade.product.newStack().isEmpty())) return Result.CONFLICT;
            // Purchases validate shelf stock, sales validate total stock used in the marginal quote.
            int generic=UsedStock.generic(beforeTrade,next.used,k);
            int quoted=trade.units>0?total:trade.lotId!=null?beforeTrade:generic;
            if (trade.expectedStock>=0 && quoted!=trade.expectedStock) return Result.CONFLICT;
            if (trade.units>0) {
                if (trade.source==null || trade.units>trade.source.getCount()) return Result.CONFLICT;
                int incoming=trade.units;
                if (TradeCondition.pairIntake(trade.product,trade.source)) {
                    var price=sale(next,trade.owner,trade.source,now);
                    if (price==null || price.quote().restriction()!=ShopMenu.Result.NONE
                            || trade.units>price.totals().size() || trade.payment!=price.totals().get(trade.units-1)
                            || changes.size()!=1) return Result.CONFLICT;
                    var change=changes.entrySet().iterator().next();
                    var actual=p.getInventory().getItem(change.getKey());
                    if (!ItemStack.matches(actual,trade.source)
                            || !UsedItems.preservesRemainder(actual,change.getValue(),actual.getCount()-trade.units))
                        return Result.CONFLICT;
                    incoming=PlateStock.recycle(next.orders,k,trade.units);
                } else if (EconomyMath.adjust(total,incoming,capacity(trade.owner,trade.product))<0) return Result.CONFLICT;
                var match=ShopCatalog.match(trade.owner,trade.source);
                if (match==null || !key(trade.owner,match).equals(k)) return Result.CONFLICT;
                long delay=logistics.delay(trade.product.category());
                if (UsedItems.bound(trade.source)) return Result.INVALID_DATA;
                try {
                    if (UsedItems.requiresLot(trade.source,offersByKey.get(k))) {
                        var payload=UsedItems.capture(trade.source,trade.units);
                        var lot=new UsedStock.Lot(k,trade.units,payload,now,delay==0);
                        if (!UsedStock.add(next.used,UUID.randomUUID().toString(),lot)) return Result.CONFLICT;
                    }
                } catch (IOException|RuntimeException ex) { return Result.INVALID_DATA; }
                if (incoming>0) {
                    if (delay>0) LogisticsLedger.accept(next.orders,k,incoming,now,delay);
                    else movement(next,trade.owner,trade.product,beforeTrade+incoming,LogisticsLedger.Reason.PLAYER_SUPPLY,now);
                }
            } else {
                if (trade.lotId!=null) {
                    if (UsedStock.take(next.used,trade.lotId,k,-trade.units)==null) return Result.CONFLICT;
                } else if (generic < -trade.units) return Result.CONFLICT;
                int n=EconomyMath.adjust(beforeTrade,trade.units,capacity(trade.owner,trade.product));
                if (n<0) return Result.CONFLICT;
                movement(next,trade.owner,trade.product,n,LogisticsLedger.Reason.PURCHASE,now);
            }
        } else if (trade.units<0 || trade.product.paired()) return Result.CONFLICT;
        else if (trade.product.buybackOnly()) {
            // Buyback-only goods may have wear-adjusted bids (Acacia), unlike powder.
            if (trade.source==null || UsedItems.bound(trade.source) || trade.units<=0
                    || !trade.product.equals(ShopCatalog.match(trade.owner,trade.source))) return Result.CONFLICT;
            var bid=sale(next,trade.owner,trade.source,now);
            if (bid==null || bid.quote().restriction()!=ShopMenu.Result.NONE
                    || trade.units>bid.totals().size() || trade.payment!=bid.totals().get(trade.units-1))
                return Result.CONFLICT;
        }
        return Result.COMMITTED;
    }

    private static Result apply(ServerPlayer p, Map<Integer,ItemStack> changes,long balance,CompoundTag journal,
                                 Change trade,List<Shop.Station> missed,Shop.Station delivery,String cashSource) {
        var before=PlayerWallet.journal(p);
        if (balance<0) return Result.BALANCE_LIMIT;
        long beforeBalance=PlayerWallet.balance(p);
        if (journal==null && trade==null && missed.isEmpty() && delivery==null && balance==beforeBalance)
            return PlayerWallet.jsonActive()?NamedPlayerTransactions.commit(p,changes,balance,null,store,null,unused->{}):PlayerWallet.persist(p,changes,balance,null,null);
        var next=state.copy();
        long now=System.currentTimeMillis();
        boolean modified=trade!=null || balance!=beforeBalance;
        if (trade!=null) {
            var applied=applyTrade(p,next,trade,changes,now);
            if (!applied.ok()) return applied;
            // Non-stock redemptions do not create an invisible balance. Keep the existing trade/story event.
            if (journal==null) journal=before.copy();
            if (!TrustStory.progress(journal,TrustStory.Goal.TRADE,trade.owner.name()))
                TrustStory.work(journal,false,System.currentTimeMillis());
        }
        long redemption=cashSource==null?0:balance-beforeBalance;
        if (redemption<0) return Result.INVALID_DATA;
        return finish(p,changes,balance,journal,trade,missed,delivery,next,now,modified,Map.of(),cashSource,redemption);
    }

    private static Result finish(ServerPlayer p,Map<Integer,ItemStack> changes,long balance,CompoundTag journal,
                                 Change trade,List<Shop.Station> missed,Shop.Station delivery,Ledger next,long now,
                                 boolean modified,Map<String,BatchSale.Total> totals,String cashSource,long redemption) {
        var before=PlayerWallet.journal(p);
        long beforeBalance=PlayerWallet.balance(p);
        if (journal!=null) {
            var oldRun=PortStore.run(before);
            var oldPressure=Pressure.run(before);
            var newPressure=Pressure.run(journal);
            var current=state.pressure;
            if (!oldPressure.hasUUID(Pressure.KEY) && newPressure.hasUUID(Pressure.KEY)) {
                if (current!=null && current.live(now)) return Result.CONFLICT;
                next=next.withPressure(new PressureRun(newPressure.getUUID(Pressure.KEY),p.getUUID(),newPressure.getLong("until"),0));
                modified=true;
            } else if (current!=null && oldPressure.hasUUID(Pressure.KEY)
                    && current.id().equals(oldPressure.getUUID(Pressure.KEY)) && PlayerOwners.matches(current.owner(),p)) {
                if (!newPressure.hasUUID(Pressure.KEY)) {
                    next=next.withPressure(current.release());
                    modified=true;
                } else if (oldPressure.getInt("step")==0 && newPressure.getInt("step")==1) {
                    if (!current.searching(now)) return Result.CONFLICT;
                    next=next.withPressure(current.finish(now));
                    modified=true;
                }
            }
            var newRun=PortStore.run(journal);
            if (newRun.hasUUID(PortStore.KEY) && !oldRun.hasUUID(PortStore.KEY)) {
                if (state.port!=null && state.port.live(now)) return Result.CONFLICT;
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
                        || !state.port.available(slot,now) || slot==state.port.spare()) return Result.CONFLICT;
                next=next.withPort(state.port.take(slot,now));
                modified=true;
            }
            if (journal.hasUUID(Shipment.RUN) && (!before.hasUUID(Shipment.RUN)
                    || !before.getUUID(Shipment.RUN).equals(journal.getUUID(Shipment.RUN))
                    || before.getInt(Shipment.SLOT)!=journal.getInt(Shipment.SLOT))) {
                UUID run=journal.getUUID(Shipment.RUN);
                int slot=journal.getInt(Shipment.SLOT);
                long mask=collected(run);
                if (!FieldRules.available(mask,slot)) return Result.CONFLICT;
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
            // The generation claim and the inventory image are one market/player commit.
            // A stale saved chunk can never authorize a second grant for the same generation.
            var oldSupply=SupplyContracts.run(before,"delivery_hill");
            var newSupply=SupplyContracts.run(journal,"delivery_hill");
            long[] oldSeen=oldSupply.getLongArray("seen"),newSeen=newSupply.getLongArray("seen");
            if (SupplyContracts.active(newSupply) && newSeen.length>0 && !Arrays.equals(oldSeen,newSeen)) {
                if (!SupplyContracts.active(oldSupply) || !oldSupply.hasUUID(ContractAttempt.KEY)
                        || !ContractAttempt.matches(newSupply,oldSupply.getUUID(ContractAttempt.KEY))
                        || oldSupply.getInt("step")!=0 || newSeen.length!=oldSeen.length+1
                        || newSeen.length>3 || !Arrays.equals(oldSeen,Arrays.copyOf(newSeen,oldSeen.length))
                        || newSupply.getInt("received")<=oldSupply.getInt("received")
                        || newSupply.getInt("received")>newSupply.getInt("total")) return Result.CONFLICT;
                long position=newSeen[newSeen.length-1];
                var pos=net.minecraft.core.BlockPos.of(position); var level=p.serverLevel();
                if (!SupplyClaimLedger.claim(next.orders,level.dimension().location().toString(),position,
                        HillContractBlocks.generation(level,pos))) return Result.CONFLICT;
                modified=true;
            }
            var receipt=journal.getCompound(SupplyContracts.RECEIPT);
            var previousReceipt=before.getCompound(SupplyContracts.RECEIPT);
            boolean actualSupply=receipt.hasUUID("attempt") && !receipt.equals(previousReceipt);
            if (actualSupply) {
                var run=SupplyContracts.run(before,"delivery_hill");
                int returnedUnits=receipt.getInt(SupplyContracts.DELIVERED);
                String sku=receipt.getString(SupplyContracts.SKU);
                if (!SupplyContracts.active(run) || !ContractAttempt.matches(run,receipt.getUUID("attempt"))
                        || journal.getCompound("active").contains("delivery_hill") || run.getInt("step")!=1
                        || !sku.equals(run.getString(SupplyContracts.SKU)) || returnedUnits<0 || returnedUnits>run.getInt("total")) return Result.CONFLICT;
                var items=offersByKey.get(sku);
                if (returnedUnits>0) {
                    if (items==null || items.isEmpty() || !sku.startsWith("HILL/")) return Result.CONFLICT;
                    var item=items.get(0); var station=Shop.Station.HILL;
                    int ownedUnits=owned(next,station,item,now);
                    // A previously issued order is an obligation, not a new voluntary sale.
                    // Keep the entire receipt as shelf overflow. Regular intake/imports still
                    // respect their configured caps; purchases reduce excess without clipping it.
                    if (!ReliabilityRules.contractIntake(ownedUnits,returnedUnits,LogisticsLedger.LIMIT)) return Result.CONFLICT;
                    movement(next,station,item,Math.addExact(quantity(next,station,item,now),returnedUnits),LogisticsLedger.Reason.CONTRACT,now);
                    modified=true;
                }
            }
            if (delivery!=null && !actualSupply) {
                supply(next,delivery,now,LogisticsLedger.Reason.CONTRACT);
                modified=true;
            }
            if (!before.contains("supplySide") && journal.contains("supplySide") && !journal.getString("supplySide").equals("FREE")) {
                supply(next,Shop.Station.valueOf(journal.getString("supplySide")),now,LogisticsLedger.Reason.ONBOARDING);
                modified=true;
            }
            long event=journal.getLong("radioWin");
            if (event!=before.getLong("radioWin")) {
                next=next.award(event);
                if (next==null) return Result.CONFLICT;
                modified=true;
            }
        }
        for (var station:missed) modified|=missedContract(next,station,now);
        if (PlayerWallet.jsonActive() && (trade!=null && trade.payment>=0 || !totals.isEmpty())) {
            if(journal==null)journal=before.copy();
            var K=com.makar.utopia.persistence.player.PlayerStatisticsData.Key.SELL_OPERATIONS;
            if(!totals.isEmpty()) {
                PlayerStatistics.record(journal,K,1);
                for(var total:totals.values()) {
                    PlayerStatistics.record(journal,com.makar.utopia.persistence.player.PlayerStatisticsData.Key.SELL_UNITS,total.units());
                    PlayerStatistics.record(journal,com.makar.utopia.persistence.player.PlayerStatisticsData.Key.SELL_CENTS,total.cents());
                    PlayerStatistics.station(journal,total.station(),false,total.cents());
                }
            }
            if(trade!=null&&trade.payment>=0) {
                boolean buy=trade.units<0;
                PlayerStatistics.record(journal,buy?com.makar.utopia.persistence.player.PlayerStatisticsData.Key.BUY_OPERATIONS:K,1);
                PlayerStatistics.record(journal,buy?com.makar.utopia.persistence.player.PlayerStatisticsData.Key.BUY_UNITS:com.makar.utopia.persistence.player.PlayerStatisticsData.Key.SELL_UNITS,Math.abs((long)trade.units));
                PlayerStatistics.record(journal,buy?com.makar.utopia.persistence.player.PlayerStatisticsData.Key.BUY_CENTS:com.makar.utopia.persistence.player.PlayerStatisticsData.Key.SELL_CENTS,trade.payment);
                PlayerStatistics.station(journal,trade.owner,buy,trade.payment);
            }
        }
        if(PlayerWallet.jsonActive()&&redemption>0){
            if(journal==null)journal=before.copy();
            if("trophy".equals(cashSource))PlayerStatistics.record(journal,com.makar.utopia.persistence.player.PlayerStatisticsData.Key.TROPHY_CENTS,redemption);
            else if("trainer".equals(cashSource))PlayerStatistics.record(journal,com.makar.utopia.persistence.player.PlayerStatisticsData.Key.TRAINER_CENTS,redemption);
        }
        if (!modified) return PlayerWallet.jsonActive()?NamedPlayerTransactions.commit(p,changes,balance,journal,store,null,unused->{}):PlayerWallet.persist(p,changes,balance,journal,null);
        // Record only in the candidate ledger. Recovery selects it iff the wallet save commits.
        InfoStats.cash(next.orders,beforeBalance,balance,now);
        long accounted=0;
        for (var entry:totals.entrySet()) {
            var total=entry.getValue();
            InfoStats.trade(next.orders,total.station().name(),entry.getKey(),total.units(),total.cents(),now);
            InfoStats.flow(next.orders,"shop_sell",total.cents(),now);
            accounted=Math.addExact(accounted,total.cents());
        }
        if (trade!=null && trade.payment>=0) {
            InfoStats.trade(next.orders,trade.owner.name(),key(trade.owner,trade.product),trade.units,trade.payment,now);
            InfoStats.flow(next.orders,trade.units<0?"shop_buy":"shop_sell",trade.payment,now);
            accounted=Math.addExact(accounted,trade.units<0?-trade.payment:trade.payment);
        }
        if (redemption>0) {
            InfoStats.flow(next.orders,cashSource,redemption,now);
            accounted=Math.addExact(accounted,redemption);
        }
        long remainder=Math.subtractExact(balance-beforeBalance,accounted);
        if (remainder!=0) InfoStats.flow(next.orders,remainder>0?"other_in":"other_out",Math.abs(remainder),now);
        if(PlayerWallet.jsonActive()){
            var candidate=next;
            try{validateLogistics(candidate);}catch(RuntimeException ex){return Result.INVALID_DATA;}
            var result=NamedPlayerTransactions.commit(p,changes,balance,journal,store,candidate,txn->{store.confirmed(p.getUUID(),txn);state=candidate;});
            if(result.ok())rearm();return result;
        }
        var tx=UUID.randomUUID();
        try {
            validateLogistics(next);
            store.write(new Prepared(state,next,p.getUUID(),tx),PlayerWallet.token(p));
        } catch (IOException|RuntimeException e) {
            PlayerWallet.reportFailure("Cannot save market",e);
            return Result.MARKET_WRITE_FAILED;
        }
        var result=PlayerWallet.persist(p,changes,balance,journal,tx);
        if (!result.ok()) return result;
        store.confirmed(p.getUUID(),tx);
        state=next;
        rearm();
        return Result.COMMITTED;
    }

    /** Admin mutation: same WAL as gameplay, install validated RAM state inside commit. */
    static com.makar.utopia.persistence.player.TransactionCoordinator.LivePublication adminPublication(UUID actor,
            com.makar.utopia.persistence.player.PlayerProfile before,UUID txn,
            Map<com.makar.utopia.persistence.player.TransactionCoordinator.Store,byte[]> globals)throws IOException{
        return adminPublication(actor,before,txn,globals,false);
    }
    static com.makar.utopia.persistence.player.TransactionCoordinator.LivePublication adminOnlinePublication(UUID actor,
            com.makar.utopia.persistence.player.PlayerProfile before,UUID txn,
            Map<com.makar.utopia.persistence.player.TransactionCoordinator.Store,byte[]> globals)throws IOException{
        return adminPublication(actor,before,txn,globals,true);
    }
    private static com.makar.utopia.persistence.player.TransactionCoordinator.LivePublication adminPublication(UUID actor,
            com.makar.utopia.persistence.player.PlayerProfile before,UUID txn,
            Map<com.makar.utopia.persistence.player.TransactionCoordinator.Store,byte[]> globals,boolean online)throws IOException{
        if(!PlayerWallet.namedUsable()||state==null||committing||store==null||!NamedPlayerTransactions.adminIdle())throw new IOException("Market unavailable");
        if(PersistenceRuntime.onlineLocator(actor)!=online)throw new IOException("Administrative session changed");
        if(globals.isEmpty())return ()->{};
        if(globals.size()!=1||!globals.containsKey(com.makar.utopia.persistence.player.TransactionCoordinator.Store.MARKET))throw new IOException("Unexpected administrative participants");
        var next=store.adminCandidate(globals.get(com.makar.utopia.persistence.player.TransactionCoordinator.Store.MARKET),actor,before.marketReceipt(),txn);
        if(!state.goods.equals(next.goods)||!state.used.equals(next.used)||state.event!=next.event||!Objects.equals(state.port,next.port)||!Objects.equals(state.pressure,next.pressure))throw new IOException("Admin cash must not change stock or world state");
        validateLogistics(next);return ()->{store.confirmed(actor,txn);state=next;};
    }

    static void stop() {
        wipe=null;
        // Both durable copies already identify the committed ledger. Keep its recovery evidence.
        state=null;
        store=null;
        products.clear(); catalogs.clear(); specialOnly.clear(); offersByKey.clear(); resaleKeys.clear();
        policies.clear(); capacities.clear(); config=null; logistics=null; UsedItems.clear(); PriceGuard.clear();
        nextInfoAt=Long.MAX_VALUE; infoCache.clear(); infoCacheState=null;
        nextLogisticsAt=Long.MAX_VALUE; retryLogisticsAt=0;
        supplyClaimWarningLevel=0;
    }
    private Market() {}
}
