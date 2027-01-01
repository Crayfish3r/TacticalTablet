package com.makar.utopia.network;

import com.makar.utopia.Utopia;
import com.makar.utopia.Performance;
import com.makar.utopia.boundary.CityZone;
import com.makar.utopia.boundary.MapDistrict;
import com.makar.utopia.boundary.Polygon;
import com.makar.utopia.client.TabletMapState;
import com.makar.utopia.darkness.DarknessClient;
import com.makar.utopia.environment.EnvironmentSettings;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public final class MapNetwork {
    public static final int MAX_DIMENSION_LENGTH = 128;
    private static final int MAX_DISTRICT_ID_LENGTH = 32;
    private static final int MAX_DISTRICTS = MapDistrict.values().length;
    private static final String VERSION = "13";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(Utopia.MOD_ID, "map"), () -> VERSION, VERSION::equals, VERSION::equals);

    public record Geometry(ResourceLocation dimension, Polygon perimeter, Polygon hill, Polygon port,
                           Map<MapDistrict, Polygon> districts) {
        public Geometry {
            districts = Map.copyOf(districts);
        }
    }
    public enum Protection { SAFE, TIMED, PVP, COMBAT }
    public record Status(CityZone zone, Protection mode, int remainingMillis) { }
    public record Incident(Polygon area,String title,String status,String detail,int x,int z) {}
    public static void sendIncident(ServerPlayer player,Incident info) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),info);
        Performance.Snapshot.INCIDENT.sent();
    }

    public record SafePin(int number,int x,int y,int z) { }
    private static final int MAX_SAFE_PINS=com.makar.utopia.persistence.player.NamedOwnership.SAFE_LIMIT;
    public record SafePins(String dimension,List<SafePin> pins) {
        public SafePins { if(pins.size()>MAX_SAFE_PINS)throw new IllegalArgumentException("Too many safe pins"); pins=List.copyOf(pins); }
    }
    public static void sendSafePins(ServerPlayer player,String dimension,List<SafePin> pins) {
        CHANNEL.send(PacketDistributor.PLAYER.with(()->player),new SafePins(dimension,pins));
    }
    private record Snapshot(Geometry geometry, Status status) { }

    private MapNetwork() { }

    private record Arrival(boolean ready,String reason) {}
    public static void died(ServerPlayer player,String reason) {
        CHANNEL.send(PacketDistributor.PLAYER.with(()->player),new Arrival(false,reason));
    }
    public static void arrived(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(()->player),new Arrival(true,""));
    }

    public static void register() {
        CHANNEL.messageBuilder(EnvironmentSettings.class, 6, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(EnvironmentSettings::encode).decoder(EnvironmentSettings::decode)
                .consumerMainThread((settings, context) -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        () -> () -> DarknessClient.receive(settings, context.get().getNetworkManager())))
                .add();
        CHANNEL.messageBuilder(SafePins.class,5,NetworkDirection.PLAY_TO_CLIENT)
                .encoder((r,b)->{
                    b.writeUtf(r.dimension(),MAX_DIMENSION_LENGTH).writeVarInt(r.pins().size());
                    // One complete replacement, at most 80,000 bytes of positions. No item or owner data.
                    for(var pin:r.pins()) b.writeBlockPos(new net.minecraft.core.BlockPos(pin.x(),pin.y(),pin.z()));
                }).decoder(b->{
                    String dimension=b.readUtf(MAX_DIMENSION_LENGTH); int n=b.readVarInt();
                    if(n<0 || n>MAX_SAFE_PINS || b.readableBytes()!=8*n) throw new IllegalArgumentException("Invalid safe pin count");
                    var pins=new ArrayList<SafePin>(n);
                    for(int i=0;i<n;i++) {
                        var pos=b.readBlockPos();
                        pins.add(new SafePin(i+1,pos.getX(),pos.getY(),pos.getZ()));
                    }
                    return new SafePins(dimension,pins);
                }).consumerMainThread((r,c)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->TabletMapState.setSafePins(r))).add();
        CHANNEL.messageBuilder(Arrival.class,4,NetworkDirection.PLAY_TO_CLIENT)
                .encoder((r,b)->{b.writeBoolean(r.ready);b.writeUtf(r.reason,96);})
                .decoder(b->new Arrival(b.readBoolean(),b.readUtf(96)))
                .consumerMainThread((r,c)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        ()->()->com.makar.utopia.client.SpawnCurtain.receive(r.ready,r.reason))).add();
        CHANNEL.messageBuilder(Incident.class,3,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Performance.measurePayload(Performance.Snapshot.INCIDENT, (i,b) -> {
                    b.writeBoolean(i.area!=null);
                    if (i.area!=null) {
                        writePolygon(b,i.area);
                        b.writeUtf(i.title,64).writeUtf(i.status,80).writeUtf(i.detail,96);
                        b.writeInt(i.x).writeInt(i.z);
                    }
                }))
                .decoder(b -> b.readBoolean()?new Incident(readPolygon(b),b.readUtf(64),b.readUtf(80),b.readUtf(96),b.readInt(),b.readInt())
                        :new Incident(null,"","","",0,0))
                .consumerMainThread((packet,context) -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        () -> () -> TabletMapState.setIncident(packet)))
                .add();
        CHANNEL.messageBuilder(Snapshot.class, 0, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Performance.measurePayload(Performance.Snapshot.MAP, MapNetwork::encodeSnapshot))
                .decoder(MapNetwork::decodeSnapshot)
                .consumerMainThread((packet, context) -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        () -> () -> TabletMapState.setGeometry(packet.geometry, packet.status)))
                .add();
        CHANNEL.messageBuilder(Status.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Performance.measurePayload(Performance.Snapshot.MAP_STATUS, MapNetwork::writeStatus))
                .decoder(MapNetwork::readStatus)
                .consumerMainThread((packet, context) -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        () -> () -> TabletMapState.setStatus(packet)))
                .add();
    }

    public static void sendDarkness(ServerPlayer player, EnvironmentSettings settings) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), settings);
    }

    public static void sendGeometry(ServerPlayer player, Geometry geometry, Status status) {
        var snapshot=new Snapshot(geometry,status);
        Performance.Snapshot.MAP.built();
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),snapshot);
        Performance.Snapshot.MAP.sent();
    }

    public static void sendStatus(ServerPlayer player, Status status) {
        Performance.Snapshot.MAP_STATUS.built();
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), status);
        Performance.Snapshot.MAP_STATUS.sent();
    }

    private static void encodeSnapshot(Snapshot packet, FriendlyByteBuf buffer) {
        buffer.writeUtf(packet.geometry.dimension.toString(), MAX_DIMENSION_LENGTH);
        writePolygon(buffer, packet.geometry.perimeter);
        writePolygon(buffer, packet.geometry.hill);
        buffer.writeBoolean(packet.geometry.port != null);
        if (packet.geometry.port != null) writePolygon(buffer, packet.geometry.port);
        buffer.writeVarInt(packet.geometry.districts.size());
        for (var entry : packet.geometry.districts.entrySet()) {
            buffer.writeUtf(entry.getKey().id(), MAX_DISTRICT_ID_LENGTH);
            writePolygon(buffer, entry.getValue());
        }
        writeStatus(packet.status, buffer);
    }

    private static Snapshot decodeSnapshot(FriendlyByteBuf buffer) {
        ResourceLocation dimension = new ResourceLocation(buffer.readUtf(MAX_DIMENSION_LENGTH));
        Polygon perimeter = readPolygon(buffer);
        Polygon hill = readPolygon(buffer);
        Polygon port = buffer.readBoolean() ? readPolygon(buffer) : null;
        int count = buffer.readVarInt();
        if (count < 0 || count > MAX_DISTRICTS) throw new IllegalArgumentException("Invalid district count: " + count);
        var districts = new EnumMap<MapDistrict, Polygon>(MapDistrict.class);
        for (int i = 0; i < count; i++) {
            MapDistrict district = MapDistrict.fromId(buffer.readUtf(MAX_DISTRICT_ID_LENGTH));
            if (districts.putIfAbsent(district, readPolygon(buffer)) != null) {
                throw new IllegalArgumentException("Duplicate map district: " + district.id());
            }
        }
        return new Snapshot(new Geometry(dimension, perimeter, hill, port, districts), readStatus(buffer));
    }

    private static void writeStatus(Status status, FriendlyByteBuf buffer) {
        buffer.writeEnum(status.zone);
        buffer.writeEnum(status.mode);
        buffer.writeVarInt(status.remainingMillis);
    }

    private static Status readStatus(FriendlyByteBuf buffer) {
        CityZone zone = buffer.readEnum(CityZone.class);
        Protection mode=buffer.readEnum(Protection.class);
        int remaining=buffer.readVarInt();
        int max=switch (mode) {
            case SAFE, PVP -> 0;
            case TIMED -> CityZone.TIMED_PROTECTION_MILLIS;
            case COMBAT -> 90_000;
        };
        if (remaining<0 || remaining>max || max>0 && remaining==0)
            throw new IllegalArgumentException("Invalid protection timer: "+remaining);
        return new Status(zone,mode,remaining);
    }

    private static void writePolygon(FriendlyByteBuf buffer, Polygon polygon) {
        buffer.writeVarInt(polygon.vertices().size());
        for (Polygon.Point point : polygon.vertices()) {
            buffer.writeDouble(point.x());
            buffer.writeDouble(point.z());
        }
    }

    private static Polygon readPolygon(FriendlyByteBuf buffer) {
        int count = buffer.readVarInt();
        if (count < 3 || count > Polygon.MAX_VERTICES) throw new IllegalArgumentException("Invalid vertex count: " + count);
        List<Polygon.Point> points = new ArrayList<>(count);
        for (int i = 0; i < count; i++) points.add(new Polygon.Point(buffer.readDouble(), buffer.readDouble()));
        return new Polygon(points);
    }
}
