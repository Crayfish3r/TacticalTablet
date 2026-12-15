package com.makar.utopia.crate;

import com.makar.utopia.crate.CrateDropConfig.Zone;
import com.makar.utopia.crate.CrateDropIndex.Closed;
import com.makar.utopia.crate.CrateDropIndex.Flight;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.ChunkPos;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

/** Counts and NBT only. No level, client or server is started. */
public final class LimitedCrateProbe {
    private static void check(boolean value, String test) {
        if (!value) throw new AssertionError(test);
    }

    private static void choices(Zone zone, int min, int max) {
        for (int count = 0; count <= max + 1; count++) {
            int selected = 0;
            for (int percent = 0; percent < 100; percent++) {
                int roll = percent;
                if (zone.limited.choose(count, () -> roll)) selected++;
            }
            check(selected == (count < min ? 100 : count >= max ? 0 : 15), zone + " / " + count);
            check(zone.limited.canLand(count) == (count <= max), "landing cap");
        }
    }

    private static void storedSection() {
        var palette = new ListTag();
        for (String id : new String[]{"minecraft:air", "utopia:industrial_crate", "utopia:limited_crate",
                "utopia:limited_crate", "utopia:limited_crate"}) {
            var state = new CompoundTag();
            state.putString("Name", id);
            var props = new CompoundTag();
            props.putString("lid", switch (palette.size()) {
                case 3 -> "open";
                case 4 -> "opening";
                default -> "closed";
            });
            state.put("Properties", props);
            palette.add(state);
        }
        var states = new CompoundTag();
        states.put("palette", palette);
        long[] packed = new long[256];
        packed[0] = 0x43210;
        states.putLongArray("data", packed);
        int[] counts = new int[2];
        CrateChunkSurvey.decodeStored(states, (closed, limited) -> {
            for (int i = 0; i < 4096; i++) if (closed.test(i)) counts[limited.test(i) ? 1 : 0]++;
        });
        check(counts[0] == 1 && counts[1] == 1, "unloaded chunk lid and type");
    }

    public static void main(String[] args) throws Exception {
        storedSection();
        choices(Zone.PIER, 1, 2);
        choices(Zone.FACTORY, 2, 4);
        choices(Zone.PORT, 0, 0);
        choices(Zone.TISHINA, 0, 0);
        var index = new CrateDropIndex();
        index.begin("map", 17);
        var pos = new BlockPos(-560, 63, -87);
        long chunk = ChunkPos.asLong(pos);
        var rare = new Closed(Zone.FACTORY, true);
        var normal = new Closed(Zone.FACTORY, false);
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        check(index.reserve(first, new Flight(Zone.FACTORY, pos, true)), "reserve");
        check(!index.reserve(second, new Flight(Zone.FACTORY, pos, true)), "double reserve");
        check(Zone.FACTORY.limited.choose(index.limited(Zone.FACTORY), () -> 99), "second guaranteed");
        check(index.reserve(second, new Flight(Zone.FACTORY, pos.east(), true)), "second reserve");
        check(!Zone.FACTORY.limited.choose(index.limited(Zone.FACTORY), () -> 99), "count flights");
        index.setClosed(pos, rare);
        index.setClosed(pos, rare);
        index.release(first);
        index.release(first);
        check(index.closed(Zone.FACTORY) == 1 && index.limited(Zone.FACTORY) == 2, "land once");
        check(index.limited(Zone.PIER) == 0, "independent areas");
        index.confirm(chunk, Map.of(pos.asLong(), normal));
        check(index.limited(Zone.FACTORY) == 1, "rescan replacement");
        index.confirm(chunk, Map.of(pos.asLong(), rare));
        index.setClosed(pos, null);
        check(index.limited(Zone.FACTORY) == 1 && index.closed(Zone.FACTORY) == 0, "opening");
        index.setClosed(pos, rare);
        index.markComplete(Zone.FACTORY);
        index.checkpoint(18);

        SharedConstants.tryDetectVersion();
        Path dir = Files.createTempDirectory(Path.of("build"), "crate-fixture-");
        Path file = dir.resolve("index.dat");
        check(index.write(file), "write v2");
        var restored = CrateDropIndex.read(file);
        restored.begin("map", 18);
        check(restored.isComplete(Zone.FACTORY) && restored.isChecked(chunk), "valid checkpoint");
        check(restored.limited(Zone.FACTORY) == 2 && restored.flights().get(second).limited(), "restore types");
        restored.begin("changed", 19);
        check(restored.limited(Zone.FACTORY) == 1, "invalidate only blocks");
        restored.release(second);
        check(restored.limited(Zone.FACTORY) == 0, "cancel drop");

        CompoundTag root = NbtIo.readCompressed(file.toFile());
        var data = root.getCompound("data");
        data.putInt("Version", 1);
        for (String name : new String[]{"ClosedBlocks", "Flights"})
            data.getList(name, Tag.TAG_COMPOUND).getCompound(0).remove("Limited");
        Path legacy = dir.resolve("old.dat");
        NbtIo.writeCompressed(root, legacy.toFile());
        var old = CrateDropIndex.read(legacy);
        old.begin("map", 18);
        check(!old.isComplete(Zone.FACTORY) && !old.isChecked(chunk), "must rescan untyped blocks");
        check(old.inFlight(Zone.FACTORY) == 1 && !old.flights().get(second).limited(), "legacy drop unchanged");
        var backup = dir.resolve("old.dat.v1.bak");
        check(Files.mismatch(legacy, backup) == -1, "exact backup");
        check(old.write(legacy) && Files.mismatch(legacy, backup) != -1, "migration committed");
        check(CrateDropIndex.read(legacy).inFlight(Zone.FACTORY) == 1, "idempotent restart");
        System.out.println("LIMITED_CRATE_PROBE PASSED");
    }
}
