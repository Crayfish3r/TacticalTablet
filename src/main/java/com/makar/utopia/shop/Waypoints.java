package com.makar.utopia.shop;

import com.makar.utopia.client.MapMarkers;
import com.makar.utopia.Performance;
import com.makar.utopia.network.RequestLimits;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Private, dimension-scoped map coordinates. A request never loads or queries a remote chunk. */
public final class Waypoints {
    private static final String KEY="mapPins";
    private static final int LIMIT=32;
    private static SimpleChannel channel;
    public record Pin(int x,int y,int z,int color,String title,boolean visible) {
        public Pin(int x,int z,int color,String title,boolean visible) { this(x,0,z,color,title,visible); }
    }
    private record Edit(String dimension,Pin pin,boolean delete) {}
    private record View(String dimension,List<Pin> pins) {}
    private Waypoints() {}

    static void register(SimpleChannel wire) {
        channel=wire;
        wire.messageBuilder(Edit.class,3,NetworkDirection.PLAY_TO_SERVER)
                .encoder((r,b)->{b.writeUtf(r.dimension,128);write(r.pin,b);b.writeBoolean(r.delete);})
                .decoder(b->new Edit(b.readUtf(128),read(b),b.readBoolean()))
                .consumerMainThread((r,c)->handle(c.get().getSender(),r)).add();
        wire.messageBuilder(View.class,4,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Performance.measurePayload(Performance.Snapshot.WAYPOINTS, (v,b)->{
                    b.writeUtf(v.dimension,128);
                    b.writeVarInt(v.pins.size());
                    for (Pin pin:v.pins) write(pin,b);
                })).decoder(b->{
                    String dim=b.readUtf(128);
                    int n=b.readVarInt();
                    if (n<0 || n>LIMIT) throw new IllegalArgumentException("Invalid waypoint count");
                    List<Pin> pins=new ArrayList<>(n);
                    for (int i=0;i<n;i++) pins.add(read(b));
                    return new View(dim,List.copyOf(pins));
                }).consumerMainThread((v,c)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        ()->()->MapMarkers.receive(v.dimension,v.pins))).add();
    }

    static void write(Pin pin,FriendlyByteBuf b) {
        b.writeInt(pin.x).writeInt(pin.y).writeInt(pin.z).writeInt(pin.color);
        b.writeUtf(pin.title,32).writeBoolean(pin.visible);
    }
    static Pin read(FriendlyByteBuf b) {
        return new Pin(b.readInt(),b.readInt(),b.readInt(),b.readInt(),b.readUtf(32),b.readBoolean());
    }
    public static void edit(String dim,Pin pin,boolean delete) { channel.sendToServer(new Edit(dim,pin,delete)); }

    // Lookup hint only. The server resolves it against the sender's live journal.
    public static UUID shareKey(String dimension,Pin pin) {
        String key=dimension+"|"+pin.x+"|"+pin.y+"|"+pin.z+"|"+pin.color+"|"+pin.title;
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean allowed(ServerPlayer player,String dimension,Pin pin) {
        var id=ResourceLocation.tryParse(dimension);
        if (id==null || dimension.length()>128 || !id.toString().equals(dimension)
                || Math.abs((long)pin.x)>29999984 || Math.abs((long)pin.z)>29999984
                || pin.title.isBlank() || pin.title.length()>32
                || pin.title.chars().anyMatch(c->Character.isISOControl(c) || c==167)) return false;
        var level=player.server.getLevel(ResourceKey.create(Registries.DIMENSION,id));
        return level!=null && !level.isOutsideBuildHeight(pin.y)
                && level.getWorldBorder().isWithinBounds(pin.x+0.5,pin.z+0.5);
    }

    static Pin resolve(ServerPlayer player,String dimension,UUID key) {
        if (!dimension.equals(player.level().dimension().location().toString())) return null;
        var list=PlayerWallet.journal(player).getList(KEY,Tag.TAG_COMPOUND);
        if (list.size()>LIMIT) return null;
        for (int i=0;i<list.size();i++) {
            var n=list.getCompound(i);
            // Old entries receive an authoritative height via sync before becoming selectable.
            if (!dimension.equals(n.getString("dim")) || !n.contains("x",Tag.TAG_INT)
                    || !n.contains("y",Tag.TAG_INT) || !n.contains("z",Tag.TAG_INT)) continue;
            var pin=new Pin(n.getInt("x"),n.getInt("y"),n.getInt("z"),n.getInt("rgb"),n.getString("title"),false);
            if (allowed(player,dimension,pin) && shareKey(dimension,pin).equals(key)) return pin;
        }
        return null;
    }

    static People.Result addCopy(ServerPlayer player,String dimension,Pin pin) {
        if (!allowed(player,dimension,pin)) return People.Result.PIN_INVALID;
        if (!PlayerWallet.initialize(player)) return People.Result.SAVE;
        var journal=TransactionService.journal(player);
        if (journal.contains(KEY) && (!(journal.get(KEY) instanceof ListTag saved)
                || !saved.isEmpty() && saved.getElementType()!=Tag.TAG_COMPOUND)) return People.Result.SAVE;
        var list=journal.getList(KEY,Tag.TAG_COMPOUND);
        if (list.size()>=LIMIT) return People.Result.PIN_FULL;
        for (int i=0;i<list.size();i++) {
            var n=list.getCompound(i);
            if (dimension.equals(n.getString("dim")) && pin.x==n.getInt("x") && pin.z==n.getInt("z"))
                return People.Result.PIN_EXISTS;
        }
        list.add(entry(dimension,pin,pin.y));
        journal.put(KEY,list);
        if (!PlayerWallet.commit(player,Map.of(),PlayerWallet.balance(player),journal)) return People.Result.SAVE;
        sync(player);
        return People.Result.OK;
    }

    private static CompoundTag entry(String dimension,Pin pin,int y) {
        var n=new CompoundTag();
        n.putString("dim",dimension);
        n.putInt("x",pin.x); n.putInt("z",pin.z); n.putInt("y",y);
        n.putInt("rgb",pin.color|0xff000000);
        n.putString("title",pin.title.strip());
        n.putBoolean("visible",pin.visible);
        return n;
    }

    // Resolve Y once, on the server. Editing a title or receiving another snapshot never moves the pin.
    private static int height(ServerPlayer p,int x,int z) {
        var level=p.serverLevel();
        if (com.makar.utopia.boundary.CityBoundaries.isLesetsk(level)) {
            var ambulance=AmbulanceQuest.MARKER;
            if (x==ambulance.getX() && z==ambulance.getZ()) return ambulance.getY();
            var goal=FieldWork.markerHeight(p,x,z);
            if (goal!=null) return goal;
            var scene=com.makar.utopia.boundary.Incidents.markerHeight(level,x,z);
            if (scene!=null) return scene;
            for (var shop:Shop.Station.values()) {
                var at=shop.position();
                if (at.getX()==x && at.getZ()==z) return at.getY();
            }
        }
        var chunk=level.getChunkSource().getChunkNow(x>>4,z>>4);
        if (chunk!=null) {
            int surface=chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x&15,z&15)+1;
            if (surface>level.getMinBuildHeight()) return surface;
        }
        return com.makar.utopia.boundary.CityBoundaries.isLesetsk(level)?74:level.getSeaLevel();
    }

    static void sync(ServerPlayer p) {
        Safes.syncMap(p);
        String dim=p.level().dimension().location().toString();
        List<Pin> pins=new ArrayList<>();
        var saved=PlayerWallet.journal(p);
        var original=saved.getList(KEY,Tag.TAG_COMPOUND);
        var list=original;
        boolean migrated=false;
        for (int i=0;i<list.size() && pins.size()<LIMIT;i++) {
            var n=list.getCompound(i);
            if (!dim.equals(n.getString("dim"))) continue;
            if (!n.contains("y",Tag.TAG_INT)) {
                if (!migrated) {
                    list=original.copy();
                    n=list.getCompound(i);
                }
                n.putInt("y",height(p,n.getInt("x"),n.getInt("z")));
                migrated=true;
            }
            pins.add(new Pin(n.getInt("x"),n.getInt("y"),n.getInt("z"),
                    n.getInt("rgb"),n.getString("title"),n.getBoolean("visible")));
        }
        if (migrated) {
            var journal=saved.copy();
            if (!journal.contains("mapPinsBefore044")) journal.put("mapPinsBefore044",original.copy());
            journal.put(KEY,list);
            if (!PlayerWallet.initialize(p) || !PlayerWallet.commit(p,Map.of(),PlayerWallet.balance(p),journal)) {
                p.sendSystemMessage(Component.literal("Не удалось сохранить высоты меток"));
                return;
            }
        }
        var view=new View(dim,pins);
        Performance.Snapshot.WAYPOINTS.built();
        channel.send(PacketDistributor.PLAYER.with(()->p),view);
        Performance.Snapshot.WAYPOINTS.sent();
    }

    /** Remove only the pin explicitly created for the first marker lesson, never guess old pins. */
    static boolean clearTrainingPins(CompoundTag journal) {
        var list=journal.getList(KEY,Tag.TAG_COMPOUND); boolean changed=false;
        for (int i=list.size()-1;i>=0;i--) if (list.getCompound(i).getBoolean("tutorialPin")) { list.remove(i); changed=true; }
        if (changed) journal.put(KEY,list);
        return changed;
    }
    /** Arrival removes the saved pin from both tablet and world. Coordinates are server-owned. */
    static void arrived(ServerPlayer p) {
        if (!p.isAlive() || p.isSpectator() || p.containerMenu!=p.inventoryMenu || !PlayerWallet.ready(p)) return;
        String dim=p.level().dimension().location().toString();
        var current=PlayerWallet.journal(p);
        var original=current.getList(KEY,Tag.TAG_COMPOUND);
        if (original.size()>LIMIT) return;
        CompoundTag journal=null;
        ListTag list=null;
        for (int i=original.size()-1;i>=0;i--) {
            var pin=original.getCompound(i);
            if (!pin.getBoolean("visible") || !dim.equals(pin.getString("dim")) || !pin.contains("y",Tag.TAG_INT)
                    || !com.makar.utopia.tutorial.TutorialRules.near(p.getX(),p.getY(),p.getZ(),pin.getInt("x"),pin.getInt("y"),pin.getInt("z"))) continue;
            if (journal==null) {
                journal=current.copy();
                list=journal.getList(KEY,Tag.TAG_COMPOUND);
            }
            list.remove(i);
        }
        if (journal!=null && PlayerWallet.commit(p,Map.of(),PlayerWallet.balance(p),journal)) sync(p);
    }

    private static void handle(ServerPlayer p, Edit request) {
        if (!RequestLimits.allow(p,RequestLimits.Action.WAYPOINT) || !People.viewing(p) || p.containerMenu!=p.inventoryMenu || !p.isAlive() || p.isSpectator()
                || !p.level().dimension().location().toString().equals(request.dimension)) return;
        Pin pin=request.pin;
        if (pin.title.isBlank() || pin.title.chars().anyMatch(c->Character.isISOControl(c) || c==167)
                || Math.abs((long)pin.x)>29999984 || Math.abs((long)pin.z)>29999984) return;
        if (!PlayerWallet.initialize(p)) return;
        var journal=PlayerWallet.journal(p).copy();
        ListTag list=journal.getList(KEY,Tag.TAG_COMPOUND);
        CompoundTag previous=null;
        for (int i=0;i<list.size();i++) {
            var entry=list.getCompound(i);
            if (entry.getInt("x")==pin.x && entry.getInt("z")==pin.z && request.dimension.equals(entry.getString("dim"))) {
                previous=entry;
                list.remove(i);
                break;
            }
        }
        if (previous==null && request.delete) return;
        if (!request.delete) {
            if (list.size()>=LIMIT) {
                p.displayClientMessage(Component.literal("Лимит меток — 32"),true);
                return;
            }
            int y=previous!=null && previous.contains("y",Tag.TAG_INT)?previous.getInt("y"):height(p,pin.x,pin.z);
            var created=entry(request.dimension,pin,y);
            if (previous!=null && previous.getBoolean("tutorialPin")) created.putBoolean("tutorialPin",true);
            list.add(created);
        }
        journal.put(KEY,list);
        boolean learned=previous==null && !request.delete && TutorialService.available(p)
                && TutorialService.observeServer(journal,com.makar.utopia.tutorial.TutorialRules.Step.MARKER);
        if (learned) list.getCompound(list.size()-1).putBoolean("tutorialPin",true);
        if (TutorialService.introDone(journal)) clearTrainingPins(journal);
        if ((!learned && list.equals(PlayerWallet.journal(p).getList(KEY,Tag.TAG_COMPOUND)))
                || PlayerWallet.commit(p,Map.of(),PlayerWallet.balance(p),journal)) {
            sync(p);
            if (learned) TutorialService.sync(p);
            if (!request.delete && pin.visible) FieldWork.sound(p,com.makar.utopia.Utopia.BEEP);
        }
        else p.sendSystemMessage(Component.literal("Не удалось сохранить метку"));
    }
}
