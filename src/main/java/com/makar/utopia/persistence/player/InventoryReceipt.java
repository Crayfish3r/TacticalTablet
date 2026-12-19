package com.makar.utopia.persistence.player;

import java.io.*;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

/** Technical evidence only, not a player identity or a second inventory store. */
public final class InventoryReceipt {
    public static final String KEY="UtopiaProfileTxn";
    private InventoryReceipt() {}
    public static TypedNbt.Tag compressed(byte[] bytes) throws IOException {
        if(bytes==null||bytes.length>TypedNbt.MAX_BYTES) throw new IOException("Compressed NBT size limit");
        try(var in=new GZIPInputStream(new ByteArrayInputStream(bytes))) {
            byte[] raw=in.readNBytes(TypedNbt.MAX_BYTES+1);
            if(raw.length>TypedNbt.MAX_BYTES) throw new IOException("Decompressed NBT size limit");
            return TypedNbt.read(raw);
        }
    }
    public static UUID read(byte[] image,UUID vanillaId) throws IOException {
        var root=compressed(image);
        if(!vanillaId.equals(TypedNbt.uuid(TypedNbt.get(root,"UUID")))) throw new IOException("Vanilla UUID mismatch");
        var inv=TypedNbt.get(root,"Inventory");
        if(inv==null||inv.type()!=9) throw new IOException("Missing vanilla inventory");
        var seq=(TypedNbt.Sequence)inv.value();
        if(!seq.elements().isEmpty()&&seq.elementType()!=10) throw new IOException("Invalid vanilla inventory list");
        var forge=TypedNbt.get(root,"ForgeData"); if(forge==null) return null;
        var persisted=TypedNbt.get(forge,"PlayerPersisted"); if(persisted==null) return null;
        var tag=TypedNbt.get(persisted,KEY); if(tag==null) return null;
        UUID receipt=TypedNbt.uuid(tag);
        if(receipt.equals(new UUID(0,0))) throw new IOException("Zero inventory receipt");
        return receipt;
    }
}
