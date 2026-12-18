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
        EMPTY_GEAR, OUT_OF_STOCK, STOCK_FULL;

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
                      List<Long> totals,int stock,int normal,int capacity) {
        public Row { totals=List.copyOf(totals); }
        public int maxSale() { return totals.size(); }
        public long total(int amount) { return amount>0 && amount<=totals.size()?totals.get(amount-1):0; }
    }
    public record Purchase(int id, Category category, ItemStack icon, int count, long cents,int lots, Result status,
                           int units,int normal,boolean resale,int pending,int intakeMinutes,int planned,int supplyMinutes,int reason,int moved,boolean delayed) {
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
    private record Offer(ItemStack original, Market.Sale sale, Row row) { }

    private final UUID session;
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
        return owner == null || (player == owner && trader != null && trader.allows(owner)
                && (trader.shop()!=Shop.Station.HILL || !PortStore.blocked(owner)));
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

    void handle(ShopNetwork.Request request, ServerPlayer player) {
        if (player.containerMenu != this || player != owner || request.menuId() != containerId
                || !session.equals(request.session()) || request.id() <= 0) return;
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
            player.inventoryMenu.broadcastChanges();
            var story=TrustStory.state(PlayerWallet.journal(owner));
            if (!oldStory.equals(story)) {
                refreshConversation();
                Contracts.sync(owner,TrustTasks.notice(story));
            }
            FieldWork.sound(player,Math.abs(before-PlayerWallet.balance(owner))>=5000?com.makar.utopia.Utopia.LARGE:
                    request.buy()?com.makar.utopia.Utopia.TRADE:com.makar.utopia.Utopia.ALT);
        }
        send(lastRequest, lastResult);
    }

    private Result buy(int productId, int amount,long expected) {
        if (amount != 1 || productId < 0 || productId >= catalog.size()) return Result.INVALID;
        var product = catalog.get(productId);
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
        long newBalance;
        try {
            newBalance = Math.addExact(PlayerWallet.balance(owner), sale.totals().get(amount-1));
        } catch (ArithmeticException exception) {
            return Result.BALANCE_LIMIT;
        }
        ItemStack rest = amount == current.getCount() ? ItemStack.EMPTY : current.copyWithCount(current.getCount() - amount);
        return Delivery.sale(owner,trader.shop(),slot,current,rest,newBalance,sale.normal()>0?sale.stock():-1) ? Result.SOLD : Result.SAVE_FAILED;
    }

    private Result buyStatus(ShopCatalog.Product product, long cents,Market.Offer offer) {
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
        boolean unlocked=!special && Delivery.side(owner).equals(trader.shop().name());
        if (unlocked) special=true;
        lastSyncTick = owner.level().getGameTime();
        long cents = PlayerWallet.balance(owner);
        int previous = reputation;
        reputation = Contracts.reputation(owner, trader.shop());
        var latest=catalog.stream().map(product->Market.offer(trader.shop(),product,reputation)).toList();
        List<Result> buy = new ArrayList<>();
        for (int i=0;i<catalog.size();i++) buy.add(buyStatus(catalog.get(i),cents,latest.get(i)));
        boolean changed = unlocked || previous != reputation || lastBalance != cents || !lastBuy.equals(buy) || !prices.equals(latest);
        prices=latest;
        lastBalance = cents;
        lastBuy = buy;
        for (int slot = 0; slot < offers.length; slot++) {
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
                    icon.setHoverName(net.minecraft.network.chat.Component.literal("§6Порт • "+icon.getHoverName().getString()));
                var row = new Row(slot, ++revision, icon,
                        stack.getCount(), quote.cents(), quote.gun(), quote.restriction(),sale.totals(),sale.stock(),sale.normal(),sale.capacity());
                offers[slot] = new Offer(stack.copy(), sale, row);
                changed = true;
            }
        }
        return changed;
    }

    private void send(long reply, Result result) {
        if (replyDue && reply==0) {
            reply=lastRequest;
            result=lastResult;
        }
        if (reply==lastRequest) replyDue=false;
        List<Purchase> purchases = new ArrayList<>();
        for (int id = 0; id < catalog.size(); id++) {
            var price=prices.get(id);
            var product = catalog.get(id);
            if (!Market.visible(trader.shop(),product,special,price)) continue;
            boolean limited=Safes.product(product) && lastBuy.get(id)==Result.OUT_OF_STOCK;
            purchases.add(new Purchase(id, product.category(), product.newStack().copyWithCount(1),
                    product.quantity(),price.cents(),limited?0:price.lots(),lastBuy.get(id),
                    limited?0:price.units(),price.normal(),price.resale(),price.pending(),price.intakeMinutes(),
                    price.planned(),price.supplyMinutes(),price.reason(),price.moved(),price.delayed()));
        }
        List<Row> rows = new ArrayList<>();
        for (Offer offer : offers) {
            if (offer != null) rows.add(offer.row);
        }
        view = new Snapshot(containerId, session, reply, result, lastBalance, List.copyOf(purchases), List.copyOf(rows));
        Performance.Snapshot.SHOP.built();
        ShopNetwork.send(owner, view);
    }
}
