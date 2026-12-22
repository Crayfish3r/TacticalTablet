package com.makar.utopia.client;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.CityZone;
import com.makar.utopia.boundary.MapDistrict;
import com.makar.utopia.boundary.Polygon;
import com.makar.utopia.network.MapNetwork;
import com.makar.utopia.shop.Shop;
import com.makar.utopia.shop.SosNetwork;
import com.makar.utopia.shop.DocRules;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** The terrain texture and all overlays share one world X/Z to display transform. */
final class TabletMapView implements AutoCloseable {
    static final int WIDTH = 384;
    private static final int MAP_LEFT = 0;
    private static final int MAP_RIGHT = WIDTH;
    private static final int MAP_TOP = 24;
    private static final double LIVE_MIN_SCALE = 0.85;
    private static final double MAX_SCALE = 8;
    private static final double MAX_CENTER = Polygon.MAX_COORDINATE + TabletTerrain.SIZE;
    private static final ResourceLocation LESETSK_TEXTURE = new ResourceLocation(Utopia.MOD_ID, "textures/map/lesetsk.png");
    private static final int LESETSK_MIN_X = -688;
    private static final int LESETSK_MIN_Z = -576;
    private static final int LESETSK_MAX_X = 480;
    private static final int LESETSK_MAX_Z = 416;
    private static final int RECENTER_LEFT = 282;
    private static final int RECENTER_RIGHT = 352;
    private static final int BACKGROUND = 0xff101b20;
    private static final int UNLOADED = 0xff292c30;
    private static final int ZONE_FILL_ALPHA = 0x7a000000;
    private static final int HILL_LINE = 0xff70ed80;
    private static final int HILL_FILL = ZONE_FILL_ALPHA | 0x22b948;
    private static final int PORT_LINE = 0xfff4e6a5;
    private static final int PORT_FILL = ZONE_FILL_ALPHA | 0xffce24;
    private static final float ZONE_STROKE_WIDTH = 1;
    private static final int PERIMETER_LINE = 0xff781f21;
    private static final float PERIMETER_STROKE_WIDTH = 1.75f;
    private static final int MARKER_OUTLINE = 0xff152328;
    private static final int SHOP_PIN_SIZE = 5;

    private final TabletTerrain terrain;
    final MapMarkers markers=new MapMarkers();
    private record Contact(int x,int z,int color,String title,UUID player) {}
    private List<Contact> contacts=List.of();
    private Projection displayed;
    final PeoplePanel people=new PeoplePanel();
    final TabletTimePanel clock = new TabletTimePanel();
    final ContractPanel panel = new ContractPanel(-1);
    private final double[] intersections = new double[Polygon.MAX_VERTICES];
    private double scale = 2;
    private double centerX;
    private double centerZ;
    private boolean followPlayer = true;
    private UUID focusedCall;
    private boolean focusedPoint;

    TabletMapView(boolean useLesetsk) {
        terrain = useLesetsk ? null : new TabletTerrain();
    }

    record Frame(double centerX, double centerZ, double scale, Vec3 marker, Vec3 player, float yaw,
                 MapNetwork.Geometry geometry, CityZone zone, int portSeconds, int tishinaSeconds,
                 int pierSeconds, int factorySeconds, List<ShopPin> shops, ShopPin hoveredShop,
                 MapNetwork.Incident incident, boolean overIncident, long peopleRevision,long markerRevision,List<Contact> contacts,long terrainRevision, long contractsRevision,List<MapNetwork.SafePin> safes,
                 TabletTimePanel.View clock) { }

    private record ShopPin(Shop.Station station, int x, int y, int anchorX, int anchorY) { }

    private record Projection(double x, double z, float centerY, double scale) {
        float x(double worldX) { return WIDTH / 2f + (float) ((worldX - x) * scale); }
        float y(double worldZ) { return centerY + (float) ((worldZ - z) * scale); }
        double worldX(double x) { return this.x + (x - WIDTH / 2.0) / scale; }
        double worldZ(double y) { return z + (y - centerY) / scale; }
    }

    private record Label(int x, int y) { }
    private record StrokePoint(float x, float y) { }
    private record StrokeJoin(StrokePoint beforeLeft, StrokePoint beforeRight,
                              StrokePoint afterLeft, StrokePoint afterRight) { }

    static int height(TabletPrototypeModel.DisplaySurface display) {
        return Math.round(WIDTH * display.height() / display.width());
    }

    static boolean overMap(TabletDisplayProjection.Point point, int height) {
        return point != null && point.x() >= MAP_LEFT && point.x() < MAP_RIGHT
                && point.y() >= MAP_TOP && point.y() < height;
    }

    static boolean overRecenter(TabletDisplayProjection.Point point) {
        return point.x() >= RECENTER_LEFT && point.x() < RECENTER_RIGHT && point.y() >= 4 && point.y() < 20;
    }

    void pan(double x, double y, int height) {
        double oldX=centerX, oldZ=centerZ;
        setCenter(centerX - x / scale, centerZ - y / scale);
        clampToMap(height);
        if (centerX!=oldX || centerZ!=oldZ)
            TutorialClient.observe(com.makar.utopia.tutorial.TutorialRules.Step.PAN);
    }

    void zoom(TabletDisplayProjection.Point point, int height, double delta) {
        if (!Double.isFinite(delta) || delta == 0) return;
        double next = Math.max(minScale(height), Math.min(MAX_SCALE, scale * Math.pow(1.25, delta)));
        if (next == scale) return;
        float centerY = mapCenterY(height);
        Projection before = new Projection(centerX, centerZ, centerY, scale);
        double anchorX = before.worldX(point.x());
        double anchorZ = before.worldZ(point.y());
        double nextX = anchorX - (point.x() - WIDTH / 2.0) / next;
        double nextZ = anchorZ - (point.y() - centerY) / next;
        if (Math.abs(nextX) > MAX_CENTER || Math.abs(nextZ) > MAX_CENTER) return;
        setCenter(nextX, nextZ);
        scale = next;
        clampToMap(height);
        TutorialClient.observe(com.makar.utopia.tutorial.TutorialRules.Step.ZOOM);
    }

