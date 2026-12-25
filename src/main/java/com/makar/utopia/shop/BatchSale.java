package com.makar.utopia.shop;

import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.tutorial.TutorialRules;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.*;

import static com.makar.utopia.shop.ShopMenu.Result;

/** Server thread only. Preview retains the terms, never the candidate or a live stack. */
final class BatchSale {
    private BatchSale() {}

    record Total(Shop.Station station,int units,long cents) {
        Total add(Total other) {
            return new Total(station,Math.addExact(units,other.units),Math.addExact(cents,other.cents));
        }
    }
    record Terms(SalePackets.Line line,CompoundTag source,Market.Sale sale,int tail,boolean reward) {}
    record Quote(List<Terms> rows,long before,long payment,long bonus) {
        int changed(Quote fresh) {
            for (int i=0;i<rows.size();i++)
                if (i>=fresh.rows.size() || !rows.get(i).equals(fresh.rows.get(i))) return rows.get(i).line.slot();
            return -1;
        }
    }
    record Plan(Market.SaleDraft draft,InventoryPlan inventory,CompoundTag journal,
                Map<String,Total> totals,long now,long balance,Quote quote,boolean tutorial) {
        boolean current(ServerPlayer player) {
            if (PlayerWallet.balance(player)!=quote.before) return false;
            var changes=inventory.changes();
            if (changes.size()!=quote.rows.size()) return false;
            for (var term:quote.rows) {
                int slot=term.line.slot();
                var stack=player.getInventory().getItem(slot);
                if (!stack.save(new CompoundTag()).equals(term.source) || !changes.containsKey(slot)
                        || !UsedItems.preservesRemainder(stack,changes.get(slot),stack.getCount()-term.line.amount())) return false;
            }
            return true;
        }
    }
    record Attempt(Plan plan,Result result,int slot) {}
    static Attempt reject(int slot,Result reason) { return new Attempt(null,reason,slot); }

    static Attempt plan(ServerPlayer p,Shop.Station station,SalePackets.Request request,ShopMenu.Offer[] offers) {
        var draft=Market.saleDraft();
        if (draft==null || !PlayerWallet.ready(p)) return reject(-1,Result.SAVE_FAILED);
        long now=System.currentTimeMillis();
        long before=PlayerWallet.balance(p),payment=0,bonus=0;
        var journal=TransactionService.journal(p);
        var inventory=new InventoryPlan(p.getInventory());
        var next=draft.candidate;
        var totals=new LinkedHashMap<String,Total>();
        var rows=new ArrayList<Terms>();
        for (var line:request.lines()) {
            int slot=line.slot(), amount=line.amount();
            if (slot>=offers.length) return reject(slot,Result.INVALID);
            var offer=offers[slot];
            var source=p.getInventory().getItem(slot);
            if (offer==null || offer.row().revision()!=line.revision() || source.getCount()<amount
                    || !ItemStack.matches(offer.original(),source)) return reject(slot,Result.CHANGED);
            try {
                var image=source.save(new CompoundTag());
                if (!image.equals(offer.original().save(new CompoundTag()))) return reject(slot,Result.CHANGED);
                if (UsedItems.bound(source)) return reject(slot,Result.BOUND_ITEM);
                var live=draft.original(station,source,now);
                if (!offer.sale().equals(live)) return reject(slot,Result.CHANGED);
                if (live.quote().restriction()!=Result.NONE) return reject(slot,live.quote().restriction());
                if (amount>live.totals().size()) return reject(slot,Result.CHANGED);

                var sale=Market.sale(next,station,source,now);
                if (sale==null) return reject(slot,Result.CHANGED);
                if (sale.quote().restriction()!=Result.NONE) return reject(slot,sale.quote().restriction());
                if (amount>sale.totals().size()) return reject(slot,Result.STOCK_FULL);
                long paid=sale.totals().get(amount-1);
                int left=source.getCount()-amount;
                var rest=left==0?ItemStack.EMPTY:source.copyWithCount(left);
                if (!UsedItems.preservesRemainder(source,rest,left)) return reject(slot,Result.SECONDARY_DATA);
                inventory.set(slot,rest);
                var product=ShopCatalog.match(station,source);
                if (product==null) return reject(slot,Result.CHANGED);
                int tail=0;
                boolean reward=false;
                // Tags follow Delivery.sale: cash only, no supply, story transition or commodity observation.
                if (!Market.tag(product)) {
                    String sku=Market.key(station,product);
                    if (product.paired() && !TradeCondition.recycleOnly(product,source)) tail=PlateStock.remainder(next.orders(),sku);
                    var trade=new Market.Change(station,product,amount,sale.normal()>0?sale.stock():-1,source,null,paid);
                    var applied=Market.applyTrade(p,next,trade,Map.of(slot,rest),now);
                    if (!applied.ok()) return reject(slot,applied==TransactionService.Result.INVALID_DATA
                            ?Result.SECONDARY_DATA:Market.needsExact(station,source)?Result.SECONDARY_FULL:Result.CHANGED);
                    totals.merge(sku,new Total(station,amount,paid),Total::add);
                    // Use the original inventory for the mandatory sample check, including unselected slots.
                    reward=bonus==0 && station==Shop.Station.HILL && Delivery.portSale(p,source);
                    if (reward) bonus=Delivery.applyPortSale(journal);
                }
                rows.add(new Terms(line,image,sale,tail,reward));
                payment=Math.addExact(payment,paid);
                Math.addExact(before,Math.addExact(payment,bonus));
            } catch (ArithmeticException overflow) {
                return reject(slot,Result.BALANCE_LIMIT);
            } catch (RuntimeException invalid) {
                PlayerWallet.requireKnownOutcome(invalid);
                com.makar.utopia.Utopia.LOGGER.warn("Invalid batch sale data in slot {}",slot,invalid);
                return reject(slot,Result.SECONDARY_DATA);
            }
        }
        if (!totals.isEmpty() && !TrustStory.progress(journal,TrustStory.Goal.TRADE,station.name()))
            TrustStory.work(journal,false,now);
        boolean tutorial=TutorialService.available(p) && TutorialService.observeServer(journal,TutorialRules.Step.SELL);
        var quote=new Quote(List.copyOf(rows),before,payment,bonus);
        var plan=new Plan(draft,inventory,journal,totals,now,Math.addExact(before,Math.addExact(payment,bonus)),quote,tutorial);
        return new Attempt(plan,Result.NONE,-1);
    }
}
