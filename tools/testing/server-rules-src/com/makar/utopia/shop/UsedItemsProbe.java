package com.makar.utopia.shop;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.io.IOException;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import com.makar.utopia.compat.FracturePointKevlar;
import static com.makar.utopia.shop.Shop.Station.*;

/** Run from the existing server-rules probe after registry bootstrap. */
public final class UsedItemsProbe {
    public static void verify() {
        try {
            var stack=new ItemStack(Items.IRON_PICKAXE);
            stack.setDamageValue(37);
            stack.setHoverName(Component.literal("Secondary test"));
            var extra=new CompoundTag(); extra.putString("serial","original"); extra.putIntArray("test",new int[]{1,2,3});
            stack.getOrCreateTag().put("CustomData",extra);
            stack.getOrCreateTag().putBoolean(ContractItems.FOUND,true);
            var before=stack.save(new CompoundTag());
            String payload=UsedItems.capture(stack,1);
            var lot=new UsedStock.Lot("HILL/minecraft:iron_pickaxe/",1,payload,12345,true);
            var restored=UsedItems.forPurchase(UUID.randomUUID().toString(),lot);
            var expected=before.copy(); expected.getCompound("tag").remove(ContractItems.FOUND);
            if(!restored.save(new CompoundTag()).equals(expected) || restored.getDamageValue()!=37 || !stack.save(new CompoundTag()).equals(before))
                throw new AssertionError("Secondary original NBT/condition/source changed");
            stack.getOrCreateTag().putUUID(ContractItems.CARGO,UUID.randomUUID());
            try { UsedItems.capture(stack,1); throw new AssertionError("Bound item accepted"); } catch(IOException expectedFailure) { }
            var apples=new ItemStack(Items.APPLE,8); apples.getOrCreateTag().putString("custom","same stack");
            if(!UsedItems.preservesRemainder(apples,apples.copyWithCount(5),5)) throw new AssertionError("Partial sale remainder");
            com.makar.utopia.Utopia.LOGGER.info("USED_ITEMS_PROBE PASSED");
        } catch(IOException ex) { throw new AssertionError("Secondary NBT roundtrip",ex); }
    }

