package com.makar.utopia.shop;

import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.Performance;
import com.makar.utopia.network.RequestLimits;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class ShopMenu extends AbstractContainerMenu {
    public enum Result {
        NONE, BOUGHT, SOLD, NO_MONEY, NO_SPACE, REMOVE_ATTACHMENTS, NO_VALUE, CHANGED, INVALID, SAVE_FAILED, BALANCE_LIMIT,
        EMPTY_GEAR, OUT_OF_STOCK, STOCK_FULL, BOUND_ITEM, SECONDARY_DATA, SECONDARY_FULL, TRAINING_TOOL;

        public String key() {
            return "shop.utopia.result." + name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public enum Category {
        WEAPONS, ATTACHMENTS, AMMO, GEAR, FOOD;

        public String key() {
            return "shop.utopia.category." + name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public record Row(int slot, long revision, ItemStack icon, int count, long unitCents, boolean gun, Result restriction,
                      List<Long> totals,int stock,int normal,int capacity,boolean batchBound) {
        public Row(int slot,long revision,ItemStack icon,int count,long unitCents,boolean gun,Result restriction,
                   List<Long> totals,int stock,int normal,int capacity) {
            this(slot,revision,icon,count,unitCents,gun,restriction,totals,stock,normal,capacity,false);
        }
        public Row { totals=List.copyOf(totals); }
        public int maxSale() { return totals.size(); }
        public long total(int amount) { return amount>0 && amount<=totals.size()?totals.get(amount-1):0; }
    }
    public record Purchase(int id, Category category, ItemStack icon, int count, long cents,int lots, Result status,
                           int units,int normal,boolean resale,int pending,int intakeMinutes,int planned,int supplyMinutes,int reason,int moved,boolean delayed,long quote) {
        public boolean used() { return id>=UsedStock.FIRST_ID; }
        public Purchase(int id,Category category,ItemStack icon,int count,long cents,int lots,Result status,int units,int normal,boolean resale,int pending,int intakeMinutes,int planned,int supplyMinutes,int reason,int moved,boolean delayed) {
            this(id,category,icon,count,cents,lots,status,units,normal,resale,pending,intakeMinutes,planned,supplyMinutes,reason,moved,delayed,cents);
        }
        public Purchase(int id,Category category,ItemStack icon,int count,long cents,int lots,Result status,int units,int normal,boolean resale) {
            this(id,category,icon,count,cents,lots,status,units,normal,resale,0,0,0,0,0,0,false);
        }
        public Purchase(int id,Category category,ItemStack icon,int count,long cents,int lots,Result status) {
            this(id,category,icon,count,cents,lots,status,lots*count,Math.max(1,lots*count),false);
        }
        public Purchase(int id,Category category,ItemStack icon,int count,long cents,Result status) {
            this(id,category,icon,count,cents,0,status);
        }
    }
    public record Snapshot(int menuId, UUID session, long reply, Result result, long cents,
                           List<Purchase> catalog, List<Row> rows) { }
    record Offer(ItemStack original, Market.Sale sale, Row row) { }
    private record UsedQuote(Market.UsedOffer offer,Result status,long token) {}
    private java.util.Map<Integer,UsedQuote> usedQuotes=java.util.Map.of();
    private boolean trainingTool;
    private boolean tutorialBlocked(ShopCatalog.Product product,boolean required) {
        return !com.makar.utopia.tutorial.FirstImpressionRules.purchaseAllowed(required,trader.shop()==Shop.Station.HILL,
                product.itemId().toString().equals("utopia:crowbar"));
    }

    private boolean refreshUsed(long cents,Market.RefreshStock refresh) {
        long perfStarted = Performance.Time.SHOP_USED_REFRESH.start();
        try {
            var next=new java.util.TreeMap<Integer,UsedQuote>();
            var incoming=Market.usedOffers(trader.shop(),reputation,special,refresh);
            var byId=new java.util.HashMap<String,Integer>();
            usedQuotes.forEach((id,q)->byId.put(q.offer().id(),id));
            var fresh=new ArrayList<Market.UsedOffer>();
            for (var item:incoming) {
                Integer id=byId.get(item.id());
                if (id==null) { fresh.add(item); continue; }
                var status=usedStatus(item,cents);
                var old=usedQuotes.get(id);
                next.put(id,old.offer().equals(item) && old.status()==status?old:new UsedQuote(item,status,++revision));
            }
            int id=UsedStock.FIRST_ID;
            for (var item:fresh) {
                while (next.containsKey(id)) id++;
                if (id>=UsedStock.MAX_ID) throw new IllegalStateException("Secondary catalogue overflow");
                next.put(id++,new UsedQuote(item,usedStatus(item,cents),++revision));
            }
            boolean changed=!next.equals(usedQuotes);
            usedQuotes=java.util.Collections.unmodifiableMap(next);
            return changed;
        } finally { Performance.Time.SHOP_USED_REFRESH.end(perfStarted); }
    }
    private Result usedStatus(Market.UsedOffer offer,long cents) {
        if (tutorialBlocked(offer.product(),trainingTool)) return Result.TRAINING_TOOL;
        if (cents<offer.cents()) return Result.NO_MONEY;
        return owner.getInventory().getFreeSlot()<0?Result.NO_SPACE:Result.NONE;
    }
    private Result buyUsed(int id,long expected) {
        var displayed=usedQuotes.get(id);
        if (displayed==null || displayed.token()!=expected) return Result.CHANGED;
        var fresh=Market.usedOffers(trader.shop(),Contracts.reputation(owner,trader.shop()),special).stream()
                .filter(o->o.id().equals(displayed.offer().id())).findFirst().orElse(null);
        if (fresh==null || !fresh.equals(displayed.offer())) return Result.CHANGED;
        long balance=PlayerWallet.balance(owner);
        if (tutorialBlocked(fresh.product(),StoryRework.needsTool(owner,PlayerWallet.journal(owner)))) return Result.TRAINING_TOOL;
        var status=usedStatus(fresh,balance);
        if (status!=Result.NONE) return status;
        var stack=Market.usedStack(fresh);
        if (stack.isEmpty()) return Result.SECONDARY_DATA;
        // Never merge a unique lot into a potentially different capability state.
        int slot=owner.getInventory().getFreeSlot();
        if (slot<0 || !owner.getInventory().getItem(slot).isEmpty()) return Result.NO_SPACE;
        var plan=new InventoryPlan(owner.getInventory());
        plan.set(slot,stack);
        return Contracts.purchaseUsed(owner,trader.shop(),fresh,plan,balance-fresh.cents())?Result.BOUGHT:Result.SAVE_FAILED;
    }

    private final UUID session;
    private final long shopEpoch;
    private final ShopTrader trader;
    private final ServerPlayer owner;
    private final long order;
    private List<ShopCatalog.Product> catalog;
    private final Offer[] offers = new Offer[Inventory.INVENTORY_SIZE];
    private long revision;
    private long lastRequest;
    private boolean replyDue;
    private Result lastResult = Result.NONE;
    private long lastSyncTick = -1;
    private long lastBalance = -1;
    private int reputation = -1;
    private List<Result> lastBuy = List.of();
    private List<Market.Offer> prices=List.of();
    private Snapshot view;
    private Conversation conversation;
    private Conversation.Page page;
    private int entityId;
    private boolean quickTrade;
    private boolean special;

    public ShopMenu(int id, Inventory inventory, FriendlyByteBuf buffer) {
        this(id, inventory, null, buffer.readUUID(), 0);
        entityId = buffer.readVarInt();
        quickTrade = buffer.readBoolean();
    }

    ShopMenu(int id, Inventory inventory, ShopTrader trader, UUID session, long order) {
        super(Shop.MENU.get(), id);
        this.owner = inventory.player instanceof ServerPlayer player ? player : null;
        this.shopEpoch = owner==null ? 0 : Market.shopEpoch();
        this.catalog = owner == null || trader == null ? List.of() : Market.catalog(trader.shop());
        this.trader = trader;
        this.session = session;
        this.order = order;
    }

    public UUID session() { return session; }
    public int entityId() { return entityId; }
    public boolean quickTrade() { return quickTrade; }
    public Conversation.Page page() { return page; }

    public void accept(Conversation.Page next) {
        if (owner == null && session.equals(next.session()) && (page == null || page.revision() < next.revision()))
            page = next;
    }

    void beginConversation(ServerPlayer player) {
        if (!stillValid(player) || player != owner) return;
        conversation = new Conversation(trader.shop());
        if (!player.isShiftKeyDown()) conversation.greet(player);
        conversation.show(player,session);
    }

    void choose(ServerPlayer player, Conversation.Selection request) {
        if (conversation != null) conversation.choose(player,this,request);
    }

    void report(String reply) {
        if (conversation!=null && stillValid(owner)) conversation.report(owner,session,reply);
    }

    void supplyReport(ServerPlayer player,UUID attempt) {
        if (conversation!=null && owner==player && stillValid(owner) && trader().shop()==Shop.Station.HILL)
            conversation.supplyReport(player,session,attempt);
    }

    void hillReport(ServerPlayer player,UUID attempt) {
        if (conversation!=null && owner==player && stillValid(owner) && trader().shop()==Shop.Station.HILL)
            conversation.hillReport(player,session,attempt);
    }

    void ambulanceDelivery(ServerPlayer player) {
        if (conversation!=null && owner==player && stillValid(owner) && trader().shop()==Shop.Station.MEDICAL)
            conversation.ambulanceDelivery(player,session);
    }

    void epilogue(Shop.Station station,List<Conversation.Line> lines) {
        if (conversation!=null && stillValid(owner) && trader().shop()==station)
            conversation.epilogue(owner,session,lines);
    }

    void refreshConversation() {
        if (conversation != null && stillValid(owner)) conversation.show(owner,session);
    }
    void resumeTalk() {
        if (conversation!=null) conversation.resume();
    }
    public Snapshot view() { return view; }
    ShopTrader trader() { return trader; }
    long order() { return order; }

    public void accept(Snapshot snapshot) {
        if (owner == null && snapshot.menuId == containerId && session.equals(snapshot.session)) view = snapshot;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slot) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return owner == null || (shopEpoch==Market.shopEpoch() && player == owner && trader != null && trader.allows(owner)
                && (trader.shop()!=Shop.Station.HILL || !PortStore.blocked(owner))
                && !SupplyContracts.blocked(owner,trader.shop()));
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (owner == null || !stillValid(owner)) return;
        long tick = owner.level().getGameTime();
        if (lastSyncTick < 0 || tick - lastSyncTick >= 8) {
            if (replyDue) {
                refresh();
                send(lastRequest,lastResult);
            } else sync();
        }
    }

    void sync() {
        if (refresh()) send(0, Result.NONE);
    }

    private record PendingSale(long token,List<SalePackets.Line> lines,BatchSale.Quote quote,long expires) {}
    private PendingSale pendingSale;
    private SalePackets.Reply batchReply;

    public SalePackets.Reply batchReply() { return batchReply; }
    public void accept(SalePackets.Reply reply) {
        if (owner==null && reply.menu()==containerId && session.equals(reply.session())) batchReply=reply;
    }

    private void answer(Result result,int slot) {
        lastResult=result;
        if (result!=Result.NONE) sync();
        var pending=pendingSale;
        batchReply=new SalePackets.Reply(containerId,session,lastRequest,pending==null?0:pending.token,
                result,slot,pending==null?0:pending.quote.payment(),pending==null?0:pending.quote.bonus());
        ShopNetwork.send(owner,batchReply);
    }

    void batch(SalePackets.Request request,ServerPlayer player) {
        if (player!=owner || player.containerMenu!=this || request.menu()!=containerId
                || !session.equals(request.session()) || request.sequence()<=lastRequest) return;
        var previous=pendingSale;
        pendingSale=null;
        lastRequest=request.sequence();
        lastResult=Result.INVALID;
        if (!RequestLimits.allow(player,RequestLimits.Action.TRADE)) {
            replyDue=true;
            return;
        }
        replyDue=false;
        if (!stillValid(player)) return;
        if (!PlayerWallet.ready(player)) {
            ShopNetwork.send(player,new SalePackets.Reply(containerId,session,lastRequest,0,Result.SAVE_FAILED,-1,0,0));
            return;
        }
        if (trader.shop()==Shop.Station.HILL && Pressure.scene(Pressure.run(PlayerWallet.journal(player)))!=null) {
            answer(Result.INVALID,-1);
            return;
        }
        long tick=player.level().getGameTime();
        if (request.token()!=0 && (previous==null || previous.token!=request.token()
                || tick>previous.expires || !previous.lines.equals(request.lines()))) {
            answer(Result.CHANGED,-1);
            return;
        }
        var attempt=BatchSale.plan(player,trader.shop(),request,offers);
        if (attempt.plan()==null) {
            answer(attempt.result(),attempt.slot());
            return;
        }
        var plan=attempt.plan();
        if (request.token()==0) {
            pendingSale=new PendingSale(++revision,request.lines(),plan.quote(),tick+600);
            answer(Result.NONE,-1);
            return;
        }
        if (!previous.quote.equals(plan.quote())) {
            answer(Result.CHANGED,previous.quote.changed(plan.quote()));
            return;
        }
        var oldStory=TrustStory.state(PlayerWallet.journal(player));
        var committed=TransactionService.commitBatch(player,plan);
        if (!committed.ok()) {
            answer(committed==TransactionService.Result.CONFLICT?Result.CHANGED:Result.SAVE_FAILED,-1);
            return;
        }
        lastResult=Result.SOLD;
        boolean reward=plan.quote().bonus()>0;
        if (reward) Delivery.notifyPortSale(player);
        if (plan.tutorial()) TutorialService.sync(player);
        refresh();
        afterTrade(player,false,plan.quote().before(),oldStory,reward);
        send(lastRequest,lastResult);
    }

    void handle(ShopNetwork.Request request, ServerPlayer player) {
        if (player.containerMenu != this || player != owner || request.menuId() != containerId
                || !session.equals(request.session()) || request.id() <= 0) return;
        if (request.id()>lastRequest) pendingSale=null;
        if (!RequestLimits.allow(player,RequestLimits.Action.TRADE)) {
            // The UI allows only one outstanding request. Coalesce rejections and never
            // execute a rejected ID later, even if a duplicate arrives after refill.
            if (request.id()>lastRequest) {
                lastRequest=request.id();
                lastResult=Result.INVALID;
            }
            if (request.id()==lastRequest) replyDue=true;
            return;
        }
        if (!stillValid(player)) return;
        if (request.id() <= lastRequest) {
            refresh();
            send(request.id(), request.id() == lastRequest ? lastResult : Result.INVALID);
            return;
        }
        lastRequest = request.id();
        long before=PlayerWallet.balance(owner);
        var oldStory=TrustStory.state(PlayerWallet.journal(owner));
        lastResult = request.buy() ? buy(request.slot(), request.amount(),request.revision()) : sell(request);
        refresh();
        if (lastResult == Result.BOUGHT || lastResult == Result.SOLD) {
            TutorialService.observed(player,lastResult==Result.BOUGHT
                    ?com.makar.utopia.tutorial.TutorialRules.Step.BUY:com.makar.utopia.tutorial.TutorialRules.Step.SELL);
            afterTrade(player,request.buy(),before,oldStory,false);
        }
        send(lastRequest, lastResult);
    }

    private void afterTrade(ServerPlayer player,boolean buy,long before,TrustStory.State oldStory,boolean notified) {
        player.inventoryMenu.broadcastChanges();
        var story=TrustStory.state(PlayerWallet.journal(owner));
        if (!notified && !oldStory.equals(story)) {
            refreshConversation();
            if (story.phase()!=TrustStory.Phase.OFFER || NewPlayerExperience.canStart(PlayerWallet.journal(owner)))
                Contracts.sync(owner,TrustTasks.notice(story));
        }
        FieldWork.sound(player,Math.abs(before-PlayerWallet.balance(owner))>=5000?com.makar.utopia.Utopia.LARGE:
                buy?com.makar.utopia.Utopia.TRADE:com.makar.utopia.Utopia.ALT);
    }

    private Result buy(int productId, int amount,long expected) {
        if (amount!=1 || productId<0 || productId>=UsedStock.MAX_ID) return Result.INVALID;
        if (productId>=UsedStock.FIRST_ID) return buyUsed(productId,expected);
        if (productId>=catalog.size()) return Result.INVALID;
        var product = catalog.get(productId);
        if (tutorialBlocked(product,StoryRework.needsTool(owner,PlayerWallet.journal(owner)))) return Result.TRAINING_TOOL;
        if (!Market.permitted(trader.shop(),product,special)) return Result.INVALID;
        long balance = PlayerWallet.balance(owner);
        var offer=Market.offer(trader.shop(),product,Contracts.reputation(owner,trader.shop()));
        if (offer.lots()==0) return Result.OUT_OF_STOCK;
        long price=offer.cents();
        if (price!=expected) return Result.CHANGED;
        if (balance < price) return Result.NO_MONEY;
        if (Safes.product(product)) return Safes.purchase(owner,trader.shop(),price);
        ItemStack purchase = product.newStack();
        if (purchase.isEmpty() || purchase.getCount()!=product.quantity()) return Result.INVALID;
        var plan = new InventoryPlan(owner.getInventory());
        if (!plan.add(purchase)) return Result.NO_SPACE;
        return Contracts.purchase(owner, trader.shop(), product, plan, balance - price,offer.units())
                ? Result.BOUGHT : Result.SAVE_FAILED;
    }

    private Result sell(ShopNetwork.Request request) {
        int slot = request.slot();
        int amount = request.amount();
        if (slot < 0 || slot >= offers.length || amount < 1) return Result.INVALID;
        Offer offer = offers[slot];
        ItemStack current = owner.getInventory().getItem(slot);
        var sale = Market.sale(trader.shop(), current);
        if (offer == null || offer.row.revision != request.revision() || !ItemStack.matches(offer.original, current)
                || !offer.sale.equals(sale) || amount > current.getCount()) return Result.CHANGED;
        if (sale.quote().restriction() != Result.NONE) return sale.quote().restriction();
        if (amount>sale.totals().size()) return Result.CHANGED;
        if (sale.normal()>0) {
            try {
                if (Market.needsExact(trader.shop(),current)) {
                    String nbt=UsedItems.capture(current,amount);
                    if (!Market.fitsExact(nbt)) return Result.SECONDARY_FULL;
                }
            } catch (java.io.IOException|RuntimeException ex) { return Result.SECONDARY_DATA; }
        }
        long newBalance;
        try {
            newBalance = Math.addExact(PlayerWallet.balance(owner), sale.totals().get(amount-1));
        } catch (ArithmeticException exception) {
            return Result.BALANCE_LIMIT;
        }
        ItemStack rest = amount == current.getCount() ? ItemStack.EMPTY : current.copyWithCount(current.getCount() - amount);
        if (sale.normal()>0) {
            try { if (!UsedItems.preservesRemainder(current,rest,current.getCount()-amount)) return Result.SECONDARY_DATA; }
            catch (RuntimeException ex) { return Result.SECONDARY_DATA; }
        }
        return Delivery.sale(owner,trader.shop(),slot,current,rest,newBalance,sale.normal()>0?sale.stock():-1) ? Result.SOLD : Result.SAVE_FAILED;
    }

    private Result buyStatus(ShopCatalog.Product product, long cents,Market.Offer offer) {
        if (!product.available()) return Result.CHANGED;
        if (tutorialBlocked(product,trainingTool)) return Result.TRAINING_TOOL;
        if (Safes.product(product) && !Safes.canBuy(owner,trader.shop())) return Result.OUT_OF_STOCK;
        if (offer.lots()==0) return Result.OUT_OF_STOCK;
        if (cents < offer.cents()) return Result.NO_MONEY;
        var inventory = owner.getInventory();
        ItemStack stack = product.newStack();
        if (stack.isEmpty() || stack.getCount()!=product.quantity()) return Result.INVALID;
        if (inventory.getFreeSlot() >= 0 && stack.getCount() <= stack.getMaxStackSize()) return Result.NONE;
        return new InventoryPlan(inventory).add(stack) ? Result.NONE : Result.NO_SPACE;
    }

    private boolean refresh() {
        long perfStarted = Performance.Time.SHOP_REFRESH.start();
        try {
            boolean unlocked=!special && Delivery.side(owner).equals(trader.shop().name());
            if (unlocked) special=true;
            lastSyncTick = owner.level().getGameTime();
            long cents = PlayerWallet.balance(owner);
            trainingTool=StoryRework.needsTool(owner,PlayerWallet.journal(owner));
            int previous = reputation;
            reputation = Contracts.reputation(owner, trader.shop());
            var refresh=Market.refreshStock();
            var latest=catalog.stream().map(product->Market.offer(trader.shop(),product,reputation,refresh)).toList();
            List<Result> buy = new ArrayList<>();
            Performance.Counter.SHOP_CATALOG_POSITIONS.add(catalog.size());
            long perfBuy = Performance.Time.SHOP_BUY_STATUS.start();
            try {
                for (int i=0;i<catalog.size();i++) buy.add(buyStatus(catalog.get(i),cents,latest.get(i)));
            } finally { Performance.Time.SHOP_BUY_STATUS.end(perfBuy); }
            boolean changed = unlocked || previous != reputation || lastBalance != cents || !lastBuy.equals(buy) || !prices.equals(latest);
            prices=latest;
            lastBalance = cents;
            lastBuy = buy;
            changed|=refreshUsed(cents,refresh);
            int perfSlots = 0;
            long perfSales = Performance.Time.SHOP_SALES.start();
            try {
            for (int slot = 0; slot < offers.length; slot++) {
                perfSlots++;
                var stack = owner.getInventory().getItem(slot);
                var sale = Market.sale(trader.shop(), stack);
                Offer old = offers[slot];
                if (sale == null) {
                    if (old != null) {
                        offers[slot] = null;
                        changed = true;
                    }
                } else if (old == null || !sale.equals(old.sale) || !ItemStack.matches(stack, old.original)) {
                    var quote=sale.quote();
                    var icon=ShopCatalog.icon(trader.shop(), stack);
                    if (trader.shop()==Shop.Station.HILL && Delivery.portSale(owner,stack))
                        icon.setHoverName(net.minecraft.network.chat.Component.translatable("shop.utopia.port_item",icon.getHoverName()).withStyle(net.minecraft.ChatFormatting.GOLD));
                    var row = new Row(slot, ++revision, icon,
                            stack.getCount(), quote.cents(), quote.gun(), quote.restriction(),sale.totals(),sale.stock(),sale.normal(),sale.capacity(),UsedItems.bound(stack));
                    offers[slot] = new Offer(stack.copy(), sale, row);
                    changed = true;
                }
            }
            } finally { Performance.Counter.SHOP_SLOTS.add(perfSlots); Performance.Time.SHOP_SALES.end(perfSales); }
            Performance.Counter.SHOP_CHANGED.add(changed ? 1 : 0);
            Performance.Counter.SHOP_UNCHANGED.add(changed ? 0 : 1);
            return changed;
        } finally { Performance.Time.SHOP_REFRESH.end(perfStarted); }
    }

    private void send(long reply, Result result) {
        if (replyDue && reply==0) {
            reply=lastRequest;
            result=lastResult;
        }
        if (reply==lastRequest) replyDue=false;
        long perfSnapshot = Performance.Time.SHOP_SNAPSHOT.start();
        try {
        List<Purchase> purchases = new ArrayList<>();
        for (int id = 0; id < catalog.size(); id++) {
            var price=prices.get(id);
            var product = catalog.get(id);
            if (lastBuy.get(id)==Result.CHANGED || !Market.visible(trader.shop(),product,special,price)) continue;
            boolean limited=Safes.product(product) && lastBuy.get(id)==Result.OUT_OF_STOCK;
            purchases.add(new Purchase(id, product.category(), product.newStack().copyWithCount(1),
                    product.quantity(),price.cents(),limited?0:price.lots(),lastBuy.get(id),
                    limited?0:price.units(),price.normal(),price.resale(),price.pending(),price.intakeMinutes(),
                    price.planned(),price.supplyMinutes(),price.reason(),price.moved(),price.delayed()));
        }
        for (var entry:usedQuotes.entrySet()) {
            var q=entry.getValue(); var offer=q.offer(); var lot=offer.lot();
            var icon=UsedItems.icon(trader.shop(),offer.id(),lot);
            if (icon.isEmpty()) continue;
            purchases.add(new Purchase(entry.getKey(),offer.product().category(),icon,lot.units(),offer.cents(),1,q.status(),
                    lot.units(),lot.units(),true,0,0,0,0,0,0,false,q.token()));
        }
        List<Row> rows = new ArrayList<>();
        for (Offer offer : offers) {
            if (offer != null) rows.add(offer.row);
        }
        view = new Snapshot(containerId, session, reply, result, lastBalance, List.copyOf(purchases), List.copyOf(rows));
        Performance.Snapshot.SHOP.built();
        } finally { Performance.Time.SHOP_SNAPSHOT.end(perfSnapshot); }
        ShopNetwork.send(owner, view);
    }
}
