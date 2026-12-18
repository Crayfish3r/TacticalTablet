package com.makar.utopia.shop;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.item.ItemStack;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

public final class ShopSnapshotProbe {
    private static void roundTrip(boolean valid, int... ids) {
        var products = Arrays.stream(ids).mapToObj(id -> id>=UsedStock.FIRST_ID && valid
                ?new ShopMenu.Purchase(id,ShopMenu.Category.GEAR,null,1,100,1,ShopMenu.Result.NONE,
                        1,1,true,0,0,0,0,0,0,false,17)
                :new ShopMenu.Purchase(id,ShopMenu.Category.FOOD,null,1,100,1,ShopMenu.Result.NONE,
                        1,10,false,2,3,4,20,3,2,true)).toList();
        var snapshot = new ShopMenu.Snapshot(1, UUID.randomUUID(), 0, ShopMenu.Result.NONE, 500, products, List.of());
        var buffer = new FriendlyByteBuf(Unpooled.buffer()) {
            // Stand in for empty icons without bootstrapping Minecraft registries.
            @Override public FriendlyByteBuf writeItem(ItemStack stack) {
                writeBoolean(false);
                return this;
            }
            @Override public ItemStack readItem() {
                if (readBoolean()) throw new AssertionError("Unexpected icon");
                return null;
            }
        };
        try {
            ShopSnapshotCodec.encodeSnapshot(snapshot, buffer);
            var received = ShopSnapshotCodec.decodeSnapshot(buffer);
            if (!valid || !snapshot.equals(received) || buffer.isReadable()) throw new AssertionError(Arrays.toString(ids));
        } catch (IllegalArgumentException ex) {
            if (valid) throw ex;
        } finally {
            buffer.release();
        }
    }

    public static void main(String[] args) {
        roundTrip(true);
        roundTrip(true, 0, 1, 2);
        roundTrip(true, 0, 2, 5);
        roundTrip(true, 3, 63, 255);
        roundTrip(true, 0, 256, 383);
        roundTrip(false, -1);
        roundTrip(false, 256); // ordinary data cannot masquerade as a secondary listing
        roundTrip(false, 384);
        roundTrip(false, 2, 2);
        roundTrip(false, 2, 1);
        System.out.println("SHOP_SNAPSHOT_PROBE PASSED");
    }
}