    void recenter() {
        focusedCall=null;
        followPlayer = true;
        TutorialClient.observe(com.makar.utopia.tutorial.TutorialRules.Step.RECENTER);
    }

    void focus(int x,int z) {
        setCenter(x,z);
        scale=1.5;
    }

    void focusSos(SosNetwork.Card card) {
        focus(card.x(),card.z());
        focusedCall=card.token();
        focusedPoint=card.exact();
        if (!focusedPoint) scale=1;
    }

    private void setCenter(double x, double z) {
        focusedCall=null;
        followPlayer = false;
        centerX = Math.max(-MAX_CENTER, Math.min(MAX_CENTER, x));
        centerZ = Math.max(-MAX_CENTER, Math.min(MAX_CENTER, z));
    }

    private static float mapCenterY(int height) {
        return (MAP_TOP + height) / 2f;
    }

    private double minScale(int height) {
        return terrain != null ? LIVE_MIN_SCALE : minLesetskScale(height);
    }

    private static double minLesetskScale(int height) {
        return Math.max((double) (MAP_RIGHT - MAP_LEFT) / (LESETSK_MAX_X - LESETSK_MIN_X),
                (double) (height - MAP_TOP) / (LESETSK_MAX_Z - LESETSK_MIN_Z));
    }

    private void clampToMap(int height) {
        if (terrain != null) return;
        scale = Math.max(scale, minLesetskScale(height));
        // Keep the projected viewport inside the image while zooming, panning and following the player.
        centerX = clampCenter(centerX, (MAP_RIGHT - MAP_LEFT) / (2 * scale), LESETSK_MIN_X, LESETSK_MAX_X);
        centerZ = clampCenter(centerZ, (height - MAP_TOP) / (2 * scale), LESETSK_MIN_Z, LESETSK_MAX_Z);
    }

    private static double clampCenter(double center, double halfView, int min, int max) {
        double midpoint = (min + max) / 2.0;
        double travel = Math.max(0, (max - min) / 2.0 - halfView);
        return Math.max(midpoint - travel, Math.min(midpoint + travel, center));
    }

    void markerMenu(TabletDisplayProjection.Point cursor,int height) {
        if (displayed==null) return;
        markers.menu((int)cursor.x(),(int)cursor.y(),(int)Math.floor(displayed.worldX(cursor.x())),
                (int)Math.floor(displayed.worldZ(cursor.y())),height);
    }

    void invalidatePlayer(UUID id) {
        if (contacts.stream().anyMatch(c->id.equals(c.player)))
            contacts=contacts.stream().filter(c->!id.equals(c.player)).toList();
        markers.invalidatePlayer(id);
    }

    void tick(ClientLevel level, LocalPlayer player) {
        clock.invalidate();
        if (player.tickCount%5==0 && panel.isMap() && !people.shown) {
            var next=new ArrayList<Contact>();
            for (var entity:level.entitiesForRendering()) {
                if (entity==player || !entity.isAlive() || entity.isInvisibleTo(player)
                        || Math.hypot(entity.getX()-player.getX(),entity.getZ()-player.getZ())>128) continue;
                if (entity instanceof net.minecraft.world.entity.player.Player other && !other.isSpectator()) {
                    if (PeoplePanel.nearby(other.getUUID()))
                        next.add(new Contact(other.getBlockX(),other.getBlockZ(),0xff8fc7ff,other.getGameProfile().getName(),other.getUUID()));
                } else if (entity instanceof net.minecraft.world.entity.LivingEntity
                        && !(entity instanceof com.makar.utopia.shop.ShopTrader)) {
                    var type=net.minecraftforge.registries.ForgeRegistries.ENTITY_TYPES.getKey(entity.getType());
                    if (type!=null && type.getNamespace().contains("npc") && entity.hasCustomName()
                            && "Художник".equals(entity.getCustomName().getString())) continue;
                    if (entity instanceof net.minecraft.world.entity.monster.Enemy
                            || type!=null && (type.getNamespace().contains("npc") || type.getPath().contains("npc")))
                        next.add(new Contact(entity.getBlockX(),entity.getBlockZ(),0xffff674e,"NPC",null));
                }
                if (next.size()>=96) break;
            }
            contacts=List.copyOf(next);
        }
        if (terrain != null) {
            terrain.tick(level, followPlayer ? player.getX() : centerX, followPlayer ? player.getZ() : centerZ);
        }
    }

    boolean clockVisible() {
        return panel.isMap() && !people.shown && !markers.open();
    }

