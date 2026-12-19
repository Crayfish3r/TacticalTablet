package com.makar.utopia.shop;

import com.makar.utopia.shop.TransactionService.Result;
import com.makar.utopia.Performance;
import com.makar.utopia.Utopia;
import com.makar.utopia.persistence.DurableFiles;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** The wallet and the changed inventory are published as one vanilla player save. */
final class PlayerWallet {
    private static final String CENTS = "UtopiaWalletCents";
    static final String TX = "UtopiaMarketTxn";
    private static long nextLog;
    private static boolean saving;

    private PlayerWallet() { }

    private static CompoundTag persisted(ServerPlayer player) {
        return player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
    }

    static void reportFailure(String message, Exception failure) {
        long now = System.currentTimeMillis();
        if (now < nextLog) return;
        nextLog = now + 30_000;
        Utopia.LOGGER.error(message, failure);
    }

    private static boolean valid(CompoundTag data) {
        if (data.contains(TX) && !data.hasUUID(TX)) return false;
        if (data.contains("UtopiaContracts") && !data.contains("UtopiaContracts",Tag.TAG_COMPOUND)) return false;
        var journal = data.getCompound("UtopiaContracts");
        if (journal.contains(Delivery.KEY)) {
            try { DeliveryRules.Stage.valueOf(journal.getString(Delivery.KEY)); }
            catch (IllegalArgumentException ex) { return false; }
        }
        if (!StoryRework.valid(journal) || !NewPlayerExperience.validCompletion(journal)) return false;
        if (journal.contains("active") && !journal.contains("active", Tag.TAG_COMPOUND)) return false;
        var active = journal.getCompound("active");
        for (String id : active.getAllKeys()) if (!active.contains(id,Tag.TAG_COMPOUND)) return false;
        for (String key : journal.getAllKeys())
            if (key.startsWith("rep_") && !journal.contains(key,Tag.TAG_INT)) return false;
        return data.contains(CENTS, Tag.TAG_LONG) && data.getLong(CENTS) >= 0;
    }

    static CompoundTag readWallet(Path dir, UUID id) throws IOException {
        var root = NbtIo.readCompressed(dir.resolve(id+".dat").toFile());
        return checkedWallet(root,id);
    }

    private static CompoundTag checkedWallet(CompoundTag root, UUID id) throws IOException {
        var data = root.getCompound("ForgeData").getCompound(Player.PERSISTED_NBT_TAG);
        if (!root.hasUUID("UUID") || !id.equals(root.getUUID("UUID"))
                || !root.contains("Inventory",Tag.TAG_LIST) || !valid(data))
            throw new IOException("Invalid player save for market transaction " + id);
        return data;
    }

    // Only during bootstrap, migration or backup recovery. Include players absent from
    // the candidate ledger, e.g. a first trade made after an old world backup.
    static Map<UUID,UUID> savedTokens(Path dir) throws IOException {
        Map<UUID,UUID> result = new HashMap<>();
        if (Files.notExists(dir)) return result;
        try (var files = Files.newDirectoryStream(dir,"*.dat")) {
            for (var file : files) {
                String name = file.getFileName().toString();
                if (name.length()!=40) continue;
                UUID player = UUID.fromString(name.substring(0,36));
                var root = NbtIo.readCompressed(file.toFile());
                if (root.getCompound("ForgeData").getCompound(Player.PERSISTED_NBT_TAG).contains(TX))
                    result.put(player,checkedWallet(root,player).getUUID(TX));
            }
        }
        return result;
    }

    static UUID token(ServerPlayer player) {
        var data = persisted(player);
        return data.hasUUID(TX) ? data.getUUID(TX) : null;
    }

    static boolean ready(ServerPlayer player) {
        return !saving && valid(persisted(player));
    }

    static long balance(ServerPlayer player) {
        return persisted(player).getLong(CENTS);
    }

    static boolean retireTablet(ServerPlayer player) {
        var inv=player.getInventory();
        var changes=new HashMap<Integer,ItemStack>();
        var archive=new CompoundTag();
        for (int i=0;i<inv.getContainerSize();i++) {
            var stack=inv.getItem(i);
            if (!stack.is(Utopia.TABLET.get())) continue;
            archive.put(Integer.toString(i),stack.save(new CompoundTag()));
            changes.put(i,ItemStack.EMPTY);
        }
        if (changes.isEmpty()) return true;
        if (!initialize(player)) return false;
        var journal=journal(player).copy();
        if (!journal.contains("legacyTabletBackup")) journal.put("legacyTabletBackup",archive);
        if (!commit(player,changes,balance(player),journal)) return false;
        player.inventoryMenu.broadcastChanges();
        return true;
    }

