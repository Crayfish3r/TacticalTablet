package com.makar.utopia.shop;

import com.makar.utopia.boundary.Incidents;
import com.makar.utopia.crate.CrateDrops;
import com.makar.utopia.crate.PineCrate;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Map;
import java.util.UUID;

/** The denominator and slot order belong to the accepted report, never to the remaining blocks. */
final class StockBatch {
    enum State { VERIFYING, AVAILABLE, INTERRUPTED }
    private static final String ID="stockBatch", LABELS="stockLabels", SUPPLY="stockSupply";
    private StockBatch() {}

    static boolean legacyDone(CompoundTag run) {
        return !run.contains("batch") && run.getInt("step")>0;
    }

    static boolean needsMigration(CompoundTag run) {
        return !run.isEmpty() && !legacyDone(run) && !run.hasUUID(ID);
    }

    /** Same batch prerequisites as bind, without a receipt, random draw or world mutation. */
    static boolean available(ServerLevel level) {
        var index=CrateDrops.portPines(level);
        if (index==null) return false;
        if (index.values().stream().anyMatch(crate->!crate.delivery())) return true;
        var supply=Incidents.supply(level);
        return supply!=null && supply.boxes().stream().map(BlockPos::of)
                .anyMatch(pos->BodyanRules.port(pos.getX(),pos.getZ()));
    }
    static boolean bind(ServerLevel level,CompoundTag run,boolean migrating) {
        var index=CrateDrops.portPines(level);
        if (index==null) return false;
        long[] boxes;
        UUID batch=null;
        boolean shipment=false;
        boolean old=migrating && run.contains("batch");
        if (old) {
            // The old sorted list had no generation information. Only unmodified map
            // blocks are identifiable. Keep the original denominator and all earned bits.
            boxes=run.getLongArray("batch");
        } else {
            boxes=index.entrySet().stream().filter(e->!e.getValue().delivery())
                    .mapToLong(Map.Entry::getKey).sorted().toArray();
            if (boxes.length==0) {
                var supply=Incidents.supply(level);
                if (supply!=null) {
                    batch=supply.id();
                    shipment=true;
                    boxes=supply.boxes().stream().mapToLong(Long::longValue).filter(key->{
                        var pos=BlockPos.of(key);
                        return BodyanRules.port(pos.getX(),pos.getZ());
                    }).sorted().toArray();
                }
            }
            if (boxes.length==0 && !migrating) return false;
            run.putLongArray("batch",boxes);
            run.putInt("count",0);
        }
        run.putBoolean(SUPPLY,shipment);
        run.putString("stockDimension",level.dimension().location().toString());
        if (!shipment && !old) {
            long[] labels=new long[boxes.length*2];
            for (int i=0;i<boxes.length;i++) {
                UUID label=index.get(boxes[i]).id();
                labels[2*i]=label.getMostSignificantBits();
                labels[2*i+1]=label.getLeastSignificantBits();
            }
            run.putLongArray(LABELS,labels);
        }
        if (!shipment) {
            // Same map edition for everyone, stable across restarts. Replacements change the UUID.
            byte[] dimension=run.getString("stockDimension").getBytes(java.nio.charset.StandardCharsets.UTF_8);
            var bytes=java.nio.ByteBuffer.allocate(dimension.length+1+24*boxes.length).put(dimension).put((byte)0);
            var labels=run.getLongArray(LABELS);
            for (int i=0;i<boxes.length;i++)
                bytes.putLong(boxes[i]).putLong(old?0:labels[2*i]).putLong(old?0:labels[2*i+1]);
            batch=UUID.nameUUIDFromBytes(bytes.array());
        }
        run.putUUID(ID,batch);
        return true;
    }

    static BitSet seen(CompoundTag run) {
        var bits=BitSet.valueOf(run.getLongArray("seen"));
        int size=run.getLongArray("batch").length;
        if (bits.length()>size) bits.clear(size,bits.length());
        return bits;
    }

    private static boolean matches(CompoundTag run,int slot,PineCrate.Identity crate) {
        if (crate==null || crate.delivery()!=run.getBoolean(SUPPLY)) return false;
        if (crate.delivery()) return run.getUUID(ID).equals(crate.id());
        if (!run.contains(LABELS)) return PineCrate.ORIGINAL.equals(crate.id());
        var labels=run.getLongArray(LABELS);
        return labels.length>2*slot+1 && labels[2*slot]==crate.id().getMostSignificantBits()
                && labels[2*slot+1]==crate.id().getLeastSignificantBits();
    }

    private static boolean sameBatch(ServerLevel level,CompoundTag run) {
        if (!run.hasUUID(ID) || !level.dimension().location().toString().equals(run.getString("stockDimension"))) return false;
        if (!run.getBoolean(SUPPLY)) return true;
        var supply=Incidents.supply(level);
        return supply!=null && supply.id().equals(run.getUUID(ID));
    }

    static int slot(ServerLevel level,CompoundTag run,BlockPos pos) {
        if (!sameBatch(level,run)) return -1;
        int i=Arrays.binarySearch(run.getLongArray("batch"),pos.asLong());
        return i>=0 && matches(run,i,PineCrate.identity(level,pos)) ? i : -1;
    }

    static State state(ServerLevel level,CompoundTag run) {
        if (legacyDone(run)) return State.AVAILABLE;
        var index=CrateDrops.portPines(level);
        if (index==null || !run.hasUUID(ID)) return State.VERIFYING;
        var boxes=run.getLongArray("batch");
        if (boxes.length==0) return State.INTERRUPTED;
        var seen=seen(run);
        if (seen.cardinality()==boxes.length) return State.AVAILABLE;
        if (!sameBatch(level,run)) return State.INTERRUPTED;
        for (int i=0;i<boxes.length;i++) {
            if (!seen.get(i) && !matches(run,i,index.get(boxes[i]))) return State.INTERRUPTED;
        }
        return State.AVAILABLE;
    }
}
