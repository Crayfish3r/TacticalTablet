package com.makar.utopia.shop;

import com.makar.utopia.Performance;
import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.makar.utopia.Utopia;
import com.makar.utopia.persistence.DurableFiles;
import com.makar.utopia.persistence.player.NamedOwnership;
import com.makar.utopia.persistence.player.NamedStoreProjection;
import com.makar.utopia.persistence.player.TransactionCoordinator.Store;
import net.minecraft.resources.ResourceLocation;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

import static com.makar.utopia.shop.Market.*;

/**
 * The digest selects one generation, even if a crash interrupts replacement of the two copies.
 * Both copies include the prepared transaction. Playerdata is the commit point for a trade.
 */
final class MarketStore {
    private static final Gson JSON = new Gson();
    private static final int LIMIT = 2_000_000;
    private final Path file, backup, head, players;
    private final Map<UUID,UUID> tokens = new HashMap<>();
    private byte[] unmirrored;
    private boolean migrate;

    MarketStore(Path data, Path players) {
        this.players = players;
        file = data.resolve("utopia-market.json");
        backup = data.resolve("utopia-market.json.bak");
        head = data.resolve("utopia-market.sha256");
    }

    private static String digest(byte[] bytes) {
        long perfStarted = Performance.Time.MARKET_HASH.start();
        try {
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            } catch (NoSuchAlgorithmException ex) {
                throw new IllegalStateException(ex);
            }
        } finally { Performance.Time.MARKET_HASH.end(perfStarted); }
    }

    private static byte[] read(Path path) throws IOException {
        if (Files.size(path) > LIMIT) throw new IOException("Oversized " + path);
        return Files.readAllBytes(path);
    }

    private static boolean matches(Path path, String hash) throws IOException {
        return !Files.notExists(path) && Files.size(path) <= LIMIT && digest(read(path)).equals(hash);
    }

    Ledger load() throws IOException {
        boolean named=PlayerWallet.jsonActive();
        boolean legacy = !named&&Files.notExists(head);
        boolean repair = false;
        byte[] bytes;
        if(named){
            // Recovery of both WAL kinds must precede load. No legacy fallback or bootstrap.
            bytes=NamedStoreProjection.marketToRuntime(PlayerWallet.namedImage(Store.MARKET),PlayerWallet.identities());
        }else if (legacy) {
            if (!Files.notExists(backup)) throw new IOException("Missing market digest, cannot establish latest generation");
            if (Files.notExists(file)) {
                if (!Files.notExists(file.getParent())) {
                    try (var files = Files.newDirectoryStream(file.getParent(),"utopia-market*")) {
                        if (files.iterator().hasNext()) throw new IOException("Missing market with existing market files");
                    }
                }
                if (!PlayerWallet.savedTokens(players).isEmpty())
                    throw new IOException("Missing market for existing player transactions");
                return null;
            }
            bytes = read(file);
        } else {
            if (Files.size(head) != 64) throw new IOException("Invalid market digest");
            String hash = Files.readString(head);
            repair = !matches(file,hash);
            if (repair && !matches(backup,hash)) throw new IOException("No matching market generation");
            bytes = read(repair ? backup : file);
        }

        JsonObject root;
        try (var reader = new JsonReader(new StringReader(StandardCharsets.UTF_8.newDecoder()
                .decode(java.nio.ByteBuffer.wrap(bytes)).toString()))) {
            root = parse(reader,0).getAsJsonObject();
            require(reader.peek()==JsonToken.END_DOCUMENT);
        }
        var markers = root.remove("walletTokens");
        // A pre-upgrade file can already have a digest if no ledger changes were needed.
        if (legacy) require(markers == null);
        migrate = markers == null;
        if (migrate && !repair) {
            tokens.putAll(PlayerWallet.savedTokens(players));
        } else if (markers != null) {
            for (var entry : markers.getAsJsonObject().entrySet()) {
                var player = UUID.fromString(entry.getKey());
                String value = entry.getValue().getAsString();
                require(player.toString().equals(entry.getKey()) && !tokens.containsKey(player)
                        && (value.isEmpty() || UUID.fromString(value).toString().equals(value)));
                tokens.put(player, value.isEmpty() ? null : UUID.fromString(value));
            }
        }
        // Old generations only contain quantities. They cannot reconstruct sold item state.
        var nextRaw=root.getAsJsonObject("next");
        var previousRaw=root.getAsJsonObject("previous");
        boolean secondaryMigration=nextRaw!=null && !nextRaw.has("used");
        if (previousRaw!=null) require(previousRaw.has("used")!=secondaryMigration);
        if (secondaryMigration) {
            nextRaw.add("used",new JsonObject());
            if (previousRaw!=null) previousRaw.add("used",new JsonObject());
        }
        var record = JSON.fromJson(root,Prepared.class);
        boolean trade = record.player()!=null;
        require(trade == (record.token()!=null) && trade == (record.previous()!=null));
        // Only the exact named clean-start checkpoint may have no catalogue yet.
        // Market.start creates the normal opening stock from the live configured catalogue.
        if(named&&!trade&&!migrate&&!secondaryMigration&&tokens.isEmpty()
                &&new Ledger(Map.of(),Map.of(com.makar.utopia.persistence.player.FreshNamedWorld.BOOTSTRAP_KEY,1L),0).equals(record.next())
                &&JSON.toJsonTree(record).equals(root))return null;
        validate(record.next(),root.getAsJsonObject("next"));
        if (trade) validate(record.previous(),root.getAsJsonObject("previous"));
        // Reject coercions, unexpected fields and missing primitives which Gson silently defaults.
        require(JSON.toJsonTree(record).equals(root));
        Ledger result = record.next();
        if(named){require(!trade&&!migrate&&!secondaryMigration);return result;}
        if (trade) {
            UUID id = record.player();
            var data = PlayerWallet.readWallet(players,id);
            UUID actual = data.hasUUID(PlayerWallet.TX) ? data.getUUID(PlayerWallet.TX) : null;
            if (markers!=null && (!tokens.containsKey(id)
                    || !record.token().equals(actual) && !Objects.equals(tokens.get(id),actual)))
                throw new IOException("Unrelated transaction in playerdata for "+id);
            result = record.recover(data);
            if (actual==null) tokens.remove(id);
            else tokens.put(id,actual);
        }
        if (repair) {
            if (!PlayerWallet.savedTokens(players).equals(tokens))
                throw new IOException("Backup disagrees with player transaction markers");
            if (!Files.notExists(file)) {
                Path rejected = file.resolveSibling("utopia-market.rejected-"+UUID.randomUUID()+".json");
                DurableFiles.archive(file,rejected);
            }
            DurableFiles.write(file,bytes);
            Utopia.LOGGER.warn("Restored verified market generation from {}",backup);
        }
        if (legacy) {
            archive("before-052",bytes);
            if (!result.goods().containsKey("MARKET/utopia:trainer_token/")) archive("before-050",bytes);
            archive("before-048",bytes);
            // Establish the old generation first, so an interrupted migration always has a source.
            DurableFiles.write(head,digest(bytes).getBytes(StandardCharsets.US_ASCII));
        }
        if (!matches(backup,digest(bytes))) DurableFiles.write(backup,bytes);
        if (secondaryMigration) { archive("before-secondary03",bytes); migrate=true; }
        return result;
    }

    boolean needsMigration() { return migrate; }

    /** Archive only the resolved checkpoint. Never rewrite the two sides of a prepared trade. */
    void archiveBeforePolish(Ledger resolved) throws IOException {
        archiveResolved(resolved,"polish01");
    }

    void archiveBeforeExpansion(Ledger resolved) throws IOException {
        archiveResolved(resolved,"catalog04");
    }

    void archiveBeforeEconomy(Ledger resolved) throws IOException {
        archiveResolved(resolved,"economy-overhaul");
    }

    Path archiveBeforeWipe(Ledger resolved) throws IOException {
        if (!PlayerWallet.jsonActive()) {
            require(unmirrored==null && Files.size(head)==64);
            String expected=Files.readString(head,StandardCharsets.US_ASCII);
            require(matches(file,expected) && matches(backup,expected));
        }
        return archiveResolved(resolved,"wipe");
    }

    private Path archiveResolved(Ledger resolved,String operation) throws IOException {
        byte[] bytes;
        if (PlayerWallet.jsonActive()) bytes=PlayerWallet.namedImage(Store.MARKET);
        else {
            var root=JSON.toJsonTree(new Prepared(null,resolved,null,null)).getAsJsonObject();
            validate(resolved,root.getAsJsonObject("next"));
            var markers=new JsonObject();
            tokens.forEach((id,token)->markers.addProperty(id.toString(),Objects.toString(token,"")));
            root.add("walletTokens",markers);
            bytes=JSON.toJson(root).getBytes(StandardCharsets.UTF_8);
        }
        String hash=digest(bytes);
        Path path=file.resolveSibling("utopia-market.before-"+operation+"-"+hash+".json");
        if (Files.notExists(path)) DurableFiles.write(path,bytes);
        require(matches(path,hash));
        Utopia.LOGGER.info("Archived resolved market checkpoint {}",path);
        return path;
    }

    void archiveBeforeLogistics() throws IOException {
        if (!Files.notExists(file)) archive("before-logistics02",read(file));
    }
    void archiveBeforeInformation() throws IOException {
        if (!Files.notExists(file)) archive("before-information04",read(file));
    }

    private void archive(String name,byte[] bytes) throws IOException {
        Path path = file.resolveSibling("utopia-market."+name+".json");
        if (Files.notExists(path)) DurableFiles.write(path,bytes);
    }

    /** Stage 02: stable candidate only; the transaction WAL owns publication. */
    byte[] stage02Checkpoint(Ledger next, UUID actor, UUID prior, UUID transaction) throws IOException {
        if(actor==null || transaction==null || transaction.equals(new UUID(0,0)) || !consistent(actor,prior))
            throw new IOException("Market candidate receipt conflict");
        var record=new Prepared(null,next,null,null);
        var root=JSON.toJsonTree(record).getAsJsonObject();
        validate(next,root.getAsJsonObject("next"));
        require(JSON.toJsonTree(JSON.fromJson(root,Prepared.class)).equals(root));
        var markers=new JsonObject();
        tokens.forEach((id,token)->markers.addProperty(id.toString(),Objects.toString(token,"")));
        markers.addProperty(actor.toString(),transaction.toString());
        root.add("walletTokens",markers);
        byte[] bytes=JSON.toJson(root).getBytes(StandardCharsets.UTF_8);
        if(bytes.length>LIMIT) throw new IOException("Market exceeds storage limit");
        return bytes;
    }

    Ledger adminCandidate(byte[] image,UUID actor,UUID prior,UUID txn)throws IOException{
        byte[] projected=NamedStoreProjection.marketToRuntime(image,PlayerWallet.identities());
        JsonObject root;
        try(var reader=new JsonReader(new StringReader(StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(projected)).toString()))){root=parse(reader,0).getAsJsonObject();require(reader.peek()==JsonToken.END_DOCUMENT);}
        var markers=root.remove("walletTokens").getAsJsonObject();
        var expected=new JsonObject();tokens.forEach((id,token)->expected.addProperty(id.toString(),Objects.toString(token,"")));expected.addProperty(actor.toString(),txn.toString());
        require(consistent(actor,prior)&&expected.equals(markers));
        var record=JSON.fromJson(root,Prepared.class);require(record.player()==null&&record.previous()==null&&record.token()==null);
        validate(record.next(),root.getAsJsonObject("next"));require(JSON.toJsonTree(record).equals(root));return record.next();
    }

    boolean consistent(UUID player,UUID token) {
        return Objects.equals(tokens.get(player),token);
    }

    void confirmed(UUID player, UUID token) {
        tokens.put(player,token);
    }

    void samplePerformance() {
        Performance.Gauge.MARKET_LIMIT_BYTES.set(LIMIT);
        Performance.Gauge.MARKET_WALLET_TOKENS.set(tokens.size());
    }

    void write(Prepared record, UUID prior) throws IOException {
        if(PlayerWallet.jsonActive()){
            if(record.previous()!=null||record.player()!=null||record.token()!=null||prior!=null)throw new IOException("Legacy prepared market write forbidden");
            var root=JSON.toJsonTree(record).getAsJsonObject();validate(record.next(),root.getAsJsonObject("next"));
            require(JSON.toJsonTree(JSON.fromJson(root,Prepared.class)).equals(root));
            var markers=new JsonObject();tokens.forEach((id,token)->markers.addProperty(id.toString(),Objects.toString(token,"")));root.add("walletTokens",markers);
            byte[] image=NamedOwnership.marketFromLegacy(JSON.toJson(root).getBytes(StandardCharsets.UTF_8),PlayerWallet.identities());
            PlayerWallet.namedCheckpoint(Store.MARKET,image);return;
        }
        long started=Performance.Time.MARKET_WRITE.start();
        try {
            if (unmirrored != null) {
                DurableFiles.write(backup,unmirrored);
                unmirrored = null;
            }
            byte[] bytes;
            long perfSerialize = Performance.Time.MARKET_SERIALIZE.start();
            try {
            var root = JSON.toJsonTree(record).getAsJsonObject();
            var markers = new JsonObject();
            tokens.forEach((id,token) -> markers.addProperty(id.toString(),Objects.toString(token,"")));
            if (record.player()!=null) markers.addProperty(record.player().toString(),Objects.toString(prior,""));
            root.add("walletTokens",markers);
            bytes = JSON.toJson(root).getBytes(StandardCharsets.UTF_8);
            } finally { Performance.Time.MARKET_SERIALIZE.end(perfSerialize); }
            Performance.Gauge.MARKET_PREPARED_BYTES.set(bytes.length);
            Performance.Gauge.MARKET_LIMIT_BYTES.set(LIMIT);
            Performance.Gauge.MARKET_WALLET_TOKENS.set(tokens.size());
            if (bytes.length > LIMIT) throw new IOException("Market exceeds storage limit");
            long perfPublish = Performance.Time.MARKET_PUBLISH.start();
            try {
            DurableFiles.write(file,bytes);
            DurableFiles.write(head,digest(bytes).getBytes(StandardCharsets.US_ASCII));
            Performance.Gauge.MARKET_HEAD_PUBLISHED_BYTES.set(bytes.length);
            try {
                DurableFiles.write(backup,bytes);
                Performance.Gauge.MARKET_MIRRORED_BYTES.set(bytes.length);
            } catch (IOException | RuntimeException ex) {
                unmirrored = bytes;
                // Do not touch the player without two copies. A standalone change committed at head.
                if (record.player()!=null) throw ex;
                Performance.saveError();
                PlayerWallet.reportFailure("Market published, mirror repair required before next write",ex);
            }
            } finally { Performance.Time.MARKET_PUBLISH.end(perfPublish); }
        } catch (IOException|RuntimeException ex) {
            Performance.saveError();
            throw ex;
        } finally { Performance.Time.MARKET_WRITE.end(started); }
    }

    private static void require(boolean valid) throws IOException {
        if (!valid) throw new IOException("Invalid market structure or value");
    }

    private static void validate(Ledger ledger, JsonObject raw) throws IOException {
        require(ledger!=null && ledger.goods()!=null && !ledger.goods().isEmpty()
                && ledger.orders()!=null && ledger.event()>=0);
        for (var entry : ledger.goods().entrySet()) {
            String key = entry.getKey();
            String[] parts = key.split("/",3);
            require(parts.length==3 && Shop.Station.valueOf(parts[0])!=Shop.Station.EDIK
                    && ResourceLocation.tryParse(parts[1])!=null
                    && (parts[2].isEmpty() || ResourceLocation.tryParse(parts[2])!=null));
            var stock = entry.getValue();
            require(stock!=null && stock.count()>=0 && stock.count()<=1_000_000
                    && stock.tick()>=0 && stock.tick()<=Long.MAX_VALUE/MarketRules.PERIOD
                    && stock.passiveTick()>=0 && stock.passiveTick()<=Long.MAX_VALUE/MarketRules.RESTOCK);
            var fields = raw.getAsJsonObject("goods").getAsJsonObject(key);
            if (!fields.has("passiveTick")) fields.addProperty("passiveTick",0);
        }
        var orders = ledger.orders();
        try { PlateStock.validate(orders); LogisticsLedger.validate(orders); SupplyClaimLedger.validate(orders); Market.validateUsed(ledger); InfoStats.validate(orders); }
        catch (RuntimeException ex) { throw new IOException("Invalid logistics ledger",ex); }
        for (var entry : orders.entrySet()) {
            String key = entry.getKey();
            require(!key.isBlank() && entry.getValue()!=null);
            if (!Set.of("incidentHi","incidentLo","shipmentHi","shipmentLo","shipmentTaken").contains(key))
                require(entry.getValue()>=0 && entry.getValue()<Long.MAX_VALUE);
        }
        require(orders.containsKey("incidentHi")==orders.containsKey("incidentLo")
                && orders.containsKey("shipmentHi")==orders.containsKey("shipmentLo")
                && orders.containsKey("shipmentHi")==orders.containsKey("shipmentTaken"));
        var port = ledger.port();
        if (port!=null) {
            require(port.id()!=null && port.until()>=0 && port.spare()>=0 && port.spare()<3
                    && port.taken()>=0 && port.taken()<=7);
            var fields = raw.getAsJsonObject("port");
            if (!fields.has("bulk")) fields.addProperty("bulk",false);
        }
        var pressure = ledger.pressure();
        if (pressure!=null) require(pressure.id()!=null && pressure.owner()!=null
                && pressure.until()>=0 && pressure.lootUntil()>=0);
    }

    // Only objects and scalar fields occur in the ledger. Reject duplicate keys and lossy numbers.
    private static JsonElement parse(JsonReader reader,int depth) throws IOException {
        require(depth<=8);
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    require(!object.has(key));
                    object.add(key,parse(reader,depth+1));
                }
                reader.endObject();
                yield object;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(Long.parseLong(reader.nextString()));
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            default -> throw new IOException("Invalid market value at "+reader.getPath());
        };
    }
}
