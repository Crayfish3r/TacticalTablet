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
    private static final int VERSION=4;
    static final String RECEIPT="safeTxn054";
    private static final long MAX_BYTES=32L*1024*1024;
    record Site(String dimension,BlockPos pos,Direction facing) { }
    record Safe(UUID id, UUID owner, UUID token, int legacySlot, Site site, boolean breached, long revision, List<ItemStack> items) {
        Safe { items=items.stream().map(ItemStack::copy).toList(); }
        boolean empty() { return items.stream().allMatch(ItemStack::isEmpty); }
        Safe place(UUID placer,Site at) { return new Safe(id,placer,null,0,at,false,revision+1,items); }
        Safe pack(UUID holder) { return new Safe(id,holder,UUID.randomUUID(),0,null,false,revision+1,items); }
        Safe lock(boolean open) { return new Safe(id,owner,null,0,site,open,revision+1,items); }
        Safe contents(List<ItemStack> next) { return new Safe(id,owner,null,0,site,breached,revision+1,next); }
    }
    static List<ItemStack> emptyItems() { return Collections.nCopies(SIZE,ItemStack.EMPTY); }
    private final Path file;
    private Map<UUID,Safe> current;
    // Unchanged rows are reused verbatim. Only the disk checkpoint still spans the entire store.
    private final Map<UUID,CompoundTag> rows=new LinkedHashMap<>();
    record Change(UUID id,Safe next,CompoundTag row) {}
    Change change(UUID id,Safe next)throws IOException {
        if(next==null)return new Change(id,null,null);
        if(!id.equals(next.id())||!current.containsKey(id)&&current.size()>=NamedOwnership.SAFE_LIMIT)
            throw new IOException("Safe capacity or identity mismatch");
        var row=encode(next);
        var single=new ListTag();single.add(row);
        var restored=decode(single,SIZE,VERSION).get(id);
        for(int i=0;i<SIZE;i++)
            if(!next.items().get(i).save(new CompoundTag()).equals(restored.items().get(i).save(new CompoundTag())))
                throw new IOException("Lossy safe item serialization");
        return new Change(id,next,row);
    }
    SafeStore(MinecraftServer server) throws IOException {
        file=server.getWorldPath(LevelResource.ROOT).resolve("data/utopia-safes054.dat");
        boolean named=PlayerWallet.jsonActive();
        if (!named&&Files.notExists(file)) { current=new HashMap<>(); checkpoint(); return; }
        if (Files.size(file)>MAX_BYTES) throw new IOException("Oversized safe store");
        var root=named?NbtIo.readCompressed(new java.io.ByteArrayInputStream(NamedStoreProjection.safesToRuntime(PlayerWallet.namedImage(Store.SAFES),PlayerWallet.identities()))):NbtIo.readCompressed(file.toFile());
        int version=root.getInt("version");
        if ((version!=1 && version!=2 && version!=VERSION) || !root.contains("next",Tag.TAG_LIST)) throw new IOException("Invalid safe store version");
        int savedSize=version==1?LEGACY_SIZE:SIZE;
        var selected=root.getList("next",Tag.TAG_COMPOUND);
        var next=decode(selected,savedSize,version);
        if(named&&(version!=VERSION||root.contains("token")))throw new IOException("Named stable safe image required");
        if (root.contains("token")) {
            if (!root.hasUUID("token") || !root.hasUUID("actor") || !root.contains("previous",Tag.TAG_LIST)
                    || root.contains("prior") && !root.hasUUID("prior")) throw new IOException("Invalid safe receipt");
            var priorRows=root.getList("previous",Tag.TAG_COMPOUND);
            var previous=decode(priorRows,savedSize,version);
            var journal=PlayerWallet.readWallet(server.getWorldPath(LevelResource.PLAYER_DATA_DIR),root.getUUID("actor")).getCompound("UtopiaContracts");
            UUID actual=receipt(journal), prior=root.hasUUID("prior")?root.getUUID("prior"):null;
            if (root.getUUID("token").equals(actual)) current=next;
            else if (Objects.equals(prior,actual)) { current=previous; selected=priorRows; }
            else throw new IOException("Unrelated safe transaction receipt; restore matching backups");
        } else {
            if (root.contains("previous") || root.contains("actor") || root.contains("prior")) throw new IOException("Incomplete safe receipt");
            current=next;
        }
        if(version!=VERSION) {
            Path backup=file.resolveSibling("utopia-safes054.before-v4.dat");
            if(Files.notExists(backup)) DurableFiles.archive(file,backup);
            if(Files.mismatch(file,backup)!=-1)throw new IOException("Safe migration backup mismatch");
        }
        if(version==VERSION){
            for(var entry:selected){
                var row=(CompoundTag)entry;
                rows.put(row.getUUID("id"),row);
            }
        }else for(var safe:current.values())rows.put(safe.id(),encode(safe));
        if(version!=VERSION || root.contains("token")) checkpoint();
    }
    Map<UUID,Safe> current() { return Collections.unmodifiableMap(current); }
    Safe get(UUID id){return current.get(id);}
    void samplePerformance() { Performance.Gauge.SAFE_LIMIT_BYTES.set(MAX_BYTES); }
    void prepare(UUID actor,CompoundTag journal,Change next) throws IOException {
        if(PlayerWallet.jsonActive())throw new IOException("Legacy safe prepare forbidden");
        long perfStarted = Performance.Time.SAFE_PREPARE.start();
        try {
            var root=record(next); var token=UUID.randomUUID();
            root.put("previous",snapshot(null)); root.putUUID("actor",actor); root.putUUID("token",token);
            UUID prior=receipt(journal); if(prior!=null) root.putUUID("prior",prior);
            write(root); journal.putUUID(RECEIPT,token);
        } finally { Performance.Time.SAFE_PREPARE.end(perfStarted); }
    }
    void committed(Change change) {
        if(change.next()==null){current.remove(change.id());rows.remove(change.id());}
        else {current.put(change.id(),change.next());rows.put(change.id(),change.row());}
    }
    void checkpoint() throws IOException {
        long perfCheckpoint = Performance.Time.SAFE_CHECKPOINT.start();
        boolean perfSuccess = false;
        try {
            write(record(null));
            perfSuccess = true;
        } finally {
            Performance.Time.SAFE_CHECKPOINT.end(perfCheckpoint);
            if (perfSuccess) Performance.Counter.SAFE_CHECKPOINT_SUCCESS.inc();
            else Performance.Counter.SAFE_CHECKPOINT_FAILED.inc();
        }
    }
    // Administrative test-only change, with no player inventory mutation.
    void replace(Change next) throws IOException {
        write(record(next)); committed(next);
    }
    private static UUID receipt(CompoundTag journal) throws IOException {
        if (journal.contains(RECEIPT) && !journal.hasUUID(RECEIPT)) throw new IOException("Malformed safe receipt");
        return journal.hasUUID(RECEIPT)?journal.getUUID(RECEIPT):null;
    }
    private ListTag snapshot(Change change) {
        var list=new ListTag();
        for(var row:rows.entrySet())if(change==null||!change.id().equals(row.getKey()))list.add(row.getValue());
        if(change!=null&&change.row()!=null)list.add(change.row());
        return list;
    }
    private CompoundTag record(Change next) {
        var tag=new CompoundTag(); tag.putInt("version",VERSION); tag.put("next",snapshot(next)); return tag;
    }
    byte[] namedCandidate(Change change)throws IOException {
        return NamedOwnership.safesFromLegacy(compress(record(change)),PlayerWallet.identities());
    }
    static byte[] stage02Checkpoint(Map<UUID,Safe> next)throws IOException {
        var list=new ListTag();
        for(var s:next.values())list.add(encode(s));
        var root=new CompoundTag();root.putInt("version",VERSION);root.put("next",list);
        if(!decode(list,SIZE,VERSION).keySet().equals(next.keySet()))throw new IOException("Safe identity mismatch");
        return compress(root);
    }
    private static byte[] compress(CompoundTag root)throws IOException {
        var bytes=new ByteArrayOutputStream();
        NbtIo.writeCompressed(root,bytes);
        if(bytes.size()>MAX_BYTES)throw new IOException("Safe store size limit");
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
    private static CompoundTag encode(Safe s) {
        long started=Performance.Time.SAFE_ENCODE.start();
        try {
            var tag=new CompoundTag(); tag.putUUID("owner",s.owner);
            tag.putUUID("id",s.id); tag.putLong("revision",s.revision); tag.putBoolean("breached",s.breached);
            if(s.site!=null) {
                tag.putString("dimension",s.site.dimension); tag.putLong("pos",s.site.pos.asLong());
                tag.putString("facing",s.site.facing.getName());
            }else{
                tag.putUUID("token",s.token);
                if(s.legacySlot!=0)tag.putInt("legacySlot",s.legacySlot);
            }
            var items=new ListTag(); for(var item:s.items) items.add(item.save(new CompoundTag()));
            tag.put("items",items);
            Performance.Counter.SAFE_RECORDS_ENCODED.inc();
            Performance.Counter.SAFE_SLOTS_ENCODED.add(s.items.size());
            return tag;
        } finally { Performance.Time.SAFE_ENCODE.end(started); }
    }
    private static Map<UUID,Safe> decode(ListTag list,int savedSize,int version) throws IOException {
        var map=new HashMap<UUID,Safe>(); var ids=new HashSet<UUID>(); var sites=new HashSet<String>();
        var legacyKeys=new HashSet<String>();
        if(list.size()>NamedOwnership.SAFE_LIMIT) throw new IOException("Too many safes");
        for(var element:list) {
            if(!(element instanceof CompoundTag tag) || !tag.hasUUID("owner") || !tag.hasUUID("id")
                    || !tag.contains("revision",Tag.TAG_LONG)
                    || !tag.contains("items",Tag.TAG_LIST)) throw new IOException("Invalid safe record");
            long revision=tag.getLong("revision");
            if(revision<0||revision==Long.MAX_VALUE)throw new IOException("Invalid safe revision");
            var owner=tag.getUUID("owner"); var id=tag.getUUID("id");
            int slot=0;
            if(version!=VERSION||tag.contains("legacySlot")){
                String field=version==VERSION?"legacySlot":"slot";
                slot=tag.getInt(field);
                if(!tag.contains(field,Tag.TAG_INT)||slot<1||slot>2||!legacyKeys.add(owner+"/"+slot))
                    throw new IOException("Invalid legacy safe slot");
            }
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
                var saved=stored.getCompound(i); var item=ItemStack.of(saved.copy());
                if(item.isEmpty() && saved.getByte("Count")>0 || !item.isEmpty() && item.getCount()>item.getMaxStackSize())
                    throw new IOException("Missing or invalid safe item");
                items.add(item);
            }
            while(items.size()<SIZE) items.add(ItemStack.EMPTY);
            UUID token=null;
            if(site==null){
                if(version!=VERSION){token=id;id=NamedOwnership.legacySafeId(token);}
                else if(tag.hasUUID("token"))token=tag.getUUID("token");
                if(token==null||!ids.add(token)||slot!=0&&!id.equals(NamedOwnership.legacySafeId(token)))
                    throw new IOException("Invalid safe token");
            }else if(tag.contains("token")||tag.contains("legacySlot"))throw new IOException("Installed safe with token");
            var safe=new Safe(id,owner,token,site==null?slot:0,site,tag.getBoolean("breached"),revision,items);
            if(site==null && !safe.empty() || !ids.add(id) || map.put(id,safe)!=null) throw new IOException("Duplicate/invalid safe");
        }
        return map;
    }
}
