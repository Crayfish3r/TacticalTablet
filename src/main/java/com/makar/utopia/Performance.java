package com.makar.utopia;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.makar.utopia.shop.Safes;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Function;

/** Diagnostic only. Timers/counters/gauges are server-thread confined; payload counters are atomic. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class Performance {
    private static volatile boolean enabled;
    private static Thread serverThread;
    private static final PerfSession session = new PerfSession();
    private static long tickStart, previousStart, committed, errors, limited;
    private static long over50, over100, over200, over500;
    private static int onlineMin = Integer.MAX_VALUE, onlineMax, onlineLast;
    private static final PerfWindow intervals = new PerfWindow(12000);
    // Encoder captures an epoch before writing. Reset swaps it, so late encodes cannot contaminate the new session.
    private static final class PayloadEpoch {
        final AtomicLong queueAdded = new AtomicLong();
        final AtomicLong queuePeak = new AtomicLong();
        final AtomicLongArray counts = new AtomicLongArray(Snapshot.values().length);
        final AtomicLongArray bytes = new AtomicLongArray(Snapshot.values().length);
    }
    private record PayloadGate(PayloadEpoch epoch) {}
    private static volatile PayloadGate activePayload;
    private static PayloadEpoch payload = new PayloadEpoch();

    private Performance() {}
    public static boolean enabled() { return enabled && Thread.currentThread() == serverThread; }

    public enum Time {
        MSPT(12000), PLAYER_SERIALIZE, NBT_COMPRESS_WRITE, PLAYER_PUBLISH, MARKET_WRITE, TRANSACTION,
        CONTRACT_TICK, CONTRACT_REQUEST, CONTRACT_BOARD, FIELD_WORK, INCIDENT_TICK, CRATE_SURVEY, PEOPLE_TICK,
        SHOP_REFRESH, SHOP_BUY_STATUS, SHOP_SALES, SHOP_USED_REFRESH, MARKET_USED_OFFERS, SHOP_SNAPSHOT,
        MARKET_LEDGER_COPY, MARKET_SERIALIZE, MARKET_HASH, MARKET_PUBLISH,
        SAFE_TRANSACTION, SAFE_PREPARE, SAFE_ENCODE, SAFE_COMPRESS, SAFE_PUBLISH, SAFE_CHECKPOINT,
        SAFE_INDEX_REBUILD, SAFE_TICK, SAFE_RECONCILE,
        BOUNDARY_TICK, BOUNDARY_ENFORCE, ZONE_LOOKUP, SAFE_POSITION_CHECK, SAFE_POSITION_COLLISION,
        SPAWN_SEARCH, BOUNDARY_CHUNK_ACCESS, FILE_FORCE, DIRECTORY_FORCE, FILE_ATOMIC_MOVE;
        private final PerfWindow window;
        Time() { this(1024); }
        Time(int capacity) { window = new PerfWindow(capacity); }
        public long start() { return enabled() ? System.nanoTime() : 0; }
        public void end(long start) {
            if (start != 0 && enabled()) window.add(System.nanoTime() - start);
        }
    }
    public enum Counter {
        SHOP_CHANGED, SHOP_UNCHANGED, SHOP_CATALOG_POSITIONS, SHOP_SLOTS, MARKET_LOTS_VISITED,
        SAFE_ATTEMPTS, SAFE_SUCCESS, SAFE_REJECTED, SAFE_RECORDS_ENCODED, SAFE_SLOTS_ENCODED,
        SAFE_CHECKPOINT_SUCCESS, SAFE_CHECKPOINT_FAILED,
        BOUNDARY_RETURNS, BOUNDARY_CHUNK_REQUESTS,
        SAFE_QUEUE_POLLED, SAFE_QUEUE_RECONCILED, SAFE_QUEUE_UNAVAILABLE, SAFE_QUEUE_BUDGET_HIT,
        CRATE_CHUNKS_CONFIRMED, PINE_CHUNKS_CONFIRMED, CRATE_SECTIONS, CRATE_CELLS,
        CRATE_PALETTE_SKIPPED, CRATE_READ_STARTED, CRATE_READ_JOINED, CRATE_RETRIES,
        FILE_PUBLISH_ATTEMPTS, FILE_PUBLISH_SUCCESS, DIRECTORY_FORCE_FAILED;
        private long count;
        public void add(long n) { if (enabled()) count += n; }
        public void inc() { add(1); }
    }
    /** Latest and session peak, sampled only when the corresponding code executes. */
    public enum Gauge {
        MARKET_PREPARED_BYTES, MARKET_HEAD_PUBLISHED_BYTES, MARKET_MIRRORED_BYTES, MARKET_LIMIT_BYTES,
        MARKET_WALLET_TOKENS, MARKET_USED_LOTS,
        SAFE_PREPARED_BYTES, SAFE_PUBLISHED_BYTES, SAFE_LIMIT_BYTES, SAFE_COUNT, SAFE_INSTALLED,
        SAFE_MENUS, SAFE_BREACHES, SAFE_QUEUE_DEPTH,
        CRATE_LOADED_CHECKS, CRATE_RETRY_QUEUE, CRATE_INITIAL_CURSORS, CRATE_SCAN_ACTIVE,
        PINE_PORT_QUEUE, PINE_PHARMACY_QUEUE, PINE_SCAN_ACTIVE,
        PLAYERDATA_PREPARED_BYTES, PLAYERDATA_PUBLISHED_BYTES;
        private long last, peak;
        private boolean seen;
        public void set(long n) {
            if (!enabled()) return;
            if (!seen || n > peak) peak = n;
            last = n; seen = true;
        }
        private void clear() { last = peak = 0; seen = false; }
    }
    public enum Snapshot {
        PEOPLE_FULL, PEOPLE_DELTA, FRIEND_POSITIONS, CONTRACTS, SHOP, WAYPOINTS, MAP, MAP_STATUS, INCIDENT, WAVES, STORY;
        private long built, sent;
        public void built() { if (enabled()) built++; }
        public void sent() { if (enabled()) sent++; }
    }

    public static <T> BiConsumer<T, FriendlyByteBuf> measurePayload(Snapshot metric, BiConsumer<T, FriendlyByteBuf> encoder) {
        return measurePayloadBy(packet -> metric, encoder);
    }
    public static <T> BiConsumer<T, FriendlyByteBuf> measurePayloadBy(Function<T, Snapshot> kind, BiConsumer<T, FriendlyByteBuf> encoder) {
        return (packet, buffer) -> {
            PayloadGate gate = activePayload;
            if (gate == null) { encoder.accept(packet, buffer); return; }
            int before = buffer.writerIndex();
            encoder.accept(packet, buffer);
            if (activePayload != gate) return;
            PayloadEpoch epoch = gate.epoch();
            int slot = kind.apply(packet).ordinal();
            epoch.bytes.addAndGet(slot, buffer.writerIndex() - before);
            epoch.counts.incrementAndGet(slot);
        };
    }
    /** Cross-thread enqueue observation. Depth includes offers that are in flight. */
    public static void safeQueueEnqueued(long depth) {
        PayloadGate gate = activePayload;
        if (gate != null) {
            PayloadEpoch epoch = gate.epoch();
            epoch.queueAdded.incrementAndGet();
            epoch.queuePeak.accumulateAndGet(depth, Math::max);
        }
    }
    public static void committed() { if (enabled()) committed++; }
    public static void saveError() { if (enabled()) errors++; }
    public static void limited() { if (enabled()) limited++; }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void begin(TickEvent.ServerTickEvent event) {
        if (!enabled() || event.phase != TickEvent.Phase.START) return;
        tickStart = System.nanoTime();
        if (previousStart != 0) intervals.add(tickStart - previousStart);
        previousStart = tickStart;
        onlineLast = event.getServer().getPlayerList().getPlayerCount();
        onlineMin = Math.min(onlineMin, onlineLast);
        onlineMax = Math.max(onlineMax, onlineLast);
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void finish(TickEvent.ServerTickEvent event) {
        if (!enabled() || event.phase != TickEvent.Phase.END || tickStart == 0) return;
        long n = System.nanoTime() - tickStart;
        Time.MSPT.window.add(n);
        if (n > 50_000_000L) over50++;
        if (n > 100_000_000L) over100++;
        if (n > 200_000_000L) over200++;
        if (n > 500_000_000L) over500++;
        tickStart = 0;
    }
    private static void reset() {
        tickStart = previousStart = committed = errors = limited = 0;
        over50 = over100 = over200 = over500 = 0;
        onlineMin = Integer.MAX_VALUE; onlineMax = onlineLast = 0;
        intervals.clear();
        for (Time metric : Time.values()) metric.window.clear();
        for (Counter metric : Counter.values()) metric.count = 0;
        for (Gauge metric : Gauge.values()) metric.clear();
        for (Snapshot metric : Snapshot.values()) metric.built = metric.sent = 0;
        payload = new PayloadEpoch();
        if (enabled) payload.queuePeak.set(Safes.pendingChunkDepth());
        activePayload = enabled ? new PayloadGate(payload) : null;
        session.reset(System.nanoTime());
    }
    private static void turnOn() {
        if (enabled) return;
        serverThread = Thread.currentThread();
        session.on(System.nanoTime());
        tickStart = previousStart = 0;
        payload.queuePeak.accumulateAndGet(Safes.pendingChunkDepth(), Math::max);
        activePayload = new PayloadGate(payload);
        enabled = true;
    }
    private static void turnOff() {
        if (!enabled) return;
        enabled = false;
        activePayload = null;
        session.off(System.nanoTime());
        tickStart = previousStart = 0;
        serverThread = null;
    }
    @SubscribeEvent public static void stop(ServerStoppedEvent event) { turnOff(); reset(); }
    public static LiteralArgumentBuilder<CommandSourceStack> command() {
        var root = Commands.literal("perf").requires(s -> s.hasPermission(2) || com.makar.utopia.shop.StaffAccess.canRead(s)).executes(c -> report(c.getSource(), false));
        root.then(Commands.literal("report").executes(c -> report(c.getSource(), false)));
        root.then(Commands.literal("top").executes(c -> report(c.getSource(), true)));
        root.then(Commands.literal("on").requires(s -> s.hasPermission(2)).executes(c -> { if (!c.getSource().hasPermission(2)) return 0; turnOn(); return status(c.getSource(), "on"); }));
        root.then(Commands.literal("off").requires(s -> s.hasPermission(2)).executes(c -> { if (!c.getSource().hasPermission(2)) return 0; turnOff(); return status(c.getSource(), "off"); }));
        root.then(Commands.literal("reset").requires(s -> s.hasPermission(2)).executes(c -> { if (!c.getSource().hasPermission(2)) return 0; reset(); return status(c.getSource(), "reset"); }));
        return root;
    }
    private static int status(CommandSourceStack source, String action) {
        source.sendSuccess(() -> Component.literal("Профилирование Utopia • " + action), false);
        return 1;
    }
    private static String fmt(String pattern, Object... args) { return String.format(Locale.ROOT, pattern, args); }
    private static void line(StringBuilder out, String text) { out.append('\n').append(text); }
    private static String timeLine(Time metric, double seconds, long ticks) {
        var w = metric.window;
        if (w.count() == 0) return metric.name() + " — нет данных";
        long[] sorted = w.sorted();
        return fmt("%s: n=%d, total=%.3f ms, avg/min/max=%.3f/%.3f/%.3f ms, recent[%d] p50/p95/p99=%.3f/%.3f/%.3f ms, rate=%s/s, ms/tick=%s",
                metric.name(), w.count(), w.total()/1e6, w.mean()/1e6, w.min()/1e6, w.max()/1e6,
                w.size(), PerfWindow.percentile(sorted,50)/1e6, PerfWindow.percentile(sorted,95)/1e6,
                PerfWindow.percentile(sorted,99)/1e6, seconds > 0 ? fmt("%.2f",w.count()/seconds) : "n/a",
                ticks > 0 ? fmt("%.4f",w.total()/1e6/ticks) : "n/a");
    }
    private static int report(CommandSourceStack source, boolean top) {
        if(!com.makar.utopia.shop.StaffAccess.auditPerf(source,top?"perf.top":"perf.report"))return 0;
        double seconds = session.elapsed(System.nanoTime())/1e9;
        long ticks = Time.MSPT.window.count();
        StringBuilder out = new StringBuilder("Utopia perf • ").append(enabled ? "on" : "off");
        line(out, fmt("Session: %.1f s; measured ticks: %d; online last/min/max: %s", seconds,ticks,
                onlineMin == Integer.MAX_VALUE ? "нет данных" : onlineLast+"/"+onlineMin+"/"+onlineMax));
        line(out, intervals.count() == 0 || intervals.mean() <= 0 ? "TPS: нет данных" : fmt("TPS: %.2f (session START intervals: %d)",Math.min(20,1e9/intervals.mean()),intervals.count()));
        line(out, "Forge START→END; totals inclusive, nested timers overlap. Percentiles use recent windows only.");
        line(out, timeLine(Time.MSPT,seconds,ticks));
        line(out, ticks == 0 ? "Long ticks: нет данных" : fmt("Long ticks >50/100/200/500 ms: %d/%d/%d/%d; >50: %.2f%%",over50,over100,over200,over500,100.0*over50/ticks));
        line(out, "Transactions: attempts="+Time.TRANSACTION.window.count()+", committed="+committed+", save errors="+errors+", C2S limited="+limited);
        line(out, "== Timings (inclusive) ==");
        Time[] metrics = Time.values();
        if (top) Arrays.sort(metrics,Comparator.comparingLong((Time t)->t.window.total()).reversed());
        for (Time metric : metrics) if (metric != Time.MSPT && (!top || metric.window.count()>0)) line(out,timeLine(metric,seconds,ticks));
        if (!top) {
            line(out,"== Counters (session) ==");
            for (Counter metric : Counter.values()) line(out,metric.name()+": "+metric.count);
            line(out,"Safe queue: live depth="+Safes.pendingChunkDepth()+", session enqueued="+payload.queueAdded.get()+", observed peak="+payload.queuePeak.get()+", reconciled/s="+(seconds>0?fmt("%.2f",Counter.SAFE_QUEUE_RECONCILED.count/seconds):"n/a"));
            line(out,"== Gauges (latest observation / sampled peak) ==");
            for (Gauge metric : Gauge.values()) line(out,metric.name()+": "+(metric.seen ? metric.last+" / "+metric.peak : "нет данных"));
            usage(out,Gauge.MARKET_PREPARED_BYTES,Gauge.MARKET_LIMIT_BYTES,"Market prepared");
            usage(out,Gauge.SAFE_PREPARED_BYTES,Gauge.SAFE_LIMIT_BYTES,"Safe prepared");
            line(out,"== Network: built / sent / encoded count / payload bytes (before compression) ==");
            for (Snapshot metric : Snapshot.values()) {
                int i = metric.ordinal();
                line(out,metric.name()+": "+metric.built+" / "+metric.sent+" / "+payload.counts.get(i)+" / "+payload.bytes.get(i));
            }
        }
        // Split chat output into individual lines. No diagnostic file writes.
        for (String part : out.toString().split("\n")) source.sendSuccess(() -> Component.literal(part), false);
        return 1;
    }
    private static void usage(StringBuilder out, Gauge bytes, Gauge limit, String name) {
        if (bytes.seen && limit.seen && limit.last > 0) line(out,fmt("%s: %.2f%% of limit",name,100.0*bytes.last/limit.last));
    }
}
