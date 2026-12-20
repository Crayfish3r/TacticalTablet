package com.makar.utopia.shop;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import java.util.List;

/** Run with the real Forge test classpath. Codec boundary and invalid packet checks. */
public final class EconomySnapshotProbe {
    private static void roundTrip(EconomyNetwork.Brief brief,boolean valid) {
        var b=new FriendlyByteBuf(Unpooled.buffer());
        try {
            EconomyNetwork.encode(brief,b);
            var actual=EconomyNetwork.decode(b);
            if (!valid || !brief.equals(actual) || b.isReadable()) throw new AssertionError("Codec mismatch");
        } catch (IllegalArgumentException ex) { if (valid) throw ex; }
        finally { b.release(); }
    }
    private static EconomyNetwork.Row row(int shelf,int generic,int used,long now,long stamp) {
        return new EconomyNetwork.Row("HILL/tacz:ammo/tacz:9mm","9mm",30,shelf,generic,used,60,180,720,
                90,1,25,false,false,900,16,List.of(new EconomyNetwork.Point(stamp,850),new EconomyNetwork.Point(now,900)));
    }
    public static void main(String[] args) {
        long now=1_800_000_000_000L;
        var r=row(90,60,30,now,now-7_200_000L);
        roundTrip(new EconomyNetwork.Brief(0,1,now,now-86_400_000L,List.of(r)),true);
        roundTrip(new EconomyNetwork.Brief(0,1,now,now,List.of()),true);
        roundTrip(new EconomyNetwork.Brief(1,1,now,now,List.of(r)),false);
        roundTrip(new EconomyNetwork.Brief(0,0,now,now,List.of(r)),false);
        roundTrip(new EconomyNetwork.Brief(0,1,now,now,List.of(r,r)),false);
        roundTrip(new EconomyNetwork.Brief(0,1,now,now,List.of(row(90,60,31,now,now-7_200_000L))),false);
        roundTrip(new EconomyNetwork.Brief(0,1,now,now,List.of(row(90,60,30,now,now+1))),false);
        if (Boolean.getBoolean("utopia.marketLiveRows")) {
            for (var station:Shop.Station.values()) if (station!=Shop.Station.EDIK) {
                var live=Market.infoBrief(station,1);
                if (live==null || live.rows().stream().anyMatch(row->row.sku().contains("minecraft:gunpowder")))
                    throw new AssertionError("Invalid public rows");
                roundTrip(live,true);
            }
        }
        System.out.println("ECONOMY_SNAPSHOT_PROBE PASSED");
    }
}