    private static void check(boolean value,String what) {
        if (!value) throw new AssertionError(what);
    }
    private static String sku(Shop.Station station,ShopCatalog.Product item) {
        return station+"/"+item.itemId()+"/"+item.variant();
    }
    private static ShopCatalog.Product find(Shop.Station station,String name) {
        return Market.catalog(station).stream().filter(p->p.itemId().getPath().equals(name)).findFirst().orElseThrow();
    }
    private static void add(Market.Ledger ledger,String sku,ItemStack stack,boolean ready) throws IOException {
        int n=stack.getCount();
        String id=UUID.randomUUID().toString();
        ledger.used().put(id,new UsedStock.Lot(sku,n,UsedItems.capture(stack,n),123456,ready));
        if (ready) ledger.goods().put(sku,MarketRules.at(n+ledger.goods().getOrDefault(sku,MarketRules.at(0,1)).count(),1));
        else LogisticsLedger.accept(ledger.orders(),sku,n,System.currentTimeMillis(),600000);
    }
    private static long sell(ServerPlayer p,Shop.Station station,ItemStack stack,int units) {
        p.getInventory().setItem(0,stack);
        var sale=Market.sale(station,stack);
        check(sale!=null && sale.totals().size()>=units,"quote "+stack+" "+sale);
        long cash=PlayerWallet.balance(p), price=sale.totals().get(units-1);
        var rest=stack.getCount()==units?ItemStack.EMPTY:stack.copyWithCount(stack.getCount()-units);
        check(Delivery.sale(p,station,0,stack,rest,cash+price,sale.stock()),"trade "+stack);
        check(ItemStack.matches(p.getInventory().getItem(0),rest),"remainder");
        return price;
    }
    private static void request(ServerPlayer p,ItemStack plate) {
        var world=p.serverLevel();
        var id=HILL.identity(world);
        var trader=(ShopTrader)world.getEntity(id);
        if (trader==null) {
            trader=HILL.trader.get().create(world);
            trader.claim(id);
            trader.moveTo(0.5,85,0.5);
            check(world.addFreshEntity(trader),"trader");
        }
        p.moveTo(trader.position());
        p.getInventory().setItem(0,plate);
        var session=UUID.randomUUID();
        var menu=new ShopMenu(7,p.getInventory(),trader,session,1);
        p.containerMenu=menu;
        check(menu.stillValid(p),"valid fixture trader");
        menu.sync();
        var row=menu.view().rows().stream().filter(r->r.slot()==0).findFirst().orElseThrow();
        var packet=new ShopNetwork.Request(7,session,1,false,0,1,row.revision());
        long cash=PlayerWallet.balance(p);
        // The isolated EmbeddedChannel fixture never joins the roster via PlayerList.placeNewPlayer.
        Map<UUID,ServerPlayer> online=net.minecraftforge.fml.util.ObfuscationReflectionHelper.getPrivateValue(
                net.minecraft.server.players.PlayerList.class,p.server.getPlayerList(),"f_11197_");
        check(online.putIfAbsent(p.getUUID(),p)==null,"unique test identity");
        try {
            menu.handle(packet,p);
            check(PlayerWallet.balance(p)==cash+row.unitCents(),"first packet "+menu.view().result());
            menu.handle(packet,p);
            check(PlayerWallet.balance(p)==cash+row.unitCents() && p.getInventory().getItem(0).getCount()==1,"replay");
            menu.handle(new ShopNetwork.Request(7,session,2,false,0,1,row.revision()),p);
            check(menu.view().result()==ShopMenu.Result.CHANGED && PlayerWallet.balance(p)==cash+row.unitCents(),"stale revision");
        } finally {
            online.remove(p.getUUID(),p);
            p.containerMenu=p.inventoryMenu;
        }
    }
    public static void market(ServerPlayer p,String phase) throws IOException {
        var server=p.server;
        var data=server.getWorldPath(LevelResource.ROOT).resolve("data");
        var players=server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        var store=new MarketStore(data,players);
        var ledger=store.load();
        var band=find(MEDICAL,"israeli_bandage");
        var bar=find(HILL,"snikers").newStack();
        bar.getOrCreateTag().putBoolean("UtopiaHalfBar",true);
        check(Market.sale(HILL,bar)==null,"no restored half-bar");
        var crow=find(HILL,"crowbar").newStack();
        check(Market.needsExact(HILL,crow),"new durable tool");
        crow.setDamageValue(1);
        check(Market.needsExact(HILL,crow),"worn tool");
        var gun=find(HILL,"modern_kinetic_gun").newStack();
        gun.getOrCreateTag().putInt("GunCurrentAmmoCount",7);
        check(Market.needsExact(HILL,gun),"armed weapon");
        var bag=find(HILL,"fracturepoint_ratnik_6sh72").newStack();
        var storage=bag.getCapability(net.minecraftforge.common.capabilities.ForgeCapabilities.ITEM_HANDLER).orElseThrow(()->new AssertionError("gear storage"));
        check(storage.insertItem(0,new ItemStack(Items.APPLE),false).isEmpty()
                && Market.sale(HILL,bag).quote().restriction()==ShopMenu.Result.EMPTY_GEAR,"native storage");
        var raw=band.newStack().save(new CompoundTag());
        var caps=new CompoundTag(); caps.putString("absent:state","individual");
        raw.put("ForgeCaps",caps);
        var bytes=new java.io.ByteArrayOutputStream();
        net.minecraft.nbt.NbtIo.write(raw,new java.io.DataOutputStream(bytes));
        var capLot=new UsedStock.Lot(sku(MEDICAL,band),band.quantity(),Base64.getEncoder().encodeToString(bytes.toByteArray()),123,true);
        var isolated=ledger.copy();
        String capId=UUID.randomUUID().toString();
        isolated.used().put(capId,capLot);
        isolated.goods().put(capLot.sku(),MarketRules.at(100,1));
        Market.migrateStock(isolated,System.currentTimeMillis());
        check(capLot.equals(isolated.used().get(capId)),"never discard incompatible ForgeCaps");
        var marked=band.newStack();
        marked.setHoverName(Component.literal("Named"));
        check(Market.needsExact(MEDICAL,marked),"custom name");
        marked=band.newStack();
        marked.getOrCreateTag().putInt("charges",1);
        check(Market.needsExact(MEDICAL,marked),"individual charges");
        marked.getOrCreateTag().putUUID(ContractItems.CARGO,UUID.randomUUID());
        check(Market.sale(MEDICAL,marked).totals().isEmpty(),"bound goods");
        var rng=net.minecraft.util.RandomSource.create(7);
        int bandages=0;
        for(int i=0;i<50;i++) for (var item:FieldLoot.incident(MEDICAL,rng)) if (item.is(band.newStack().getItem())) {
            check(!Market.needsExact(MEDICAL,item),"field bandage "+item.serializeNBT()); bandages++;
        }
        check(bandages>0,"field loot sampled");
        for (var item:ShopCatalog.purchases(MEDICAL)) {
            var stack=item.newStack();
            check(Market.needsExact(MEDICAL,stack)==(stack.getMaxDamage()>0),"medical durability "+stack.serializeNBT());
        }
        var sight=Market.catalog(HILL).stream().filter(a->a.variant().equals("tacz:sight_okp7")).findFirst().orElseThrow().newStack();
        var model=com.tacz.guns.api.item.IGun.getIGunOrNull(gun);
        var part=com.tacz.guns.api.item.IAttachment.getIAttachmentOrNull(sight);
        check(model!=null && part!=null && model.allowAttachmentType(gun,part.getType(sight))
                && model.allowAttachment(gun,sight) && com.tacz.guns.api.TimelessAPI.getCommonGunIndex(model.getGunId(gun))
                .orElseThrow().getGunData().getAmmoId().toString().equals("tacz:9mm"),"native Uzi compatibility");
        var plates=Market.catalog(HILL).stream().filter(ShopCatalog.Product::plate).toList();
        check(plates.size()==3,"all three registered plates");
        for (var product:plates) {
            var stack=product.newStack();
            float max=FracturePointKevlar.maximum(stack);
            check(max==(product.itemId().equals(FracturePointKevlar.ITEM)?51:product.itemId().getPath().contains("ceramic")?61:75),"material "+product);
            check(FracturePointKevlar.full(stack) && !Market.needsExact(HILL,stack),"full template");
            for (float ratio:new float[]{.499f,.5f,.501f,1f,-1,1.01f,Float.NaN,Float.NEGATIVE_INFINITY,Float.POSITIVE_INFINITY}) {
                stack.getOrCreateTag().putFloat("PlateDurability",max*ratio);
                var quote=Market.sale(HILL,stack);
                check(!quote.totals().isEmpty()==(ratio>=.5f && ratio<=1),"threshold "+product+" "+ratio);
            }
            stack.getOrCreateTag().putInt("PlateDurability",1);
            check(Market.sale(HILL,stack).totals().isEmpty(),"malformed tag");
        }
        var plate=plates.get(0);
        String key=sku(HILL,plate), powder="HILL/minecraft:gunpowder/", med=sku(MEDICAL,band);
        if (phase.equals("restart")) {
            check(PlateStock.remainder(ledger.orders(),key)==1 && Market.infoItems(HILL).get(key).sold()==3,"durable tail + statistics");
            check(UsedStock.units(ledger.used(),med,true)+UsedStock.units(ledger.used(),med,false)==0,"no new bandage lots");
            check(!Market.migrateStock(ledger,System.currentTimeMillis()),"idempotent restart");
            check(PersistenceRuntime.beforePlace(p) && PlayerWallet.login(p),"restart login");
            int capacity=Market.sale(HILL,plate.newStack()).capacity();
            int shelf=capacity-LogisticsLedger.pending(ledger.orders(),key)-1;
            ledger.goods().put(key,MarketRules.at(shelf,System.currentTimeMillis()));
            store.write(new Market.Prepared(null,ledger,null,null),null);
            Market.stop(); Market.start(server);
            var pair=plate.newStack().copyWithCount(2);
            pair.setHoverName(Component.literal("Recycling"));
            var sale=Market.sale(HILL,pair);
            check(sale.stock()==capacity && sale.totals().size()==1 && !Market.needsExact(HILL,pair),"reserved slot");
            var row=new ShopMenu.Row(0,1,ShopCatalog.icon(pair),2,sale.quote().cents(),false,
                    ShopMenu.Result.NONE,sale.totals(),sale.stock(),sale.normal(),capacity);
            var buffer=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
            try {
                ShopSnapshotCodec.encodeSnapshot(new ShopMenu.Snapshot(1,UUID.randomUUID(),0,ShopMenu.Result.NONE,
                        0,List.of(),List.of(row)),buffer);
                check(ShopSnapshotCodec.decodeSnapshot(buffer).rows().get(0).maxSale()==1,"plate codec");
            } finally { buffer.release(); }
            if (!PlayerWallet.jsonActive()) {
                // Invalid journal is refused by the legacy wallet after market prepare.
                p.getInventory().setItem(0,pair);
                var invalid=new CompoundTag(); invalid.putString("rep_probe","invalid type");
                var trade=new Market.Change(HILL,plate,1,capacity,pair,null,sale.quote().cents());
                var before=PlayerWallet.balance(p);
                var failed=TransactionService.commit(p,Map.of(0,pair.copyWithCount(1)),before+trade.payment(),invalid,trade);
                check(failed==TransactionService.Result.INVALID_DATA && PlayerWallet.balance(p)==before && p.getInventory().getItem(0).getCount()==2,"failed wallet");
                Market.stop(); Market.start(server);
                check(PlateStock.remainder(new MarketStore(data,players).load().orders(),key)==1,"recovered pre-trade tail");
            }
            sell(p,HILL,pair,1);
            check(Market.sale(HILL,plate.newStack()).quote().restriction()==ShopMenu.Result.STOCK_FULL,"full stock");
            var full=new MarketStore(data,players).load();
            check(PlateStock.remainder(full.orders(),key)==0 && full.used().size()==4
                    && LogisticsLedger.pending(full.orders(),key)+full.goods().get(key).count()==capacity,"one full item");
            PlayerWallet.logout(p);
            return;
        }
        int initial=ledger.goods().get(key).count();
        add(ledger,key,plate.newStack().copyWithCount(2),true);
        add(ledger,key,plate.newStack(),true);
        add(ledger,key,plate.newStack(),false);
        var bad=plate.newStack(); bad.getOrCreateTag().putFloat("PlateDurability",1);
        add(ledger,key,bad,true);
        add(ledger,med,band.newStack(),true);
        add(ledger,med,band.newStack(),false);
        add(ledger,powder,new ItemStack(Items.GUNPOWDER,4),true);
        add(ledger,powder,new ItemStack(Items.GUNPOWDER,2),false);
        String absent="HILL/absent:relic/";
        ledger.goods().put(absent,MarketRules.at(1,1));
        ledger.used().put(UUID.randomUUID().toString(),new UsedStock.Lot(absent,1,"AQID",123,true));
        var oldMed=ledger.goods().get(med);
        long due=LogisticsLedger.due(ledger.orders(),med), plateDue=LogisticsLedger.due(ledger.orders(),key);
        store.write(new Market.Prepared(null,ledger,null,null),null);
        Market.stop(); Market.start(server);
        var after=new MarketStore(data,players).load();
        check(after.goods().get(med).equals(oldMed) && LogisticsLedger.pending(after.orders(),med)==3
                && LogisticsLedger.due(after.orders(),med)==due,"standard subset and due");
        check(after.goods().get(key).count()==initial+2 && LogisticsLedger.pending(after.orders(),key)==1
                && LogisticsLedger.due(after.orders(),key)==plateDue && Market.offer(HILL,plate,0).units()==initial+1,"plate subset");
        check(after.used().size()==4 && UsedStock.units(after.used(),absent,true)==1 && UsedStock.units(after.used(),key,true)==1,"quarantine");
        check(!Market.migrateStock(after,System.currentTimeMillis()),"idempotent migration");
        try (var files=java.nio.file.Files.list(data)) {
            check(files.anyMatch(f->f.getFileName().toString().startsWith("utopia-market.before-polish01-")),"archive");
        }
        for (var station:List.of(HILL,MARKET)) {
            var gp=new ItemStack(Items.GUNPOWDER);
            var product=ShopCatalog.match(station,gp);
            check(Market.catalog(station).stream().noneMatch(ShopCatalog.Product::buybackOnly)
                    && !Market.permitted(station,product,true) && Market.quote(station,gp).cents()==10
                    && Market.usedOffers(station,0,true).isEmpty()
                    && Market.infoBrief(station,1).rows().stream().noneMatch(r->r.sku().contains("gunpowder")),"powder ban");
        }
        check(PersistenceRuntime.beforePlace(p) && PlayerWallet.login(p),"player login");
        for (var product:List.of(band,find(MEDICAL,"sterile_gauze"),find(MEDICAL,"cast_tape"),find(HILL,"hardtack"))) {
            var station=product.category()==ShopMenu.Category.FOOD?HILL:MEDICAL;
            for (int n:new int[]{1,product.quantity()}) {
                var stack=product.newStack().copyWithCount(n);
                Contracts.markFound(stack);
                check(!Market.needsExact(station,stack),"standard stock "+stack.serializeNBT());
                sell(p,station,stack,n);
            }
        }
        var powderProduct=ShopCatalog.match(HILL,new ItemStack(Items.GUNPOWDER));
        for (String id:new String[]{null,after.used().entrySet().stream().filter(e->e.getValue().sku().equals(powder)
                && e.getValue().ready()).findFirst().orElseThrow().getKey()}) {
            var buy=new Market.Change(HILL,powderProduct,id==null?-1:-4,-1,null,id,1);
            check(TransactionService.commit(p,Map.of(0,new ItemStack(Items.GUNPOWDER)),PlayerWallet.balance(p)-1,null,buy)
                    ==TransactionService.Result.CONFLICT,"stale powder purchase");
        }
        var old=Market.sale(HILL,plate.newStack());
        p.getInventory().setItem(0,bad);
        long cash=PlayerWallet.balance(p);
        check(!Delivery.sale(p,HILL,0,bad,ItemStack.EMPTY,cash+old.quote().cents(),old.stock())
                && PlayerWallet.balance(p)==cash && ItemStack.matches(p.getInventory().getItem(0),bad),"forged commit refused");
        request(p,plate.newStack().copyWithCount(2));
        Market.stop(); Market.start(server);
        check(PlateStock.remainder(new MarketStore(data,players).load().orders(),key)==1,"first sale persisted");
        sell(p,HILL,plates.get(1).newStack(),1);
        sell(p,MARKET,plate.newStack(),1);
        sell(p,HILL,plate.newStack(),1);
        check(Market.offer(HILL,plate,0).pending()==2,"second plate makes one");
        sell(p,HILL,plate.newStack(),1);
        check(Market.offer(HILL,plate,0).pending()==2 && Market.infoItems(HILL).get(key).sold()==3,"third plate");
        var journal=TransactionService.journal(p);
        Delivery.move(journal,DeliveryRules.Stage.RETURN);
        var story=new CompoundTag();
        story.putUUID("token",UUID.randomUUID());
        story.putInt("phase",com.makar.utopia.tutorial.StoryRules.Phase.RETURN.ordinal());
        journal.put(StoryRework.KEY,story);
        check(TransactionService.commit(p,Map.of(),PlayerWallet.balance(p),journal,null).ok(),"port fixture");
        var sample=new ItemStack(Items.GUNPOWDER);
        PlayerOwners.put(sample.getOrCreateTag(),StoryRework.SAMPLE,p.getUUID()); Contracts.markFound(sample);
        cash=PlayerWallet.balance(p);
        check(Delivery.portSale(p,sample),"personal powder");
        sell(p,HILL,sample,1);
        check(PlayerWallet.balance(p)==cash+1510 && StoryRework.completed(PlayerWallet.journal(p))==2
                && Market.infoItems(HILL).get(powder).earned()==10,"port bonus and stats");
        var saved=new MarketStore(data,players).load();
        check(saved.used().size()==4 && saved.goods().get(powder).count()==4 && LogisticsLedger.pending(saved.orders(),powder)==2,"historical stock");
        check(PlateStock.remainder(saved.orders(),sku(MARKET,plate))==1 && PlateStock.remainder(saved.orders(),sku(HILL,plates.get(1)))==1,"independent tails");
        PlayerWallet.logout(p);
        com.makar.utopia.Utopia.LOGGER.info("MARKET_POLISH named={} fieldBandages={} {}",PlayerWallet.jsonActive(),bandages,Market.infoAudit());
    }
}
