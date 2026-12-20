package com.makar.utopia.shop;

import com.google.gson.Gson;
import com.makar.utopia.persistence.DurableFiles;
import com.makar.utopia.persistence.player.NamedOwnership;
import com.makar.utopia.persistence.player.NamedStoreProjection;
import com.makar.utopia.persistence.player.TransactionCoordinator.Store;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static com.makar.utopia.shop.Antennas.*;

/** A single synchronous writer. The receipt is saved with the inventory and contract journal.
 * The next write folds the resolved operation into the base snapshot. */
final class AntennaStore {
    private static final Gson JSON=new Gson();
    private static final int LIMIT=4_000_000;
    private static final String RECEIPT="antennaTxn";
    private final Path file;
    private Snapshot current;

    record Snapshot(Map<UUID,Installation> live,Set<Site> legacyReturns) {
        Snapshot copy() { return new Snapshot(new HashMap<>(live),new HashSet<>(legacyReturns)); }

        void validate() throws IOException {
            var sites=new HashSet<Site>();
            for (var entry:live.entrySet()) {
                var a=entry.getValue();
                if (!a.id().equals(entry.getKey()) || !sites.add(a.site()) || a.owner()==null || a.attempt()==null
                        || a.phase()==null || a.expires()<=0 || ResourceLocation.tryParse(a.site().dimension())==null
                        || (a.phase()==Phase.IDLE ? !a.job().isEmpty() : !ContractBook.FIELD.contains(a.job()))
                        || a.phase()==Phase.SEARCHING && (a.ready()<=0 || a.until()<=0)
                        || FieldWork.EVENT.equals(a.job())!=(a.air()>0))
                    throw new IOException("Invalid antenna installation "+entry.getKey());
            }
            for (var site:legacyReturns) if (ResourceLocation.tryParse(site.dimension())==null)
                throw new IOException("Invalid legacy antenna location");
        }
    }

    private record Record(int version,Snapshot previous,Snapshot next,UUID player,UUID prior,UUID token) {}

    AntennaStore(MinecraftServer server) {
        file=server.getWorldPath(LevelResource.ROOT).resolve("data/utopia-antennas.json");
        try {
            boolean named=PlayerWallet.jsonActive();
            if (!named&&Files.notExists(file)) {
                current=new Snapshot(new HashMap<>(),new HashSet<>());
                checkpoint(current);
                return;
            }
            if (Files.size(file)>LIMIT) throw new IOException("Oversized antenna journal");
            String source=named?new String(NamedStoreProjection.antennasToRuntime(PlayerWallet.namedImage(Store.ANTENNAS),PlayerWallet.identities()),StandardCharsets.UTF_8):Files.readString(file);
            var record=JSON.fromJson(source,Record.class);
            if(named&&record.token()!=null)throw new IOException("Named stable antenna image required");
            if (record.version()!=1 || (record.previous()!=null)!=(record.token()!=null)
                    || (record.player()!=null)!=(record.token()!=null)
                    || record.token()==null && record.prior()!=null) throw new IOException("Invalid antenna operation");
            record.next().validate();
            current=record.next();
            if (record.token()!=null) {
                record.previous().validate();
                var wallet=PlayerWallet.readWallet(server.getWorldPath(LevelResource.PLAYER_DATA_DIR),record.player());
                UUID saved=receipt(wallet.getCompound("UtopiaContracts"));
                if (!record.token().equals(saved)) {
                    if (!Objects.equals(record.prior(),saved)) throw new IOException("Unrelated antenna transaction");
                    current=record.previous();
                }
                checkpoint(current);
            }
        } catch (IOException|RuntimeException ex) {
            throw new IllegalStateException("Cannot restore "+file,ex);
        }
    }

    private static UUID receipt(CompoundTag journal) throws IOException {
        if (!journal.contains(RECEIPT)) return null;
        if (!journal.hasUUID(RECEIPT)) throw new IOException("Malformed antenna receipt");
        return journal.getUUID(RECEIPT);
    }

    Snapshot current() { return current; }

    void prepare(UUID actor,CompoundTag journal,Snapshot next) throws IOException {
        if(PlayerWallet.jsonActive())throw new IOException("Legacy antenna prepare forbidden");
        UUID token=UUID.randomUUID();
        write(new Record(1,current,next,actor,receipt(journal),token));
        journal.putUUID(RECEIPT,token);
    }

    void committed(Snapshot next) { current=next; }

    void checkpoint(Snapshot next) throws IOException {
        write(new Record(1,null,next,null,null,null));
        current=next;
    }

    /** Stage 02: stable candidate only; do not checkpoint the live store here. */
    static byte[] stage02Checkpoint(Snapshot next) throws IOException {
        next.validate();
        byte[] bytes=JSON.toJson(new Record(1,null,next,null,null,null)).getBytes(StandardCharsets.UTF_8);
        if(bytes.length>LIMIT) throw new IOException("Antenna journal exceeds storage limit");
        return bytes;
    }

    private void write(Record record) throws IOException {
        try {
            record.next().validate();
            byte[] bytes=JSON.toJson(record).getBytes(StandardCharsets.UTF_8);
            if (bytes.length>LIMIT) throw new IOException("Antenna journal exceeds storage limit");
            if(PlayerWallet.jsonActive()){
                if(record.previous()!=null||record.player()!=null||record.prior()!=null||record.token()!=null)throw new IOException("Legacy prepared antenna write forbidden");
                PlayerWallet.namedCheckpoint(Store.ANTENNAS,NamedOwnership.antennasFromLegacy(bytes,PlayerWallet.identities()));
            }else DurableFiles.write(file,bytes);
        } catch (IOException|RuntimeException ex) {
            com.makar.utopia.Performance.saveError();
            throw ex;
        }
    }
}
