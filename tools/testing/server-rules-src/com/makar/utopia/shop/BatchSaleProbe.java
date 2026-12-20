package com.makar.utopia.shop;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.*;
import io.netty.buffer.Unpooled;
import java.util.*;

import static com.makar.utopia.shop.Shop.Station.HILL;

public final class BatchSaleProbe {
    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }
    private static void reject(Runnable action) {
        try { action.run(); throw new AssertionError("Invalid packet accepted"); }
        catch (IllegalArgumentException | IndexOutOfBoundsException expected) {}
    }
    private static void packets(UUID session) {
        var lines=new ArrayList<SalePackets.Line>();
        for (int i=35;i>=0;i--) lines.add(new SalePackets.Line(i,1,64));
        var request=new SalePackets.Request(1,session,1,0,lines);
        check(request.lines().get(0).slot()==0,"sort");
        var b=new FriendlyByteBuf(Unpooled.buffer());
        try {
            SalePackets.Request.write(request,b);
            check(b.readableBytes()==397 && SalePackets.Request.read(b).equals(request),"maximum payload");
            b.readerIndex(0); b.writeByte(0); reject(()->SalePackets.Request.read(b));
            b.clear(); SalePackets.Request.write(request,b); b.setByte(36,37); reject(()->SalePackets.Request.read(b));
            b.setByte(36,36); b.setByte(47,0); b.readerIndex(0); reject(()->SalePackets.Request.read(b));
            b.clear(); SalePackets.Request.write(request,b); b.setByte(46,65); reject(()->SalePackets.Request.read(b));
            b.clear(); SalePackets.Request.write(request,b); b.writerIndex(396); reject(()->SalePackets.Request.read(b));
            reject(()->new SalePackets.Line(36,1,1));
            reject(()->new SalePackets.Line(0,1,0));
            reject(()->new SalePackets.Request(1,session,1,0,List.of()));
            b.clear();
            var reply=new SalePackets.Reply(1,session,1,2,ShopMenu.Result.NONE,-1,50,1500);
            SalePackets.Reply.write(reply,b);
            check(reply.equals(SalePackets.Reply.read(b)),"reply");
            b.readerIndex(0); b.writeByte(1); reject(()->SalePackets.Reply.read(b));
        } finally { b.release(); }
    }

    private static ShopCatalog.Product find(String name) {
        return Market.catalog(HILL).stream().filter(p->p.itemId().getPath().contains(name)).findFirst().orElseThrow();
    }

    private static void replacedSlot(ServerPlayer p,ShopTrader trader) {
        check(PersistenceRuntime.beforePlace(p) && PlayerWallet.login(p),"second login");
        p.moveTo(trader.position());
        UUID session=UUID.randomUUID();
        var menu=new ShopMenu(8,p.getInventory(),trader,session,2);
        p.containerMenu=menu;
        var inv=p.getInventory();
        inv.setItem(0,new ItemStack(Items.GUNPOWDER,4));
        inv.setItem(1,new ItemStack(Items.GUNPOWDER,4));
        menu.sync();
        var lines=menu.view().rows().stream().filter(r->r.slot()<2)
                .map(r->new SalePackets.Line(r.slot(),r.revision(),1)).toList();
        Map<UUID,ServerPlayer> online=net.minecraftforge.fml.util.ObfuscationReflectionHelper.getPrivateValue(
                net.minecraft.server.players.PlayerList.class,p.server.getPlayerList(),"f_11197_");
        check(online.putIfAbsent(p.getUUID(),p)==null,"unique second identity");
        try {
            var old=Market.saleDraft().candidate;
            long cash=PlayerWallet.balance(p);
            menu.batch(new SalePackets.Request(8,session,1,0,lines),p);
            long token=menu.batchReply().token();
            check(token>0,"replacement quote");
            inv.getItem(1).getOrCreateTag().putInt("serial",42);
            menu.batch(new SalePackets.Request(8,session,2,token,lines),p);
            check(menu.batchReply().result()==ShopMenu.Result.CHANGED && menu.batchReply().slot()==1,"replacement rejected");
            menu.batch(new SalePackets.Request(8,session,3,token,lines),p);
            check(menu.batchReply().result()==ShopMenu.Result.CHANGED && menu.batchReply().slot()==-1,"token consumed");
            check(PlayerWallet.balance(p)==cash && inv.getItem(0).getCount()==4 && inv.getItem(1).getCount()==4
                    && Market.saleDraft().candidate.equals(old),"replacement left no effects");
        } finally {
            online.remove(p.getUUID(),p);
            p.containerMenu=p.inventoryMenu;
            PlayerWallet.logout(p);
        }
    }

    private static void limits(ServerPlayer p) {
        long now=System.currentTimeMillis();
        var next=Market.saleDraft().candidate;
        var food=p.getInventory().getItem(5);
        var product=ShopCatalog.match(HILL,food);
        var sale=Market.sale(HILL,food);
        String sku=Market.key(HILL,product);
        int room=sale.capacity()-sale.stock();
        check(room>=2,"food fixture room");
        if (room>2) LogisticsLedger.accept(next.orders(),sku,room-2,now,600000);
        var full=Market.sale(next,HILL,food,now);
        check(full.totals().size()==2,"only two fit");
        var sell=new Market.Change(HILL,product,2,full.stock(),food,null,full.totals().get(1));
        check(Market.applyTrade(p,next,sell,Map.of(5,food.copyWithCount(2)),now).ok()
                && Market.sale(next,HILL,food,now).quote().restriction()==ShopMenu.Result.STOCK_FULL,"shared cap");
        var tool=p.getInventory().getItem(4);
        var lot=new UsedStock.Lot("HILL/absent:fixture/",1,"AQID",now,true);
        while (next.used().size()<UsedStock.MAX_LOTS-1) next.used().put(UUID.randomUUID().toString(),lot);
        var first=Market.sale(next,HILL,tool,now);
        var transfer=new Market.Change(HILL,ShopCatalog.match(HILL,tool),1,first.stock(),tool,null,first.totals().get(0));
        check(Market.applyTrade(p,next,transfer,Map.of(4,ItemStack.EMPTY),now).ok()
                && Market.sale(next,HILL,tool,now).quote().restriction()==ShopMenu.Result.SECONDARY_FULL,"shared exact limit");
    }

    public static void verify(ServerPlayer p,ServerPlayer second) {
        UUID session=UUID.randomUUID();
        packets(session);
        check(PersistenceRuntime.beforePlace(p) && PlayerWallet.login(p),"player login");
        var j=TransactionService.journal(p);
        Delivery.move(j,DeliveryRules.Stage.RETURN);
        var story=new CompoundTag();
        story.putUUID("token",UUID.randomUUID());
        story.putInt("phase",com.makar.utopia.tutorial.StoryRules.Phase.RETURN.ordinal());
        j.put(StoryRework.KEY,story);
        check(TransactionService.commit(p,Map.of(),PlayerWallet.balance(p),j,null).ok(),"story fixture");
        var world=p.serverLevel();
        var id=HILL.identity(world);
        var trader=(ShopTrader)world.getEntity(id);
        if (trader==null) {
            trader=HILL.trader.get().create(world);
            trader.claim(id);
            trader.moveTo(0.5,85,0.5);
            check(world.addFreshEntity(trader),"trader");
        }
        replacedSlot(second,trader);
        p.moveTo(trader.position());
        var inv=p.getInventory();
        var plate=Market.catalog(HILL).stream().filter(ShopCatalog.Product::plate)
                .filter(item->Market.sale(HILL,item.newStack()).totals().size()>0)
                .filter(item->PlateStock.remainder(Market.saleDraft().candidate.orders(),Market.key(HILL,item))==0).findFirst().orElseThrow();
        var sample=new ItemStack(Items.GUNPOWDER);
        PlayerOwners.put(sample.getOrCreateTag(),StoryRework.SAMPLE,p.getUUID());
        Contracts.markFound(sample);
        inv.setItem(0,new ItemStack(Items.GUNPOWDER,6));
        inv.setItem(1,plate.newStack().copyWithCount(1));
        inv.setItem(2,plate.newStack().copyWithCount(1));
        inv.setItem(3,sample);
        inv.setItem(4,find("crowbar").newStack().copyWithCount(1));
        inv.setItem(5,find("hardtack").newStack().copyWithCount(4));
        inv.setItem(6,find("hardtack").newStack().copyWithCount(4));
        inv.setItem(7,new ItemStack(com.makar.utopia.Utopia.NORTH_TAG.get()));
        limits(p);
        var menu=new ShopMenu(7,inv,trader,session,1);
        p.containerMenu=menu;
        check(menu.stillValid(p),"valid fixture trader");
        menu.sync();
        var lines=new ArrayList<SalePackets.Line>();
        var offers=new ShopMenu.Offer[36];
        for (var row:menu.view().rows()) {
            int slot=row.slot();
            if (slot>7) continue;
            var stack=inv.getItem(slot);
            check(row.maxSale()>0,"eligible "+slot+" "+row.restriction());
            offers[slot]=new ShopMenu.Offer(stack.copy(),Market.sale(HILL,stack),row);
            lines.add(0,new SalePackets.Line(slot,row.revision(),slot==0 || slot==5 || slot==6?2:1));
        }
        check(lines.size()==8,"eight rows");
        var buffer=new FriendlyByteBuf(Unpooled.buffer());
        try {
            ShopSnapshotCodec.encodeSnapshot(menu.view(),buffer);
            check(ShopSnapshotCodec.decodeSnapshot(buffer).rows().size()==menu.view().rows().size(),"shop codec");
        } finally { buffer.release(); }
        var request=new SalePackets.Request(7,session,2,0,lines);
        long cash=PlayerWallet.balance(p),income=Market.infoCash().in();
        var old=Market.saleDraft().candidate;
        var initial=Market.infoTrade(HILL);
        var plan=BatchSale.plan(p,HILL,request,offers).plan();
        check(plan!=null && plan.quote().rows().get(3).reward() && plan.quote().bonus()==1500,"sample priority");
        check(plan.quote().rows().get(0).sale().equals(offers[0].sale()) && plan.quote().rows().get(1).sale().equals(offers[1].sale()),"single quote parity");
        check(plan.quote().rows().get(6).sale().stock()==offers[6].sale().stock()+2,"shared stock");
        check(plan.draft().candidate.used().size()==old.used().size()+1,"one exact tool only");
        check(Market.saleDraft().candidate.equals(old) && PlayerWallet.balance(p)==cash && inv.getItem(0).getCount()==6,"preview purity");
        if (!PlayerWallet.jsonActive()) {
            plan.journal().putString("rep_probe","invalid");
            check(!TransactionService.commitBatch(p,plan).ok(),"wallet refused after market prepare");
            Market.stop(); Market.start(p.server);
            check(PlayerWallet.balance(p)==cash && Market.infoCash().in()==income && inv.getItem(3)==sample
                    && Market.saleDraft().candidate.used().equals(old.used()),"recovery kept originals");
        }
        Map<UUID,ServerPlayer> online=net.minecraftforge.fml.util.ObfuscationReflectionHelper.getPrivateValue(
                net.minecraft.server.players.PlayerList.class,p.server.getPlayerList(),"f_11197_");
        check(online.putIfAbsent(p.getUUID(),p)==null,"unique test identity");
        try {
            menu.batch(new SalePackets.Request(7,UUID.randomUUID(),1,0,lines),p);
            check(menu.batchReply()==null,"session");
            var wrong=new ArrayList<>(lines);
            wrong.set(0,new SalePackets.Line(6,Long.MAX_VALUE,1));
            menu.batch(new SalePackets.Request(7,session,1,0,wrong),p);
            check(menu.batchReply().slot()==6 && menu.batchReply().result()==ShopMenu.Result.CHANGED
                    && inv.getItem(0).getCount()==6 && PlayerWallet.balance(p)==cash,"late stale line atomic");
            menu.batch(request,p);
            var reply=menu.batchReply();
            check(reply.token()>0 && reply.payment()==plan.quote().payment() && reply.bonus()==1500,"server preview "+reply);
            var confirm=new SalePackets.Request(7,session,3,reply.token(),lines);
            menu.batch(confirm,p);
            menu.batch(confirm,p);
            check(menu.view().result()==ShopMenu.Result.SOLD && PlayerWallet.balance(p)==cash+reply.payment()+1500,"confirm/replay");
            check(inv.getItem(0).getCount()==4 && inv.getItem(5).getCount()==2 && inv.getItem(6).getCount()==2
                    && inv.getItem(3).isEmpty() && inv.getItem(4).isEmpty(),"slots");
            check(Market.infoCash().in()==income+reply.payment()+1500 && Market.infoTrade(HILL).sales()==initial.sales()+4
                    && Market.infoTrade(HILL).earned()==initial.earned()+reply.payment()-offers[7].row().unitCents(),"cash once, 4 SKU, bonus separate");
            check(Delivery.stage(PlayerWallet.journal(p))==DeliveryRules.Stage.ROUTE,"story advanced");
            var committed=Market.saleDraft().candidate;
            Market.stop(); Market.start(p.server);
            check(Market.saleDraft().candidate.used().equals(committed.used()) && Market.infoTrade(HILL).sales()==initial.sales()+4,"reload");
            com.makar.utopia.Utopia.LOGGER.info("BATCH_SALE PASSED named={} {}",PlayerWallet.jsonActive(),Market.infoAudit());
        } finally {
            online.remove(p.getUUID(),p);
            p.containerMenu=p.inventoryMenu;
            PlayerWallet.logout(p);
        }
    }
}
