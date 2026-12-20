package com.makar.utopia.shop;

import com.makar.utopia.Performance;

import com.makar.utopia.persistence.DurableFiles;
import com.makar.utopia.persistence.player.NamedOwnership;
import com.makar.utopia.persistence.player.NamedStoreProjection;
import com.makar.utopia.persistence.player.TransactionCoordinator.Store;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** One server-thread writer. The prepared snapshot is resolved by the actor's durable receipt. */
final class SafeStore {
    static final int SIZE=54;
    private static final int LEGACY_SIZE=9;
    private static final int VERSION=2;
    static final String RECEIPT="safeTxn054";
    private static final long MAX_BYTES=32L*1024*1024;
    record Key(UUID owner,int slot) { }
    record Site(String dimension,BlockPos pos,Direction facing) { }
    record Safe(Key key, UUID id, Site site, boolean breached, long revision, List<ItemStack> items) {
        Safe { items=items.stream().map(ItemStack::copy).toList(); }
        boolean empty() { return items.stream().allMatch(ItemStack::isEmpty); }
        Safe place(Site at) { return new Safe(key,id,at,false,revision+1,items); }
        Safe pack() { return new Safe(key,UUID.randomUUID(),null,false,revision+1,items); }
        Safe lock(boolean open) { return new Safe(key,id,site,open,revision+1,items); }
        Safe contents(List<ItemStack> next) { return new Safe(key,id,site,breached,revision+1,next); }
    }
    static List<ItemStack> emptyItems() { return Collections.nCopies(SIZE,ItemStack.EMPTY); }
    private final Path file;
    private Map<Key,Safe> current;
    SafeStore(MinecraftServer server) throws IOException {
        file=server.getWorldPath(LevelResource.ROOT).resolve("data/utopia-safes054.dat");
        boolean named=PlayerWallet.jsonActive();
        if (!named&&Files.notExists(file)) { current=Map.of(); checkpoint(); return; }
        if (Files.size(file)>MAX_BYTES) throw new IOException("Oversized safe store");
        var root=named?NbtIo.readCompressed(new java.io.ByteArrayInputStream(NamedStoreProjection.safesToRuntime(PlayerWallet.namedImage(Store.SAFES),PlayerWallet.identities()))):NbtIo.readCompressed(file.toFile());
        int version=root.getInt("version");
        if ((version!=1 && version!=VERSION) || !root.contains("next",Tag.TAG_LIST)) throw new IOException("Invalid safe store version");
        int savedSize=version==1?LEGACY_SIZE:SIZE;
        var next=decode(root.getList("next",Tag.TAG_COMPOUND),savedSize);
        if(named&&(version!=VERSION||root.contains("token")))throw new IOException("Named stable safe image required");
        if (root.contains("token")) {
            if (!root.hasUUID("token") || !root.hasUUID("actor") || !root.contains("previous",Tag.TAG_LIST)
                    || root.contains("prior") && !root.hasUUID("prior")) throw new IOException("Invalid safe receipt");
            var previous=decode(root.getList("previous",Tag.TAG_COMPOUND),savedSize);
            var journal=PlayerWallet.readWallet(server.getWorldPath(LevelResource.PLAYER_DATA_DIR),root.getUUID("actor")).getCompound("UtopiaContracts");
            UUID actual=receipt(journal), prior=root.hasUUID("prior")?root.getUUID("prior"):null;
            if (root.getUUID("token").equals(actual)) current=next;
            else if (Objects.equals(prior,actual)) current=previous;
            else throw new IOException("Unrelated safe transaction receipt; restore matching backups");
        } else {
            if (root.contains("previous") || root.contains("actor") || root.contains("prior")) throw new IOException("Incomplete safe receipt");
            current=next;
        }
        if(version==1) {
            Path backup=file.resolveSibling("utopia-safes054.before54.dat");
            if(Files.notExists(backup)) DurableFiles.archive(file,backup);
        }
        if(version==1 || root.contains("token")) checkpoint();
    }
    Map<Key,Safe> current() { return current; }
    void samplePerformance() { Performance.Gauge.SAFE_LIMIT_BYTES.set(MAX_BYTES); }
    void prepare(UUID actor,CompoundTag journal,Map<Key,Safe> next) throws IOException {
        if(PlayerWallet.jsonActive())throw new IOException("Legacy safe prepare forbidden");
        long perfStarted = Performance.Time.SAFE_PREPARE.start();
        try {
            var root=record(next); var token=UUID.randomUUID();
            root.put("previous",encode(current)); root.putUUID("actor",actor); root.putUUID("token",token);
            UUID prior=receipt(journal); if(prior!=null) root.putUUID("prior",prior);
            write(root); journal.putUUID(RECEIPT,token);
        } finally { Performance.Time.SAFE_PREPARE.end(perfStarted); }
    }
    void committed(Map<Key,Safe> next) { current=Map.copyOf(next); }
    void checkpoint() throws IOException {
        long perfCheckpoint = Performance.Time.SAFE_CHECKPOINT.start();
        boolean perfSuccess = false;
        try {
            write(record(current));
            perfSuccess = true;
        } finally {
            Performance.Time.SAFE_CHECKPOINT.end(perfCheckpoint);
            if (perfSuccess) Performance.Counter.SAFE_CHECKPOINT_SUCCESS.inc();
            else Performance.Counter.SAFE_CHECKPOINT_FAILED.inc();
        }
    }
    // Administrative test-only change, with no player inventory mutation.
    void replace(Map<Key,Safe> next) throws IOException {
        write(record(next)); current=Map.copyOf(next);
    }
    private static UUID receipt(CompoundTag journal) throws IOException {
        if (journal.contains(RECEIPT) && !journal.hasUUID(RECEIPT)) throw new IOException("Malformed safe receipt");
        return journal.hasUUID(RECEIPT)?journal.getUUID(RECEIPT):null;
    }
    private static CompoundTag record(Map<Key,Safe> next) {
        var tag=new CompoundTag(); tag.putInt("version",VERSION); tag.put("next",encode(next)); return tag;
    }
    /** Stage 02: stable candidate only, with the original v2 codec and validator. */
    static byte[] stage02Checkpoint(Map<Key,Safe> next) throws IOException {
        var root=record(next);
        var restored=decode(root.getList("next",Tag.TAG_COMPOUND),SIZE);
        if(!restored.keySet().equals(next.keySet())) throw new IOException("Safe key round-trip failed");
        for(var entry:next.entrySet()) {
            Safe before=entry.getValue(), after=restored.get(entry.getKey());
            for(int i=0;i<SIZE;i++) {
                if(!before.items().get(i).save(new CompoundTag()).equals(after.items().get(i).save(new CompoundTag())))
                    throw new IOException("Lossy safe item serialization");
            }
        }
        var bytes=new ByteArrayOutputStream();
        NbtIo.writeCompressed(root,bytes);
        if(bytes.size()>MAX_BYTES) throw new IOException("Safe store size limit");
        return bytes.toByteArray();
    }

