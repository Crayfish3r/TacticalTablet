package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;

/** The wallet and the changed inventory are published as one vanilla player save. */
final class PlayerWallet {
    private static final String CENTS = "UtopiaWalletCents";

    private PlayerWallet() { }

    private static CompoundTag persisted(ServerPlayer player) {
        return player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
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
        var forgeData = player.getPersistentData();
        Tag previous = forgeData.get(Player.PERSISTED_NBT_TAG);
        var data = persisted(player);
        if (data.contains(CENTS)) {
            if (data.contains(CENTS, Tag.TAG_LONG) && balance(player) >= 0) return true;
            Utopia.LOGGER.warn("Invalid Utopia wallet for player {}", player.getUUID());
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
        return Market.commit(player,changes,balance,journal,null);
    }

    static boolean persist(ServerPlayer player, Map<Integer, ItemStack> changes, long balance, CompoundTag journal,java.util.UUID tx) {
        if (balance < 0) return false;
        var data = persisted(player);
        if (!data.contains(CENTS, Tag.TAG_LONG) || data.getLong(CENTS) < 0) return false;
        long originalBalance = data.getLong(CENTS);
        Tag previousTx=data.get("UtopiaMarketTxn");
        if (tx!=null) data.putUUID("UtopiaMarketTxn",tx);
        Tag previous = data.get("UtopiaContracts");
        if (journal != null) data.put("UtopiaContracts", journal);
        var inventory = player.getInventory();
        Map<Integer, ItemStack> original = new HashMap<>();
        changes.forEach((slot, stack) -> {
            original.put(slot, inventory.getItem(slot));
            inventory.setItem(slot, stack);
        });
        data.putLong(CENTS, balance);
        if (!save(player)) {
            original.forEach(inventory::setItem);
            data.putLong(CENTS, originalBalance);
            if (previousTx==null) data.remove("UtopiaMarketTxn");
            else data.put("UtopiaMarketTxn",previousTx);
            if (previous == null) data.remove("UtopiaContracts");
            else data.put("UtopiaContracts", previous);
            return false;
        }
        inventory.setChanged();
        return true;
    }

    private static boolean save(ServerPlayer player) {
        Path dir = player.server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        Path destination = dir.resolve(player.getStringUUID() + ".dat");
        Path temporary = null;
        try {
            Files.createDirectories(dir);
            temporary = Files.createTempFile(dir, player.getStringUUID() + "-", ".tmp");
            var data = NbtUtils.addCurrentDataVersion(player.saveWithoutId(new CompoundTag()));
            NbtIo.writeCompressed(data, temporary.toFile());
            try (FileChannel output = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                output.force(true);
            }
            // Keep the previous save intact if the world filesystem cannot atomically replace it.
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException | RuntimeException exception) {
            Utopia.LOGGER.error("Could not save Utopia trade for player {} to {}", player.getUUID(), destination, exception);
            return false;
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException | RuntimeException exception) {
                    Utopia.LOGGER.warn("Could not remove temporary player data at {}", temporary, exception);
                }
            }
        }
    }
}