    static boolean initialize(ServerPlayer player) {
        if (saving || !Market.consistent(player)) return false;
        var forgeData = player.getPersistentData();
        Tag previous = forgeData.get(Player.PERSISTED_NBT_TAG);
        var data = persisted(player);
        if ((previous != null && !(previous instanceof CompoundTag))
                || data.contains(CENTS) || data.contains(TX) || data.contains("UtopiaContracts")) {
            if (valid(data)) return true;
            reportFailure("Invalid Utopia wallet for player "+player.getUUID(), new IOException("Malformed wallet"));
            return false;
        }
        var updated = data.copy();
        updated.putLong(CENTS, Shop.STARTING_CENTS.get());
        forgeData.put(Player.PERSISTED_NBT_TAG, updated);
        if (save(player)) return true;
        if (previous == null) forgeData.remove(Player.PERSISTED_NBT_TAG);
        else forgeData.put(Player.PERSISTED_NBT_TAG, previous);
        return false;
    }

    static boolean commit(ServerPlayer player, int slot, ItemStack replacement, long balance) {
        return commit(player, Map.of(slot, replacement), balance);
    }

    static boolean commit(ServerPlayer player, Map<Integer, ItemStack> changes, long balance) {
        return commit(player, changes, balance, null);
    }

    static CompoundTag journal(ServerPlayer player) {
        return persisted(player).getCompound("UtopiaContracts");
    }

    static boolean commit(ServerPlayer player, Map<Integer, ItemStack> changes, long balance, CompoundTag journal) {
        return TransactionService.commit(player,changes,balance,journal,null).ok();
    }

    static Result persist(ServerPlayer player, Map<Integer, ItemStack> changes, long balance, CompoundTag journal,java.util.UUID tx) {
        if (balance < 0 || !ready(player)) return Result.INVALID_DATA;
        var data = persisted(player);
        // Keep the rollback snapshot untouched without copying a journal about to be replaced.
        var updated = new CompoundTag();
        for (String key : data.getAllKeys()) {
            if (key.equals(CENTS) || journal != null && key.equals("UtopiaContracts") || tx != null && key.equals(TX)) continue;
            updated.put(key,data.get(key).copy());
        }
        if (tx != null) updated.putUUID(TX,tx);
        if (journal != null) updated.put("UtopiaContracts",journal);
        updated.putLong(CENTS,balance);
        if (!valid(updated)) return Result.INVALID_DATA;
        var inventory = player.getInventory();
        Map<Integer, ItemStack> original = new HashMap<>();
        for (int slot : changes.keySet()) {
            if (slot < 0 || slot >= inventory.getContainerSize() || changes.get(slot) == null) return Result.INVALID_DATA;
            original.put(slot, inventory.getItem(slot));
        }
        boolean committed = false;
        try {
            player.getPersistentData().put(Player.PERSISTED_NBT_TAG,updated);
            changes.forEach(inventory::setItem);
            committed = save(player);
        } catch (RuntimeException ex) {
            reportFailure("Cannot apply player transaction for "+player.getUUID(),ex);
        } finally {
            if (!committed) {
                player.getPersistentData().put(Player.PERSISTED_NBT_TAG,data);
                original.forEach(inventory::setItem);
            }
        }
        if (!committed) return Result.PLAYER_WRITE_FAILED;
        inventory.setChanged();
        return Result.COMMITTED;
    }

    private static boolean save(ServerPlayer player) {
        Path dir = player.server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        Path destination = dir.resolve(player.getStringUUID() + ".dat");
        Path temporary = null;
        saving = true;
        try {
            Files.createDirectories(dir);
            temporary = Files.createTempFile(dir, player.getStringUUID() + "-", ".tmp");
            CompoundTag data;
            long started=Performance.Time.PLAYER_SERIALIZE.start();
            try {
                data=NbtUtils.addCurrentDataVersion(player.saveWithoutId(new CompoundTag()));
            } finally { Performance.Time.PLAYER_SERIALIZE.end(started); }
            started=Performance.Time.NBT_COMPRESS_WRITE.start();
            long perfBytes = -1;
            try (var output=new java.io.BufferedOutputStream(Files.newOutputStream(temporary),32768)) {
                if (Performance.enabled()) {
                    var counted = new com.makar.utopia.PerfCountingOutput(output);
                    NbtIo.writeCompressed(data,counted);
                    perfBytes = counted.count();
                    Performance.Gauge.PLAYERDATA_PREPARED_BYTES.set(perfBytes);
                } else NbtIo.writeCompressed(data,output);
            } finally { Performance.Time.NBT_COMPRESS_WRITE.end(started); }
            started=Performance.Time.PLAYER_PUBLISH.start();
            try {
                DurableFiles.publish(temporary,destination);
                if (perfBytes >= 0) Performance.Gauge.PLAYERDATA_PUBLISHED_BYTES.set(perfBytes);
            } finally { Performance.Time.PLAYER_PUBLISH.end(started); }
            return true;
        } catch (IOException | RuntimeException exception) {
            Performance.saveError();
            reportFailure("Could not save player transaction to "+destination,exception);
            return false;
        } finally {
            saving = false;
            if (temporary != null) DurableFiles.cleanup(temporary);
        }
    }
}
