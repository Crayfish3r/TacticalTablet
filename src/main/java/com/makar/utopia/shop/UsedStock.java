package com.makar.utopia.shop;

import java.util.*;

/** Immutable lot values in the same prepared generation as goods, receipts and wallet token.
 * Quantity is a subset of the existing shelf/pending counts, never additional stock. */
final class UsedStock {
    static final int MAX_LOTS=128, MAX_BYTES=8192, MAX_ENCODED=320_000;
    static final int FIRST_ID=256, MAX_ID=FIRST_ID+MAX_LOTS;
    record Lot(String sku,int units,String nbt,long acceptedAt,boolean ready) {
        Lot {
            if (sku==null || sku.length()>512 || !sku.matches("(?:HILL|MEDICAL|MARKET)/[a-z0-9_:.\\-/]+/[a-z0-9_:.\\-/]*")
                    || units<1 || units>64 || nbt==null || nbt.isEmpty() || nbt.length()>((MAX_BYTES+2)/3)*4
                    || acceptedAt<=0 || acceptedAt>=Long.MAX_VALUE-86400000L)
                throw new IllegalArgumentException("Invalid secondary lot");
            byte[] data=Base64.getDecoder().decode(nbt);
            if (data.length==0 || data.length>MAX_BYTES || !Base64.getEncoder().encodeToString(data).equals(nbt))
                throw new IllegalArgumentException("Invalid secondary payload");
        }
        Lot release() { return ready?this:new Lot(sku,units,nbt,acceptedAt,true); }
    }
    private UsedStock() {}
    static long minimumPrice(long refund,int spread) {
        if (refund<0 || spread<1 || spread>50) throw new IllegalArgumentException("Invalid resale spread");
        int divisor=100-spread;
        return Math.max(1,Math.addExact(Math.multiplyExact(refund,100),divisor-1)/divisor);
    }
    static int bytes(Map<String,Lot> lots) { return lots.values().stream().mapToInt(l->l.nbt().length()).sum(); }
    static boolean room(Map<String,Lot> lots) { return lots.size()<MAX_LOTS && bytes(lots)<MAX_ENCODED; }
    static boolean fits(Map<String,Lot> lots,Lot lot) { return room(lots) && bytes(lots)+lot.nbt().length()<=MAX_ENCODED; }
    static boolean add(Map<String,Lot> lots,String id,Lot lot) {
        if (!fits(lots,lot) || lots.containsKey(id)) return false;
        lots.put(id,lot); return true;
    }
    static int units(Map<String,Lot> lots,String sku,boolean ready) {
        int n=0;
        for (var lot:lots.values()) if (lot.ready()==ready && lot.sku().equals(sku)) n=Math.addExact(n,lot.units());
        return n;
    }
    static int generic(int shelf,Map<String,Lot> lots,String sku) {
        int n=shelf-units(lots,sku,true);
        if (n<0) throw new IllegalStateException("Secondary stock exceeds shelf: "+sku);
        return n;
    }
    static void release(Map<String,Lot> lots,String sku) {
        lots.replaceAll((id,lot)->!lot.ready() && lot.sku().equals(sku)?lot.release():lot);
    }
    static Lot take(Map<String,Lot> lots,String id,String sku,int units) {
        var lot=lots.get(id);
        if (lot==null || !lot.ready() || !lot.sku().equals(sku) || lot.units()!=units) return null;
        lots.remove(id); return lot;
    }
    static void validate(Map<String,Lot> lots,Map<String,Integer> shelf,Map<String,Integer> pending) {
        if (lots==null || lots.size()>MAX_LOTS || bytes(lots)>MAX_ENCODED) throw new IllegalArgumentException("Secondary storage limit");
        var readyCounts=new HashMap<String,Integer>(); var pendingCounts=new HashMap<String,Integer>();
        for (var e:lots.entrySet()) {
            if (!UUID.fromString(e.getKey()).toString().equals(e.getKey()) || e.getValue()==null) throw new IllegalArgumentException("Invalid lot ID");
            var lot=e.getValue();
            (lot.ready()?readyCounts:pendingCounts).merge(lot.sku(),lot.units(),Math::addExact);
        }
        readyCounts.forEach((k,n)->{if(n>shelf.getOrDefault(k,0)) throw new IllegalArgumentException("Secondary shelf mismatch: "+k);});
        pendingCounts.forEach((k,n)->{if(n>pending.getOrDefault(k,0)) throw new IllegalArgumentException("Secondary receipt mismatch: "+k);});
    }
}