    Frame frame(float partialTick, int height, TabletDisplayProjection.Point pointer) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) return null;
        var time = clockVisible() ? clock.view(minecraft.level) : null;
        if (time != null && clock.captures(pointer, height)) pointer = null;
        MapNetwork.Geometry geometry = TabletMapState.geometry();
        if (geometry != null && !geometry.dimension().equals(minecraft.level.dimension().location())) geometry = null;
        TabletMapState.Sample status = geometry == null ? null : TabletMapState.status(minecraft.level);
        Vec3 marker = player.getPosition(partialTick);
        if (focusedCall!=null && !SosPanel.hasMarker(focusedCall,focusedPoint)) {
            focusedCall=null;
            followPlayer=true;
        }
        if (followPlayer) {
            centerX = marker.x;
            centerZ = marker.z;
        }
        clampToMap(height);
        var waves = geometry == null ? null : TabletMapState.waves();
        var projection = new Projection(centerX, centerZ, mapCenterY(height), scale);
        var shops = geometry == null ? List.<ShopPin>of() : shopPins(projection, height);
        return new Frame(centerX, centerZ, scale, marker, player.position(), player.getViewYRot(partialTick), geometry,
                status == null ? CityZone.OUTSIDE : status.zone(),
                status == null || geometry.port() == null ? -1 : status.portSeconds(),
                status == null || !geometry.districts().containsKey(MapDistrict.TISHINA) ? -1 : status.tishinaSeconds(),
                waves == null ? -1 : waves.seconds(waves.timers().pierTicks()),
                waves == null ? -1 : waves.seconds(waves.timers().factoryTicks()),
                shops, hoveredShop(shops, pointer, height),
                geometry==null?null:TabletMapState.incident,
                TabletMapState.incident!=null && overMap(pointer,height)
                        && TabletMapState.incident.area().contains(projection.worldX(pointer.x()),projection.worldZ(pointer.y())),
                PeoplePanel.revision(),MapMarkers.revision(),contacts, terrain == null ? 0 : terrain.revision(),panel.frameKey(),TabletMapState.safePins(minecraft.level), time);
    }

    void render(GuiGraphics graphics, Frame frame, int height, int textureWidth, int textureHeight) {
        if (people.shown || !panel.isMap()) {
            RenderSystem.disableDepthTest();
            RenderSystem.disableCull();
            if (people.shown) people.render(graphics,height); else panel.tablet(graphics,height);
            return;
        }
        int bottom = height;
        Projection projection = new Projection(frame.centerX, frame.centerZ, mapCenterY(height), frame.scale);
        displayed=projection;
        markers.resetHits();
        float markerX = projection.x(frame.marker.x);
        float markerY = projection.y(frame.marker.z);
        String portTimer = formatTimer(frame.portSeconds);
        String tishinaTimer = formatTimer(frame.tishinaSeconds);
        String pierTimer = formatTimer(frame.pierSeconds);
        String factoryTimer = formatTimer(frame.factorySeconds);
        boolean portTimerOnMap = false;
        boolean tishinaTimerOnMap = false;
        graphics.fill(0, 0, WIDTH, height, BACKGROUND);
        if (terrain != null) graphics.fill(MAP_LEFT, MAP_TOP, MAP_RIGHT, bottom, UNLOADED);
        graphics.flush();

        int clipTop = Math.round((float) (height - MAP_TOP) * textureHeight / height);
        RenderSystem.enableScissor(0, 0, textureWidth, clipTop);
        RenderSystem.disableDepthTest();
        RenderSystem.disableCull();
        try {
            drawTerrain(projection);
            if (frame.geometry != null) drawBoundaries(frame.geometry, projection, bottom);
            if (markerX >= MAP_LEFT - 12 && markerX < MAP_RIGHT + 12 && markerY >= MAP_TOP - 12 && markerY < bottom + 12) {
                drawPlayer(frame.yaw, markerX, markerY);
            }
            if (frame.geometry != null) {
                drawZoneLabel(graphics, frame.geometry.hill(), Component.translatable("tablet.utopia.hill"),
                        null, HILL_LINE, projection, bottom, markerX, markerY, frame.shops);
                if (frame.geometry.port() != null) {
                    portTimerOnMap = drawTimedZoneLabel(graphics, frame.geometry.port(),
                            Component.translatable("tablet.utopia.port"), portTimer, PORT_LINE,
                            projection, bottom, markerX, markerY, frame.shops);
                }
                for (var entry : frame.geometry.districts().entrySet()) {
                    var district = entry.getKey();
                    if (frame.incident!=null && frame.incident.area().equals(entry.getValue())) continue;
                    Component name = Component.translatable("tablet.utopia.zone." + district.id());
                    String timer = switch (district) {
                        case TISHINA -> tishinaTimer;
                        case PIER -> pierTimer;
                        case FACTORY -> factoryTimer;
                        default -> null;
                    };
                    boolean timerOnMap = drawTimedZoneLabel(graphics, entry.getValue(), name, timer,
                            district.color(), projection, bottom, markerX, markerY, frame.shops);
                    if (district == MapDistrict.TISHINA) tishinaTimerOnMap = timerOnMap;
                }
                for (var friend:PeoplePanel.rows()) if (friend.visible()
                        && Math.hypot(friend.x()-frame.marker.x,friend.z()-frame.marker.z)<=128) {
                    int x=Math.round(projection.x(friend.x()+0.5)),y=Math.round(projection.y(friend.z()+0.5));
                    markers.playerHit(x,y,friend.x(),friend.z(),friend.name(),0xff57faca,friend.id());
                    graphics.fill(x-3,y-3,x+4,y+4,0xff0d2026);
                    graphics.fill(x-2,y-2,x+3,y+3,0xff57faca);
                    graphics.drawCenteredString(Minecraft.getInstance().font,friend.name(),x,y-14,0xff57faca);
                }
            }
            for (var contact:frame.contacts) {
                int x=Math.round(projection.x(contact.x+.5)),y=Math.round(projection.y(contact.z+.5));
                graphics.fill(x-2,y-2,x+3,y+3,0xff071214);
                graphics.fill(x-1,y-1,x+2,y+2,contact.color);
                if (contact.player==null) markers.hit(x,y,contact.x,contact.z,contact.title,contact.color,false);
                else markers.playerHit(x,y,contact.x,contact.z,contact.title,contact.color,contact.player);
            }
            graphics.flush();
        } finally {
            RenderSystem.disableScissor();
        }

        var reveals=new ArrayList<TabletDisplayTarget.Reveal>();
        var target=ContractPanel.tracked();
        var broadcast=ContractPanel.broadcast();
        if (frame.geometry!=null) {
            for (var shop:frame.shops) reveals.add(new TabletDisplayTarget.Reveal(shop.anchorX,shop.anchorY));
            if (frame.incident!=null) reveals.add(new TabletDisplayTarget.Reveal(projection.x(frame.incident.x()),projection.y(frame.incident.z())));
            if (target!=null && target.radius()>0) reveals.add(new TabletDisplayTarget.Reveal(projection.x(target.x()),projection.y(target.z())));
            if (broadcast!=null) reveals.add(new TabletDisplayTarget.Reveal(projection.x(broadcast.x()),projection.y(broadcast.z())));
        }
        for (var pin:MapMarkers.pins()) reveals.add(new TabletDisplayTarget.Reveal(projection.x(pin.x()+.5),projection.y(pin.z()+.5)));
        TabletDisplayTarget.fog(markerX,markerY,(float)frame.scale,height,reveals);
        RenderSystem.enableScissor(0,0,textureWidth,clipTop);
        try {
            if (frame.geometry!=null) {
                for (var shop:frame.shops) {
                    var pos=shop.station.position();
                    markers.hit(shop.x,shop.y,pos.getX(),pos.getZ(),Component.translatable(shop.station.titleKey()).getString(),
                            shopColor(shop.station),false);
                    drawShopPin(graphics,shop);
                }
                if (broadcast!=null) {
                    int bx=Math.round(projection.x(broadcast.x())), by=Math.round(projection.y(broadcast.z()));
                    markers.hit(bx,by-12,broadcast.x(),broadcast.z(),"Эфир",ContractPanel.color(broadcast),false);
                    graphics.drawCenteredString(Minecraft.getInstance().font,"◉ ЭФИР",bx,by-16,ContractPanel.color(broadcast));
                }
                if (target != null && target.radius() > 0) {
                    int x = Math.round(projection.x(target.x())), y = Math.round(projection.y(target.z()));
                    int r = Math.max(6,(int)Math.round(target.radius()*frame.scale));
                    int color = ContractPanel.color(target);
                    if (x<9 || x>WIDTH-9 || y<MAP_TOP+10 || y>height-56)
                        bearing(graphics,x,y,height,color,target.title(),target.x(),target.z());
                    markers.hit(x,y,target.x(),target.z(),target.title(),color,false);
                    if (x >= -r && x < WIDTH+r && y >= -r && y < bottom+r) {
                        if (pharmacyArea(target)) {
                            drawPharmacy(graphics,projection,bottom,color);
                        } else if ("pressure".equals(target.id()) && target.radius()==49) {
                            graphics.fill(x-r,y-r,x+r,y+r,(color & 0x00ffffff) | 0x22000000);
                            graphics.renderOutline(x-r,y-r,r*2,r*2,color);
                        } else {
                            for (int i=0;i<64;i++) {
                                int dx=(int)Math.round(r*Math.cos(i*Math.PI/32));
                                int dy=(int)Math.round(r*Math.sin(i*Math.PI/32));
                                graphics.fill(x+dx,y+dy,x+dx+2,y+dy+2,color);
                            }
                            graphics.drawCenteredString(Minecraft.getInstance().font,"◆",x,y-4,color);
                        }
                    }
                }
                if (frame.incident!=null) {
                    var i=frame.incident;
                    var font=Minecraft.getInstance().font;
                    int x=Math.round(projection.x(i.x())), y=Math.round(projection.y(i.z()))-25;
                    markers.hit(x,y+25,i.x(),i.z(),i.title(),0xffff9662,false);
                    int half=Math.max(font.width(i.title()),font.width(i.status()))/2+5;
                    if (frame.overIncident) {
                        x=WIDTH/2;
                        y=MAP_TOP+5;
                        half=Math.max(half,font.width(i.detail())/2+5);
                    }
                    if (x>=0 && x<WIDTH && y>=MAP_TOP-25 && y<bottom) {
                        x=Math.max(half,Math.min(WIDTH-half,x));
                        y=Math.max(MAP_TOP+3,Math.min(bottom-23,y));
                        markers.hit(x,y+9,i.x(),i.z(),i.title(),0xffff9662,false);
                        graphics.fill(x-half,y-3,x+half,y+(frame.overIncident?32:21),0xe0221816);
                        graphics.drawCenteredString(font,i.title(),x,y,0xffff9662);
                        graphics.drawCenteredString(font,i.status(),x,y+11,0xffffffff);
                        if (frame.overIncident) graphics.drawCenteredString(font,i.detail(),x,y+22,0xffffdab3);
                    }
                }
                for (var safe:frame.safes()) {
                    int x=Math.round(projection.x(safe.x()+.5)),y=Math.round(projection.y(safe.z()+.5));
                    String label=Component.translatable("tablet.utopia.safe_pin",safe.slot()).getString();
                    int color=0xffefcf85;
                    if(x<9 || x>WIDTH-9 || y<MAP_TOP+10 || y>height-56) {
                        bearing(graphics,x,y,height,color,label,safe.x(),safe.z());
                        continue;
                    }
                    var font=Minecraft.getInstance().font;
                    graphics.fill(x-5,y-5,x+6,y+6,MARKER_OUTLINE);
                    graphics.renderOutline(x-5,y-5,11,11,color);
                    graphics.drawCenteredString(font,Integer.toString(safe.slot()),x,y-4,color);
                    int hw=font.width(label)/2+4;
                    graphics.fill(x-hw,y-18,x+hw,y-6,0xda071116);
                    graphics.drawCenteredString(font,label,x,y-16,color);
                    markers.hit(x,y,safe.x(),safe.z(),label,color,false);
                    markers.hit(x,y-12,safe.x(),safe.z(),label,color,false);
                }
                drawSos(graphics,projection,bottom);
                if (frame.hoveredShop != null) drawShopName(graphics, frame.hoveredShop, bottom);
            }
            var face=Minecraft.getInstance().font;
            for (var pin:MapMarkers.pins()) {
                int x=Math.round(projection.x(pin.x()+.5)),y=Math.round(projection.y(pin.z()+.5));
                if (x<0 || x>WIDTH || y<MAP_TOP || y>bottom) continue;
                markers.hit(x,y,pin.x(),pin.z(),pin.title(),pin.color(),true);
                markers.hit(x,y-12,pin.x(),pin.z(),pin.title(),pin.color(),true);
                graphics.drawCenteredString(face,"◆",x,y-4,pin.color());
                String label=face.plainSubstrByWidth(pin.title(),110);
                int hw=face.width(label)/2+4;
                graphics.fill(x-hw,y-18,x+hw,y-6,0xda071116);
                graphics.drawCenteredString(face,label,x,y-16,pin.color());
            }
            graphics.flush();
        } finally { RenderSystem.disableScissor(); }
        graphics.fill(0,0,WIDTH,MAP_TOP,BACKGROUND);
        var font = Minecraft.getInstance().font;
        Component title = Component.translatable("tablet.utopia.map");
        graphics.drawString(font, title, 9, 8, 0xfff0f6f4);
        Component coordinates = Component.translatable("tablet.utopia.coordinates",
                coordinate(frame.player.x), coordinate(frame.player.y), coordinate(frame.player.z));
        int coordinatesColor = switch (frame.zone) {
            case HILL -> HILL_LINE;
            case PORT -> PORT_LINE;
            case TISHINA -> MapDistrict.TISHINA.color();
            case CAMP -> MapDistrict.CAMP.color();
            case RED -> MapDistrict.PIER.color();
            default -> 0xffd9e5e3;
        };
        graphics.drawCenteredString(font, coordinates, 184, 8, coordinatesColor);
        boolean showTishina = frame.zone == CityZone.TISHINA || portTimer == null;
        String headerTimer = showTishina ? tishinaTimer : portTimer;
        boolean headerTimerOnMap = showTishina ? tishinaTimerOnMap : portTimerOnMap;
        if (headerTimer != null && !headerTimerOnMap) {
            graphics.drawString(font, headerTimer, 17 + font.width(title), 8,
                    showTishina ? MapDistrict.TISHINA.color() : PORT_LINE);
        }
        graphics.fill(RECENTER_LEFT, 4, RECENTER_RIGHT, 20, 0xff2a454b);
        graphics.drawCenteredString(font, Component.translatable("tablet.utopia.recenter"),
                (RECENTER_LEFT + RECENTER_RIGHT) / 2, 8, 0xffe5f4f2);
        Component north = Component.translatable("tablet.utopia.north");
        graphics.drawString(font, north, WIDTH - 9 - font.width(north), 8, 0xffd9e5e3);
        if (PeoplePanel.loads>0) {
            graphics.fill(244,height-60,380,height-44,0xee17282c);
            graphics.drawCenteredString(font,"Бодян • груз "+PeoplePanel.loads+"/3",312,height-56,0xffffce7e);
        }
        graphics.fill(316,height-41,380,height-23,0xee1b424a);
        graphics.drawCenteredString(font,Component.translatable("people.utopia.title"),348,height-36,0xff9cf3dd);
        panel.tablet(graphics,height);
        if (frame.clock != null) TabletTimePanel.draw(graphics, height, frame.clock);
        markers.draw(graphics);
    }

    // Transient overlay only. No marker hit targets, pin menu, terrain reveals or saved coordinates.
    private static void drawSos(GuiGraphics g,Projection projection,int bottom) {
        var font=Minecraft.getInstance().font;
        for (var call:SosPanel.markers()) {
            if (!call.responding()) continue;
            double offset=call.exact()?0.5:0;
            int x=Math.round(projection.x(call.x()+offset));
            int y=Math.round(projection.y(call.z()+offset));
            int color=call.exact()?0xffff987c:0xfff3c784;
            if (!call.exact()) {
                int half=SosNetwork.CELL/2;
                int left=Math.round(projection.x(call.x()-half)),right=Math.round(projection.x(call.x()+half));
                int top=Math.round(projection.y(call.z()-half)),end=Math.round(projection.y(call.z()+half));
                if (right<0 || left>WIDTH || top>bottom || end<MAP_TOP) continue;
                g.fill(left,top,right,end,0x24ffb44c);
                g.renderOutline(left,top,right-left,end-top,color);
            }
            if (x<0 || x>WIDTH || y<MAP_TOP || y>bottom) continue;
            g.fill(x-6,y-6,x+7,y+7,MARKER_OUTLINE);
            if (call.exact()) {
                g.fill(x-4,y-1,x+5,y+2,color);
                g.fill(x-1,y-4,x+2,y+5,color);
            } else g.renderOutline(x-4,y-4,9,9,color);
            String label=font.plainSubstrByWidth(PeoplePanel.tr(call.exact()?"sos.map_point":"sos.map_area",call.name()),122);
            int half=font.width(label)/2+4;
            g.fill(x-half,y-21,x+half,y-8,0xee161b1f);
            g.drawCenteredString(font,label,x,y-19,color);
        }
    }

    private void bearing(GuiGraphics g,int x,int y,int height,int color,String title,int wx,int wz) {
        double cx=WIDTH/2.0, cy=(MAP_TOP+height-54)/2.0;
        double dx=x-cx,dz=y-cy;
        double k=Math.min((cx-11)/Math.max(1,Math.abs(dx)),(cy-MAP_TOP-11)/Math.max(1,Math.abs(dz)));
        int ax=(int)Math.round(cx+k*dx),ay=(int)Math.round(cy+k*dz);
        int sector=Math.floorMod((int)Math.round(Math.atan2(dz,dx)*4/Math.PI),8);
        String glyph=List.of("→","↘","↓","↙","←","↖","↑","↗").get(sector);
        g.fill(ax-8,ay-8,ax+9,ay+9,0xf0101a1e);
        g.renderOutline(ax-8,ay-8,17,17,color);
        g.drawCenteredString(Minecraft.getInstance().font,glyph,ax,ay-4,color);
        markers.hit(ax,ay,wx,wz,title,color,false);
    }

    private static List<ShopPin> shopPins(Projection projection, int bottom) {
        var pins = new ArrayList<ShopPin>(3);
        for (var station : Shop.Station.values()) {
            var pos = station.position();
            int x = Math.round(projection.x(pos.getX() + 0.5));
            int y = Math.round(projection.y(pos.getZ() + 0.5));
            if (x < MAP_LEFT || x >= MAP_RIGHT || y < MAP_TOP || y >= bottom) continue;
            int iconX = x;
            int iconY = y;
            // Keep the nearby Hill shops separately selectable at the overview scale.
            if (station == Shop.Station.MEDICAL && !pins.isEmpty()) {
                var hill = pins.get(0);
                int spacing = 2 * SHOP_PIN_SIZE + 2;
                if (Math.abs(x - hill.x) < spacing && Math.abs(y - hill.y) < spacing) {
                    int left = hill.x - spacing;
                    if (left >= MAP_LEFT + SHOP_PIN_SIZE) iconX = left;
                    else iconY = hill.y + (hill.y + spacing + SHOP_PIN_SIZE < bottom ? spacing : -spacing);
                }
            }
            pins.add(new ShopPin(station, iconX, iconY, x, y));
        }
        return List.copyOf(pins);
    }

    private static ShopPin hoveredShop(List<ShopPin> pins, TabletDisplayProjection.Point pointer, int height) {
        if (!overMap(pointer, height)) return null;
        for (var pin : pins) {
            if (Math.abs(pointer.x() - pin.x) <= SHOP_PIN_SIZE && Math.abs(pointer.y() - pin.y) <= SHOP_PIN_SIZE) return pin;
        }
        return null;
    }

    private static int shopColor(Shop.Station station) {
        return switch (station) {
            case HILL -> 0xffffd479;
            case MEDICAL -> 0xff92f6b6;
            case MARKET -> MapDistrict.BLACK_MARKET.color();
            case EDIK -> 0xff69c8ff;
        };
    }

    private static void drawShopPin(GuiGraphics graphics, ShopPin pin) {
        int color = shopColor(pin.station);
        int x = pin.x;
        int y = pin.y;
        if (x != pin.anchorX || y != pin.anchorY) {
            graphics.fill(Math.min(x, pin.anchorX), pin.anchorY, Math.max(x, pin.anchorX) + 1, pin.anchorY + 1, color);
            graphics.fill(x, Math.min(y, pin.anchorY), x + 1, Math.max(y, pin.anchorY) + 1, color);
        }
        graphics.fill(x - SHOP_PIN_SIZE, y - SHOP_PIN_SIZE, x + SHOP_PIN_SIZE + 1, y + SHOP_PIN_SIZE + 1, MARKER_OUTLINE);
        graphics.renderOutline(x - SHOP_PIN_SIZE, y - SHOP_PIN_SIZE, 2 * SHOP_PIN_SIZE + 1, 2 * SHOP_PIN_SIZE + 1, color);
        String symbol = switch (pin.station) {
            case MEDICAL -> "+";
            case EDIK -> "↑";
            default -> "$";
        };
        graphics.drawCenteredString(Minecraft.getInstance().font, symbol, x, y - 4, color);
    }

    private static void drawShopName(GuiGraphics graphics, ShopPin pin, int bottom) {
        var font = Minecraft.getInstance().font;
        var name = Component.translatable(pin.station.titleKey());
        int w = font.width(name) + 8;
        int x = Math.max(MAP_LEFT + 1, Math.min(MAP_RIGHT - w - 1, pin.x - w / 2));
        int h = font.lineHeight + 5;
        int y = pin.y + SHOP_PIN_SIZE + 2;
        if (y + h >= bottom) y = pin.y - SHOP_PIN_SIZE - h - 1;
        graphics.fill(x, y, x + w, y + h, MARKER_OUTLINE);
        graphics.drawString(font, name, x + 4, y + 3, shopColor(pin.station), false);
    }

    private void drawTerrain(Projection projection) {
        RenderSystem.disableBlend();
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        if (terrain == null) {
            RenderSystem.setShaderTexture(0, LESETSK_TEXTURE);
            drawTerrainQuad(projection, LESETSK_MIN_X, LESETSK_MIN_Z, LESETSK_MAX_X, LESETSK_MAX_Z);
        } else {
            int id = terrain.textureId();
            if (id < 0) return;
            RenderSystem.setShaderTexture(0, id);
            int minX = terrain.originX();
            int minZ = terrain.originZ();
            drawTerrainQuad(projection, minX, minZ, minX + TabletTerrain.SIZE, minZ + TabletTerrain.SIZE);
        }
    }

    private static void drawTerrainQuad(Projection projection, int minX, int minZ, int maxX, int maxZ) {
        float left = projection.x(minX);
        float top = projection.y(minZ);
        float right = projection.x(maxX);
        float bottom = projection.y(maxZ);
        BufferBuilder builder = Tesselator.getInstance().getBuilder();
        builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        builder.vertex(left, top, 0).uv(0, 0).endVertex();
        builder.vertex(left, bottom, 0).uv(0, 1).endVertex();
        builder.vertex(right, bottom, 0).uv(1, 1).endVertex();
        builder.vertex(right, top, 0).uv(1, 0).endVertex();
        BufferUploader.drawWithShader(builder.end());
    }

    private static boolean pharmacyArea(com.makar.utopia.shop.ContractNetwork.Card card) {
        return "pharmacy".equals(card.id()) && card.radius()>4;
    }

    private void drawPharmacy(GuiGraphics graphics,Projection projection,int bottom,int color) {
        graphics.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        var builder=Tesselator.getInstance().getBuilder();
        builder.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
        fillZone(builder,DocRules.AREA,projection,bottom,0x33ffd35d);
        var fill=builder.endOrDiscardIfEmpty();
        if (fill!=null) BufferUploader.drawWithShader(fill);
        builder.begin(VertexFormat.Mode.TRIANGLES,DefaultVertexFormat.POSITION_COLOR);
        outline(builder,DocRules.AREA,projection,1.8f,color);
        var edges=builder.endOrDiscardIfEmpty();
        if (edges!=null) BufferUploader.drawWithShader(edges);
    }

    private void drawBoundaries(MapNetwork.Geometry geometry, Projection projection, int bottom) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder builder = Tesselator.getInstance().getBuilder();
        builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        fillZone(builder, geometry.hill(), projection, bottom, HILL_FILL);
        if (geometry.port() != null) {
            fillZone(builder, geometry.port(), projection, bottom, PORT_FILL);
        }
        for (var entry : geometry.districts().entrySet()) {
            fillZone(builder, entry.getValue(), projection, bottom, zoneFill(entry.getKey().color()));
        }
        var incident=TabletMapState.incident;
        if (incident!=null) fillZone(builder,incident.area(),projection,bottom,0x88fa5224);
        BufferBuilder.RenderedBuffer fill = builder.endOrDiscardIfEmpty();
        if (fill != null) BufferUploader.drawWithShader(fill);

        builder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        outline(builder, geometry.hill(), projection, ZONE_STROKE_WIDTH, zoneTint(HILL_LINE));
        if (geometry.port() != null) {
            outline(builder, geometry.port(), projection, ZONE_STROKE_WIDTH, zoneTint(PORT_LINE));
        }
        for (var entry : geometry.districts().entrySet()) {
            outline(builder, entry.getValue(), projection, ZONE_STROKE_WIDTH, zoneTint(entry.getKey().color()));
        }
        if (incident!=null) outline(builder,incident.area(),projection,1.8f,0xffff732e);
        outline(builder, geometry.perimeter(), projection, PERIMETER_STROKE_WIDTH, PERIMETER_LINE);
        BufferUploader.drawWithShader(builder.end());
    }

    private static int zoneFill(int color) {
        return ZONE_FILL_ALPHA | (color & 0xffffff);
    }

    private static int zoneTint(int color) {
        int red = (3 * 245 + (color >> 16 & 255)) / 4;
        int green = (3 * 245 + (color >> 8 & 255)) / 4;
        int blue = (3 * 245 + (color & 255)) / 4;
        return 0xff000000 | red << 16 | green << 8 | blue;
    }

    private void fillZone(BufferBuilder builder, Polygon polygon, Projection projection, int bottom, int color) {
        for (int y = MAP_TOP; y < bottom; y++) {
            int count = polygon.scanline(projection.worldZ(y + 0.5), intersections);
            for (int i = 0; i < count; i += 2) {
                float left = Math.max(MAP_LEFT, projection.x(intersections[i]));
                float right = Math.min(MAP_RIGHT, projection.x(intersections[i + 1]));
                if (left >= right) continue;
                quad(builder, left, y, left, y + 1, right, y + 1, right, y, color);
            }
        }
    }

    private boolean drawZoneLabel(GuiGraphics graphics, Polygon polygon, Component name, String timer, int color,
                                  Projection projection, int bottom, float markerX, float markerY, List<ShopPin> shops) {
        Font font = Minecraft.getInstance().font;
        int width = timer == null ? font.width(name) : Math.max(font.width(name), font.width(timer));
        int labelHeight = font.lineHeight * (timer == null ? 1 : 2);
        Label label = findLabel(polygon, projection, bottom, width, labelHeight, markerX, markerY, shops);
        if (label == null) return false;
        markers.hit(label.x,label.y+4,(int)Math.floor(projection.worldX(label.x)),
                (int)Math.floor(projection.worldZ(label.y+4)),name.getString(),color,false);
        graphics.drawCenteredString(font, name, label.x, label.y, color);
        if (timer != null) graphics.drawCenteredString(font, timer, label.x, label.y + font.lineHeight, color);
        return true;
    }

    private boolean drawTimedZoneLabel(GuiGraphics graphics, Polygon polygon, Component name, String timer, int color,
                                       Projection projection, int bottom, float markerX, float markerY, List<ShopPin> shops) {
        if (drawZoneLabel(graphics, polygon, name, timer, color, projection, bottom, markerX, markerY, shops)) return timer != null;
        if (timer != null) drawZoneLabel(graphics, polygon, name, null, color, projection, bottom, markerX, markerY, shops);
        return false;
    }

    private static String formatTimer(int seconds) {
        return seconds < 0 ? null : String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private Label findLabel(Polygon polygon, Projection projection, int bottom, int width, int height,
                            float markerX, float markerY, List<ShopPin> shops) {
        Label best = null;
        float bestScore = Float.NEGATIVE_INFINITY;
        int halfWidth = (width + 1) / 2 + 2;
        for (int y = MAP_TOP + 2; y + height + 2 < bottom; y++) {
            int count = polygon.scanline(projection.worldZ(y + height / 2.0), intersections);
            for (int i = 0; i < count; i += 2) {
                float left = Math.max(MAP_LEFT, projection.x(intersections[i]));
                float right = Math.min(MAP_RIGHT, projection.x(intersections[i + 1]));
                int firstX = (int) Math.ceil(left) + halfWidth;
                int lastX = (int) Math.floor(right) - halfWidth;
                if (firstX > lastX) continue;
                float score = right - left - Math.abs(y + height / 2f - (projection.centerY - 23)) * 0.3f;
                if (score <= bestScore) continue;
                int x = (firstX + lastX) / 2;
                if (y < markerY + 13 && y + height > markerY - 13 && Math.abs(x - markerX) < halfWidth + 13) {
                    int beforeMarker = (int) Math.floor(markerX - halfWidth - 13);
                    int afterMarker = (int) Math.ceil(markerX + halfWidth + 13);
                    if (beforeMarker < firstX && afterMarker > lastX) continue;
                    x = beforeMarker >= firstX && (afterMarker > lastX || x - beforeMarker <= afterMarker - x)
                            ? beforeMarker : afterMarker;
                }
                if (!TabletTimePanel.overlapsWidget(x - halfWidth, y, x + halfWidth, y + height, bottom)
                        && !coveredByShop(shops, x, y, halfWidth, height)
                        && polygon.containsRectangle(projection.worldX(x - halfWidth), projection.worldZ(y - 1),
                        projection.worldX(x + halfWidth), projection.worldZ(y + height + 1))) {
                    best = new Label(x, y);
                    bestScore = score;
                }
            }
        }
        return best;
    }

    private static boolean coveredByShop(List<ShopPin> shops, int x, int y, int halfWidth, int height) {
        for (var shop : shops) {
            if (Math.abs(x - shop.x) <= halfWidth + SHOP_PIN_SIZE
                    && y <= shop.y + SHOP_PIN_SIZE && y + height >= shop.y - SHOP_PIN_SIZE) return true;
        }
        return false;
    }

    private static void outline(BufferBuilder builder, Polygon polygon, Projection projection, float width, int color) {
        var points = polygon.vertices();
        int count = points.size();
        double half = width / 2.0;
        StrokeJoin first = strokeJoin(builder, projection, points.get(count - 1), points.get(0), points.get(1), half, color);
        StrokeJoin previous = first;
        for (int i = 1; i < count; i++) {
            StrokeJoin join = strokeJoin(builder, projection, points.get(i - 1), points.get(i),
                    points.get((i + 1) % count), half, color);
            strokeEdge(builder, previous, join, color);
            previous = join;
        }
        strokeEdge(builder, previous, first, color);
    }

    private static StrokeJoin strokeJoin(BufferBuilder builder, Projection projection, Polygon.Point previous,
                                         Polygon.Point point, Polygon.Point next, double half, int color) {
        double dxBefore = point.x() - previous.x(), dzBefore = point.z() - previous.z();
        double dxAfter = next.x() - point.x(), dzAfter = next.z() - point.z();
        double beforeLength = Math.hypot(dxBefore, dzBefore), afterLength = Math.hypot(dxAfter, dzAfter);
        double nx = -dzBefore / beforeLength, ny = dxBefore / beforeLength;
        double nextNx = -dzAfter / afterLength, nextNy = dxAfter / afterLength;
        double turn = Math.atan2(nx * nextNy - ny * nextNx, nx * nextNx + ny * nextNy);
        double side = turn >= 0 ? 1 : -1;
        float x = projection.x(point.x()), y = projection.y(point.z());
        StrokePoint outerBefore = new StrokePoint(x - (float) (nx * half * side), y - (float) (ny * half * side));
        StrokePoint outerAfter = new StrokePoint(x - (float) (nextNx * half * side), y - (float) (nextNy * half * side));

        // The two edge strips share the inner intersection. Trim very short or acute joins before their strips cross.
        double cos = Math.cos(turn / 2), sin = Math.sin(turn / 2);
        double maxInset = 0.49 * Math.min(beforeLength, afterLength) * projection.scale;
        double innerDistance = side * Math.min(half / cos, maxInset / Math.abs(sin));
        StrokePoint inner = new StrokePoint(x + (float) ((nx * cos - ny * sin) * innerDistance),
                y + (float) ((nx * sin + ny * cos) * innerDistance));

        // Fan the outside arc from the shared inner point. Adjacent strips and the fan meet at their edges.
        int steps = (int) Math.ceil(Math.abs(turn) / (Math.PI / 8));
        StrokePoint last = outerBefore;
        for (int i = 1; i <= steps; i++) {
            double arc = turn * i / steps;
            double arcSin = Math.sin(arc), arcCos = Math.cos(arc);
            StrokePoint current = i == steps ? outerAfter :
                    new StrokePoint(x - (float) ((nx * arcCos - ny * arcSin) * half * side),
                            y - (float) ((nx * arcSin + ny * arcCos) * half * side));
            triangle(builder, inner, last, current, color);
            last = current;
        }
        return side > 0 ? new StrokeJoin(inner, outerBefore, inner, outerAfter)
                : new StrokeJoin(outerBefore, inner, outerAfter, inner);
    }

    private static void strokeEdge(BufferBuilder builder, StrokeJoin from, StrokeJoin to, int color) {
        triangle(builder, from.afterLeft, from.afterRight, to.beforeRight, color);
        triangle(builder, from.afterLeft, to.beforeRight, to.beforeLeft, color);
    }

    private static void triangle(BufferBuilder builder, StrokePoint a, StrokePoint b, StrokePoint c, int color) {
        vertex(builder, a.x, a.y, color);
        vertex(builder, b.x, b.y, color);
        vertex(builder, c.x, c.y, color);
    }

    private static void drawPlayer(float yaw, float x, float y) {
        RenderSystem.disableBlend();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder builder = Tesselator.getInstance().getBuilder();
        builder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        double radians = Math.toRadians(yaw);
        float dx = (float) -Math.sin(radians);
        float dy = (float) Math.cos(radians);
        marker(builder, x, y, dx, dy, 11, MARKER_OUTLINE);
        marker(builder, x, y, dx, dy, 8, 0xfff4fbff);
        BufferUploader.drawWithShader(builder.end());
    }

    private static void marker(BufferBuilder builder, float x, float y, float dx, float dy, float size, int color) {
        vertex(builder, x + dx * size, y + dy * size, color);
        vertex(builder, x - (dx + dy) * size * 0.62f, y - (dy - dx) * size * 0.62f, color);
        vertex(builder, x - (dx - dy) * size * 0.62f, y - (dy + dx) * size * 0.62f, color);
    }

    private static void quad(BufferBuilder builder, float ax, float ay, float bx, float by,
                             float cx, float cy, float dx, float dy, int color) {
        vertex(builder, ax, ay, color);
        vertex(builder, bx, by, color);
        vertex(builder, cx, cy, color);
        vertex(builder, dx, dy, color);
    }

    private static void vertex(BufferBuilder builder, float x, float y, int color) {
        builder.vertex(x, y, 0).color(color >> 16 & 0xff, color >> 8 & 0xff, color & 0xff, color >>> 24).endVertex();
    }

    private static String coordinate(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    @Override public void close() {
        if (terrain != null) terrain.close();
    }
}
