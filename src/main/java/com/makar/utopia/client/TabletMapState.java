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
    private static WaveSample waves;
    static MapNetwork.Incident incident;
    private static MapNetwork.SafePins safePins;
    public static void setSafePins(MapNetwork.SafePins packet) { safePins=packet; }
    static java.util.List<MapNetwork.SafePin> safePins(ClientLevel level) {
        return safePins!=null && safePins.dimension().equals(level.dimension().location().toString())?safePins.pins():java.util.List.of();
    }

    public static void setIncident(MapNetwork.Incident packet) {
        incident=packet.area()==null?null:packet;
    }

    record WaveSample(MapNetwork.WaveTimers timers, long receivedAt) {
        int seconds(int ticks) {
            long millis = ticks * 50L - (Util.getMillis() - receivedAt);
            return ticks < 0 ? -1 : (int) ((Math.max(0, millis) + 999) / 1000);
        }
    }

    record Sample(ClientLevel level, MapNetwork.Status status, long receivedAt) {
        CityZone zone() { return status.zone(); }

        int portSeconds() {
            return seconds(CityZone.PORT, status.portRemainingMillis());
        }

        int tishinaSeconds() {
            return seconds(CityZone.TISHINA, status.tishinaRemainingMillis());
        }

        private int seconds(CityZone timedZone, int remainingMillis) {
            long elapsed = status.zone() == timedZone ? Util.getMillis() - receivedAt : 0;
            return (int) ((Math.max(0, remainingMillis - elapsed) + 999) / 1000);
        }
    }

    private TabletMapState() { }

    public static void setGeometry(MapNetwork.Geometry next, MapNetwork.Status status) {
        geometry = next;
        incident = null;
        setStatus(status);
    }

    public static void setStatus(MapNetwork.Status status) {
        sample = new Sample(Minecraft.getInstance().level, status, Util.getMillis());
    }

    public static void setWaves(MapNetwork.WaveTimers timers) {
        waves = new WaveSample(timers, Util.getMillis());
    }

    static WaveSample waves() {
        return waves;
    }

    static MapNetwork.Geometry geometry() {
        return geometry;
    }

    static Sample status(ClientLevel level) {
        discardStale(level);
        return sample;
    }

    static void discardStale(ClientLevel level) {
        if (sample != null && sample.level != level) sample = null;
    }

    static void clear() {
        geometry = null;
        sample = null;
        waves = null;
        incident = null;
        safePins = null;
    }
}