    private void write(CompoundTag root) throws IOException {
        var bytes=new ByteArrayOutputStream();
        long perfCompress = Performance.Time.SAFE_COMPRESS.start();
        try { NbtIo.writeCompressed(root,bytes); }
        finally { Performance.Time.SAFE_COMPRESS.end(perfCompress); }
        Performance.Gauge.SAFE_PREPARED_BYTES.set(bytes.size());
        Performance.Gauge.SAFE_LIMIT_BYTES.set(MAX_BYTES);
        if(bytes.size()>MAX_BYTES) throw new IOException("Safe store size limit");
        if(PlayerWallet.jsonActive()){
            PlayerWallet.namedCheckpoint(Store.SAFES,NamedOwnership.safesFromLegacy(bytes.toByteArray(),PlayerWallet.identities()));return;
        }
        long perfPublish = Performance.Time.SAFE_PUBLISH.start();
        try {
            DurableFiles.write(file,bytes.toByteArray());
            Performance.Gauge.SAFE_PUBLISHED_BYTES.set(bytes.size());
        } finally { Performance.Time.SAFE_PUBLISH.end(perfPublish); }
    }
    private static ListTag encode(Map<Key,Safe> safes) {
        long perfStarted = Performance.Time.SAFE_ENCODE.start();
        try {
            var list=new ListTag();
            long perfSlots = 0;
            for (var s:safes.values()) {
                if (Performance.enabled()) perfSlots += s.items.size();
                var tag=new CompoundTag(); tag.putUUID("owner",s.key.owner); tag.putInt("slot",s.key.slot);
                tag.putUUID("id",s.id); tag.putLong("revision",s.revision); tag.putBoolean("breached",s.breached);
                if(s.site!=null) {
                    tag.putString("dimension",s.site.dimension); tag.putLong("pos",s.site.pos.asLong());
                    tag.putString("facing",s.site.facing.getName());
                }
                var items=new ListTag(); for(var item:s.items) items.add(item.save(new CompoundTag()));
                tag.put("items",items); list.add(tag);
            }
            Performance.Counter.SAFE_RECORDS_ENCODED.add(safes.size());
            Performance.Counter.SAFE_SLOTS_ENCODED.add(perfSlots);
            return list;
        } finally { Performance.Time.SAFE_ENCODE.end(perfStarted); }
    }
    private static Map<Key,Safe> decode(ListTag list,int savedSize) throws IOException {
        var map=new HashMap<Key,Safe>(); var ids=new HashSet<UUID>(); var sites=new HashSet<String>();
        if(list.size()>10000) throw new IOException("Too many safes");
        for(var element:list) {
            if(!(element instanceof CompoundTag tag) || !tag.hasUUID("owner") || !tag.hasUUID("id")
                    || !tag.contains("slot",Tag.TAG_INT) || !tag.contains("revision",Tag.TAG_LONG)
                    || !tag.contains("items",Tag.TAG_LIST)) throw new IOException("Invalid safe record");
            int slot=tag.getInt("slot"); long revision=tag.getLong("revision");
            if(slot<1 || slot>2 || revision<0 || revision==Long.MAX_VALUE) throw new IOException("Invalid safe slot/revision");
            var key=new Key(tag.getUUID("owner"),slot); var id=tag.getUUID("id");
            Site site=null;
            if(tag.contains("dimension")) {
                String dimension=tag.getString("dimension"); var facing=Direction.byName(tag.getString("facing"));
                if(ResourceLocation.tryParse(dimension)==null || facing==null || !facing.getAxis().isHorizontal()
                        || !tag.contains("pos",Tag.TAG_LONG)) throw new IOException("Invalid safe location");
                long pos=tag.getLong("pos"); site=new Site(dimension,BlockPos.of(pos),facing);
                if(!sites.add(dimension+"/"+pos)) throw new IOException("Duplicate safe location");
            } else if(tag.contains("pos") || tag.contains("facing") || tag.getBoolean("breached")) throw new IOException("Invalid packed safe");
            var stored=tag.getList("items",Tag.TAG_COMPOUND); if(stored.size()!=savedSize) throw new IOException("Invalid safe inventory");
            var items=new ArrayList<ItemStack>(SIZE);
            for(int i=0;i<savedSize;i++) {
                var saved=stored.getCompound(i); var item=ItemStack.of(saved);
                if(item.isEmpty() && saved.getByte("Count")>0 || !item.isEmpty() && item.getCount()>item.getMaxStackSize())
                    throw new IOException("Missing or invalid safe item");
                items.add(item);
            }
            while(items.size()<SIZE) items.add(ItemStack.EMPTY);
            var safe=new Safe(key,id,site,tag.getBoolean("breached"),revision,items);
            if(site==null && !safe.empty() || !ids.add(id) || map.put(key,safe)!=null) throw new IOException("Duplicate/invalid safe");
        }
        for(var key:map.keySet()) if(key.slot==2 && !map.containsKey(new Key(key.owner,1))) throw new IOException("Missing first safe");
        return Map.copyOf(map);
    }
}
