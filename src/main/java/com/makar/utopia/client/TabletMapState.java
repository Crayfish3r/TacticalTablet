package com.makar.utopia.client;

import com.makar.utopia.boundary.CityZone;
import com.makar.utopia.network.MapNetwork;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;

/** Accessed only on the client thread. */
public final class TabletMapState {
    private static MapNetwork.Geometry geometry;
    private static Sample sample;
    static MapNetwork.Incident incident;
    private static MapNetwork.SafePins safePins;
    public static void setSafePins(MapNetwork.SafePins packet) { safePins=packet; }
    static java.util.List<MapNetwork.SafePin> safePins(ClientLevel level) {
        return safePins!=null && safePins.dimension().equals(level.dimension().location().toString())?safePins.pins():java.util.List.of();
    }

    public static void setIncident(MapNetwork.Incident packet) {
        incident=packet.area()==null?null:packet;
    }

    record Sample(ClientLevel level, MapNetwork.Status status, long receivedAt) {
        CityZone zone() { return status.zone(); }

        String countdown() {
            long seconds=(Math.max(0,status.remainingMillis()-(Util.getMillis()-receivedAt))+999)/1000;
            return "0"+seconds/60+":"+(seconds%60<10?"0":"")+seconds%60;
        }
    }

    static void renderProtection(net.minecraft.client.gui.GuiGraphics g) {
        var mc=Minecraft.getInstance();
        var current=status(mc.level);
        if (current==null || g.guiHeight()<40) return;
        var state=current.status();
        String label=switch (state.mode()) {
            case COMBAT -> "В БОЮ • "+current.countdown();
            case SAFE -> "ЗАЩИТА АКТИВНА";
            case TIMED -> "ЗАЩИТА • "+current.countdown();
            case PVP -> "PVP АКТИВНО";
        };
        int color=switch (state.mode()) {
            case COMBAT, PVP -> 0xffff7970;
            case SAFE -> 0xff99db9e;
            case TIMED -> 0xffffd477;
        };
        int width=mc.font.width(label)+16;
        if (width+16>g.guiWidth()) return;
        g.fill(8,8,8+width,23,0xe8151d19);
        g.renderOutline(8,8,width,15,0xff40504a);
        g.fill(8,8,10,23,color);
        g.drawString(mc.font,label,17,12,color,false);
    }

    private TabletMapState() { }

    public static void setGeometry(MapNetwork.Geometry next, MapNetwork.Status status) {
        geometry = next;
        incident = null;
        setStatus(status);
    }

    public static void setStatus(MapNetwork.Status status) {
        var level=Minecraft.getInstance().level;
        discardStale(level);
        sample = new Sample(level, status, Util.getMillis());
    }

    static MapNetwork.Geometry geometry() {
        return geometry;
    }

    static Sample status(ClientLevel level) {
        discardStale(level);
        return sample;
    }

    static void discardStale(ClientLevel level) {
        if (sample != null && sample.level != level) {
            sample=null;
            incident=null;
        }
    }

    static void clear() {
        geometry = null;
        sample = null;
        incident = null;
        safePins = null;
    }
}
