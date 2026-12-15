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
    private static final String VERSION = "6";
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
        CHANNEL.messageBuilder(Conversation.Selection.class, 2, NetworkDirection.PLAY_TO_SERVER)
                .encoder((r,b) -> {
                    b.writeVarInt(r.menu()).writeUUID(r.session()).writeVarInt(r.revision());
                    b.writeByte(r.answer());
                }).decoder(b -> new Conversation.Selection(b.readVarInt(),b.readUUID(),b.readVarInt(),b.readByte()))
                .consumerMainThread((r,c) -> {
                    var player = c.get().getSender();
                    if (player != null && player.containerMenu instanceof ShopMenu menu) menu.choose(player,r);
                }).add();
        CHANNEL.messageBuilder(Conversation.Page.class, 3, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ShopNetwork::writePage).decoder(ShopNetwork::readPage)
                .consumerMainThread((r,c) -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        () -> () -> ShopClient.accept(r))).add();
        CHANNEL.messageBuilder(Conversation.Reading.class, 4, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ShopNetwork::writeDocument).decoder(ShopNetwork::readDocument)
                .consumerMainThread((r,c) -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        () -> () -> ShopClient.accept(r))).add();
    }

    public static void choose(Conversation.Selection request) { CHANNEL.sendToServer(request); }

    static void sendStory(ServerPlayer player, Conversation.Page page) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),page);
    }

    static void sendStory(ServerPlayer player, Conversation.Reading reading) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),reading);
    }

    private static void writePage(Conversation.Page page, FriendlyByteBuf b) {
        b.writeUUID(page.session()).writeVarInt(page.revision());
        b.writeUtf(page.name(),32).writeUtf(page.role(),48).writeUtf(page.text(),600);
        b.writeBoolean(page.root());
        b.writeEnum(page.view());
        b.writeVarInt(page.answers().size());
        for (var a : page.answers()) {
            b.writeUtf(a.label(),64).writeUtf(a.lock(),32).writeBoolean(a.document());
            b.writeBoolean(a.type()!=null);
            if (a.type()!=null) b.writeEnum(a.type());
        }
    }

    private static Conversation.Page readPage(FriendlyByteBuf b) {
        UUID session = b.readUUID();
        int revision = b.readVarInt();
        String name = b.readUtf(32), role = b.readUtf(48), text = b.readUtf(600);
        boolean root = b.readBoolean();
        var view=b.readEnum(Conversation.View.class);
        int size = b.readVarInt();
        if (size < 0 || size > 5) throw new IllegalArgumentException("Invalid answer count");
        var answers = new ArrayList<Conversation.Answer>();
        for (int i=0; i<size; i++) answers.add(new Conversation.Answer(b.readUtf(64),b.readUtf(32),
                b.readBoolean(),b.readBoolean()?b.readEnum(QuestType.class):null));
        return new Conversation.Page(session,revision,name,role,text,List.copyOf(answers),root,view);
    }

    private static void writeDocument(Conversation.Reading reading, FriendlyByteBuf b) {
        b.writeBoolean(reading.session()!=null);
        if (reading.session()!=null) b.writeUUID(reading.session());
        var d = reading.document();
        b.writeUtf(reading.id(),40).writeUtf(d.title(),64).writeUtf(d.source(),80).writeUtf(d.stamp(),24)
                .writeUtf(d.body(),4096).writeUtf(d.sign(),80);
    }

    private static Conversation.Reading readDocument(FriendlyByteBuf b) {
        UUID session = b.readBoolean() ? b.readUUID() : null;
        String id = b.readUtf(40);
        if (!StoryBook.READABLE.contains(id)) throw new IllegalArgumentException("Unknown document");
        return new Conversation.Reading(session,id,new StoryBook.Document(b.readUtf(64), b.readUtf(80),
                b.readUtf(24), b.readUtf(4096), b.readUtf(80)));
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
            buffer.writeVarInt(item.lots());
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
            int lots=buffer.readVarInt();
            if (lots<0 || lots>4096) throw new IllegalArgumentException("Invalid stock");
            catalog.add(new ShopMenu.Purchase(id, category, icon, quantity, price, lots,buffer.readEnum(ShopMenu.Result.class)));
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
