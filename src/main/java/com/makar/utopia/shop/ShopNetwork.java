package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.client.ShopClient;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class ShopNetwork {
    private static final String VERSION = "2";
    private static final int MAX_PRODUCTS = 64;
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(Utopia.MOD_ID, "shop"), () -> VERSION, VERSION::equals, VERSION::equals);

    public record Request(int menuId, UUID session, long id, boolean buy, int slot, int amount, long revision) { }

    private ShopNetwork() { }

    static void register() {
        CHANNEL.messageBuilder(Request.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder(ShopNetwork::encodeRequest).decoder(ShopNetwork::decodeRequest)
                .consumerMainThread((packet, context) -> {
                    ServerPlayer player = context.get().getSender();
                    if (player != null && player.containerMenu instanceof ShopMenu menu) menu.handle(packet, player);
                }).add();
        CHANNEL.messageBuilder(ShopMenu.Snapshot.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ShopNetwork::encodeSnapshot).decoder(ShopNetwork::decodeSnapshot)
                .consumerMainThread((packet, context) -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        () -> () -> ShopClient.accept(packet))).add();
    }

    public static void request(Request request) {
        CHANNEL.sendToServer(request);
    }

    static void send(ServerPlayer player, ShopMenu.Snapshot snapshot) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), snapshot);
    }

    private static void encodeRequest(Request request, FriendlyByteBuf buffer) {
        buffer.writeVarInt(request.menuId);
        buffer.writeUUID(request.session);
        buffer.writeVarLong(request.id);
        buffer.writeBoolean(request.buy);
        buffer.writeVarInt(request.slot);
        buffer.writeVarInt(request.amount);
        buffer.writeVarLong(request.revision);
    }

    private static Request decodeRequest(FriendlyByteBuf buffer) {
        return new Request(buffer.readVarInt(), buffer.readUUID(), buffer.readVarLong(), buffer.readBoolean(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readVarLong());
    }

    private static void encodeSnapshot(ShopMenu.Snapshot snapshot, FriendlyByteBuf buffer) {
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
            buffer.writeEnum(item.status());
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
        }
    }

    private static ShopMenu.Snapshot decodeSnapshot(FriendlyByteBuf buffer) {
        int menuId = buffer.readVarInt();
        UUID session = buffer.readUUID();
        long reply = buffer.readVarLong();
        var result = buffer.readEnum(ShopMenu.Result.class);
        long cents = buffer.readVarLong();
        int productCount = buffer.readVarInt();
        if (productCount < 0 || productCount > MAX_PRODUCTS || cents < 0) throw new IllegalArgumentException("Invalid shop catalog");
        List<ShopMenu.Purchase> catalog = new ArrayList<>(productCount);
        for (int i = 0; i < productCount; i++) {
            int id = buffer.readVarInt();
            var category = buffer.readEnum(ShopMenu.Category.class);
            var icon = buffer.readItem();
            int quantity = buffer.readVarInt();
            long price = buffer.readVarLong();
            if (id != i || quantity <= 0 || quantity > 64 || price <= 0) throw new IllegalArgumentException("Invalid shop product");
            catalog.add(new ShopMenu.Purchase(id, category, icon, quantity, price, buffer.readEnum(ShopMenu.Result.class)));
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
            rows.add(new ShopMenu.Row(slot, revision, icon, quantity, unit, buffer.readBoolean(),
                    buffer.readEnum(ShopMenu.Result.class)));
        }
        return new ShopMenu.Snapshot(menuId, session, reply, result, cents, List.copyOf(catalog), List.copyOf(rows));
    }
}
