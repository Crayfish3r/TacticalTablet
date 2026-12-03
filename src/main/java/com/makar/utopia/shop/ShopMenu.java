package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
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
        NONE, BOUGHT, SOLD, NO_MONEY, NO_SPACE, REMOVE_ATTACHMENTS, NO_VALUE, CHANGED, INVALID, SAVE_FAILED, BALANCE_LIMIT;

        public String key() {
            return "shop.utopia.result." + name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public record Row(int slot, long revision, ItemStack icon, int count, long unitCents, boolean gun, Result restriction) { }
    public record Snapshot(int menuId, UUID session, long reply, Result result, long cents, long buyCents,
                           Result buyStatus, List<Row> rows) { }
    private record Offer(ItemStack original, ShopCatalog.Quote quote, Row row) { }

    private final UUID session;
    private final ShopTrader trader;
    private final ServerPlayer owner;
    private final long order;
    private final Offer[] offers = new Offer[Inventory.INVENTORY_SIZE];
    private long revision;
    private long lastRequest;
    private Result lastResult = Result.NONE;
    private long lastSyncTick = -1;
    private long lastBalance = -1;
    private Result lastBuy = Result.INVALID;
    private Snapshot view;

    public ShopMenu(int id, Inventory inventory, FriendlyByteBuf buffer) {
        this(id, inventory, null, buffer.readUUID(), 0);
    }

    ShopMenu(int id, Inventory inventory, ShopTrader trader, UUID session, long order) {
        super(Shop.MENU.get(), id);
        this.owner = inventory.player instanceof ServerPlayer player ? player : null;
        this.trader = trader;
        this.session = session;
        this.order = order;
    }

    public UUID session() { return session; }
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
        return owner == null || (player == owner && trader != null && trader.allows(owner));
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (owner == null || !stillValid(owner)) return;
        long tick = owner.level().getGameTime();
        if (lastSyncTick < 0 || tick - lastSyncTick >= 8) sync();
    }

    void sync() {
        if (refresh()) send(0, Result.NONE);
    }

    void handle(ShopNetwork.Request request, ServerPlayer player) {
        if (player.containerMenu != this || player != owner || request.menuId() != containerId
                || !session.equals(request.session()) || !stillValid(player) || request.id() <= 0) return;
        if (request.id() <= lastRequest) {
            refresh();
            send(request.id(), request.id() == lastRequest ? lastResult : Result.INVALID);
            return;
        }
        lastRequest = request.id();
        lastResult = request.buy() ? buy(request.amount()) : sell(request);
        refresh();
        if (lastResult == Result.BOUGHT || lastResult == Result.SOLD) {
            player.inventoryMenu.broadcastChanges();
            trader.dealSound();
        }
        send(lastRequest, lastResult);
    }

    private Result buy(int amount) {
        if (amount != 1) return Result.INVALID;
        long balance = PlayerWallet.balance(owner);
        Result available = buyStatus(balance);
        if (available != Result.NONE) return available;
        int slot = owner.getInventory().getFreeSlot();
        return PlayerWallet.commit(owner, slot, new ItemStack(Utopia.CROWBAR.get()), balance - ShopCatalog.CROWBAR_BUY)
                ? Result.BOUGHT : Result.SAVE_FAILED;
    }

    private Result sell(ShopNetwork.Request request) {
        int slot = request.slot();
        int amount = request.amount();
        if (slot < 0 || slot >= offers.length || amount < 1) return Result.INVALID;
        Offer offer = offers[slot];
        ItemStack current = owner.getInventory().getItem(slot);
        var quote = ShopCatalog.quote(current);
        if (offer == null || offer.row.revision != request.revision() || !ItemStack.matches(offer.original, current)
                || !offer.quote.equals(quote) || amount > current.getCount()) return Result.CHANGED;
        if (quote.restriction() != Result.NONE) return quote.restriction();
        long newBalance;
        try {
            newBalance = Math.addExact(PlayerWallet.balance(owner), Math.multiplyExact(quote.cents(), amount));
        } catch (ArithmeticException exception) {
            return Result.BALANCE_LIMIT;
        }
        ItemStack rest = amount == current.getCount() ? ItemStack.EMPTY : current.copyWithCount(current.getCount() - amount);
        return PlayerWallet.commit(owner, slot, rest, newBalance) ? Result.SOLD : Result.SAVE_FAILED;
    }

    private Result buyStatus(long cents) {
        if (cents < ShopCatalog.CROWBAR_BUY) return Result.NO_MONEY;
        if (owner.getInventory().getFreeSlot() < 0) return Result.NO_SPACE;
        return Result.NONE;
    }

    private boolean refresh() {
        lastSyncTick = owner.level().getGameTime();
        long cents = PlayerWallet.balance(owner);
        Result buy = buyStatus(cents);
        boolean changed = lastBalance != cents || lastBuy != buy;
        lastBalance = cents;
        lastBuy = buy;
        for (int slot = 0; slot < offers.length; slot++) {
            var stack = owner.getInventory().getItem(slot);
            var quote = ShopCatalog.quote(stack);
            Offer old = offers[slot];
            if (quote == null) {
                if (old != null) {
                    offers[slot] = null;
                    changed = true;
                }
            } else if (old == null || !quote.equals(old.quote) || !ItemStack.matches(stack, old.original)) {
                var row = new Row(slot, ++revision, ShopCatalog.icon(stack), stack.getCount(), quote.cents(), quote.gun(), quote.restriction());
                offers[slot] = new Offer(stack.copy(), quote, row);
                changed = true;
            }
        }
        return changed;
    }

    private void send(long reply, Result result) {
        List<Row> rows = new ArrayList<>();
        for (Offer offer : offers) {
            if (offer != null) rows.add(offer.row);
        }
        view = new Snapshot(containerId, session, reply, result, lastBalance, ShopCatalog.CROWBAR_BUY, lastBuy, List.copyOf(rows));
        ShopNetwork.send(owner, view);
    }
}
