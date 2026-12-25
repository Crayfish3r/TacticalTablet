package com.makar.utopia.shop;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class ShopSnapshotCodec {
    private static final int MAX_PRODUCTS = UsedStock.MAX_ID;

    private ShopSnapshotCodec() { }

    static void encodeSnapshot(ShopMenu.Snapshot snapshot, FriendlyByteBuf buffer) {
        buffer.writeVarInt(snapshot.menuId());
        buffer.writeUUID(snapshot.session());
        buffer.writeVarLong(snapshot.reply());
        buffer.writeEnum(snapshot.result());
        buffer.writeVarLong(snapshot.cents());
        buffer.writeVarInt(snapshot.catalog().size());
        for (var item : snapshot.catalog()) {
            buffer.writeVarInt(item.id());
            buffer.writeEnum(item.category());
            buffer.writeItem(item.icon());
            buffer.writeVarInt(item.count());
            buffer.writeVarLong(item.cents());
            buffer.writeVarInt(item.lots());
            buffer.writeEnum(item.status());
            buffer.writeVarInt(item.units()).writeVarInt(item.normal()).writeBoolean(item.resale());
            buffer.writeVarInt(item.pending()).writeVarInt(item.intakeMinutes()).writeVarInt(item.planned())
                    .writeVarInt(item.supplyMinutes()).writeVarInt(item.reason()).writeVarInt(item.moved()).writeBoolean(item.delayed());
            buffer.writeVarLong(item.quote());
        }
        buffer.writeVarInt(snapshot.rows().size());
        for (ShopMenu.Row row : snapshot.rows()) {
            buffer.writeVarInt(row.slot());
            buffer.writeVarLong(row.revision());
            buffer.writeItem(row.icon());
            buffer.writeVarInt(row.count());
            buffer.writeVarLong(row.unitCents());
            buffer.writeBoolean(row.gun());
            buffer.writeEnum(row.restriction());
            buffer.writeBoolean(row.batchBound());
            buffer.writeVarInt(row.stock()).writeVarInt(row.normal()).writeVarInt(row.capacity());
            buffer.writeVarInt(row.totals().size());
            for (long total:row.totals()) buffer.writeVarLong(total);
        }
    }

    static ShopMenu.Snapshot decodeSnapshot(FriendlyByteBuf buffer) {
        int menuId = buffer.readVarInt();
        UUID session = buffer.readUUID();
        long reply = buffer.readVarLong();
        var result = buffer.readEnum(ShopMenu.Result.class);
        long cents = buffer.readVarLong();
        int productCount = buffer.readVarInt();
        if (productCount < 0 || productCount > MAX_PRODUCTS || cents < 0) throw new IllegalArgumentException("Invalid shop catalog");
        List<ShopMenu.Purchase> catalog = new ArrayList<>(productCount);
        // IDs index the full server catalog. Sold-out products leave gaps.
        int previousId = -1;
        for (int i = 0; i < productCount; i++) {
            int id = buffer.readVarInt();
            if (id <= previousId || id >= MAX_PRODUCTS) throw new IllegalArgumentException("Invalid shop product ID");
            previousId = id;
            var category = buffer.readEnum(ShopMenu.Category.class);
            var icon = buffer.readItem();
            int quantity = buffer.readVarInt();
            long price = buffer.readVarLong();
            if (quantity <= 0 || quantity > 64 || price <= 0) throw new IllegalArgumentException("Invalid shop product");
            int lots=buffer.readVarInt();
            var status=buffer.readEnum(ShopMenu.Result.class);
            int units=buffer.readVarInt(),normal=buffer.readVarInt();
            boolean resale=buffer.readBoolean();
            if (lots<0 || units<0 || units>1_000_000 || normal<0 || normal>4096 || lots!=units/quantity
                    || normal==0 && (resale || units>1)) throw new IllegalArgumentException("Invalid stock");
            int pending=buffer.readVarInt(),intake=buffer.readVarInt(),planned=buffer.readVarInt(),supply=buffer.readVarInt();
            int reason=buffer.readVarInt(),moved=buffer.readVarInt();
            boolean delayed=buffer.readBoolean();
            if (pending<0 || planned<0 || (long)pending+units>LogisticsLedger.LIMIT || planned>LogisticsLedger.LIMIT
                    || intake<0 || intake>525600 || supply<0 || supply>525600 || reason<0 || reason>=LogisticsLedger.Reason.values().length
                    || moved<0 || moved>LogisticsLedger.LIMIT || (reason==0)!=(moved==0)
                    || pending==0 && intake!=0 || planned==0 && (supply!=0 || delayed)
                    || normal==0 && (pending!=0 || planned!=0 || reason!=0)) throw new IllegalArgumentException("Invalid logistics view");
            long quote=buffer.readVarLong();
            if (quote<=0 || id<UsedStock.FIRST_ID && quote!=price || id>=UsedStock.FIRST_ID &&
                    (!resale || lots!=1 || units!=quantity || normal!=quantity || pending!=0 || planned!=0 || reason!=0))
                throw new IllegalArgumentException("Invalid secondary offer");
            catalog.add(new ShopMenu.Purchase(id, category, icon, quantity, price, lots,status,units,normal,resale,
                    pending,intake,planned,supply,reason,moved,delayed,quote));
        }
        int count = buffer.readVarInt();
        if (count < 0 || count > Inventory.INVENTORY_SIZE) {
            throw new IllegalArgumentException("Invalid shop snapshot");
        }
        List<ShopMenu.Row> rows = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int slot = buffer.readVarInt();
            long revision = buffer.readVarLong();
            var icon = buffer.readItem();
            int quantity = buffer.readVarInt();
            long unit = buffer.readVarLong();
            if (slot < 0 || slot >= Inventory.INVENTORY_SIZE || quantity <= 0 || unit < 0 || revision <= 0) {
                throw new IllegalArgumentException("Invalid shop row");
            }
            boolean gun=buffer.readBoolean();
            var restriction=buffer.readEnum(ShopMenu.Result.class);
            boolean batchBound=buffer.readBoolean();
            int stock=buffer.readVarInt(), normal=buffer.readVarInt(), capacity=buffer.readVarInt();
            int size=buffer.readVarInt();
            if (stock<0 || stock>1_000_000 || normal<0 || capacity<normal || capacity>4096
                    || normal==0 && (stock!=0 || capacity!=0) || size<0 || size>Math.min(quantity,64)
                    || normal>0 && size>Math.max(0,capacity-stock)
                    && (!(icon.is(com.makar.utopia.Utopia.CROWBAR.get())
                        || com.makar.utopia.compat.FracturePointKevlar.plate(net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(icon.getItem())))
                        || stock>capacity || size>2*(capacity-stock)+1)
                    || (restriction==ShopMenu.Result.NONE)!=(size>0)) throw new IllegalArgumentException("Invalid sale quote");
            var totals=new ArrayList<Long>(size);
            long previous=0;
            for (int j=0;j<size;j++) {
                long total=buffer.readVarLong();
                if (total<=previous || j==0 && total!=unit) throw new IllegalArgumentException("Invalid sale total");
                totals.add(total); previous=total;
            }
            rows.add(new ShopMenu.Row(slot, revision, icon, quantity, unit, gun,restriction,totals,stock,normal,capacity,batchBound));
        }
        if (buffer.isReadable()) throw new IllegalArgumentException("Trailing shop snapshot data");
        return new ShopMenu.Snapshot(menuId, session, reply, result, cents, List.copyOf(catalog), List.copyOf(rows));
    }
}
