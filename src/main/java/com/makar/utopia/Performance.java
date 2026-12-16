package com.makar.utopia;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Arrays;
import java.util.Locale;

/** Server thread only. No allocations or sorting on the sampling path. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class Performance {
    private static boolean enabled;
    private static long tickStart,previousStart;
    private static long committed,errors,limited;
    private static final Window intervals=new Window(200);

    private Performance() {}

    private static final class Window {
        final long[] nanos;
        int cursor,size;
        long count;
        Window(int capacity) { nanos=new long[capacity]; }
        void add(long elapsed) {
            nanos[cursor]=elapsed;
            cursor=(cursor+1)%nanos.length;
            if (size<nanos.length) size++;
            count++;
        }
        void clear() { cursor=size=0; count=0; }
        double mean() {
            double total=0;
            for (int i=0;i<size;i++) total+=nanos[i];
            return size==0?0:total/size;
        }
        String report(String label) {
            var sorted=Arrays.copyOf(nanos,size);
            Arrays.sort(sorted);
            return String.format(Locale.ROOT,"%s • всего %d, окно %d • ср. %.3f, макс. %.3f, p95 %.3f мс",
                    label,count,size,mean()/1e6,sorted[size-1]/1e6,sorted[(size*95-1)/100]/1e6);
        }
    }

    public enum Time {
        MSPT(200), PLAYER_SERIALIZE, NBT_COMPRESS_WRITE, PLAYER_PUBLISH, MARKET_WRITE, TRANSACTION,
        CONTRACT_TICK, CONTRACT_REQUEST, CONTRACT_BOARD, FIELD_WORK, INCIDENT_TICK, CRATE_SURVEY, PEOPLE_TICK;
        private final Window window;
        Time() { this(1024); }
        Time(int capacity) { window=new Window(capacity); }
        public long start() { return enabled?System.nanoTime():0; }
        public void end(long start) {
            if (start!=0 && enabled) window.add(System.nanoTime()-start);
        }
    }

    public enum Snapshot {
        PEOPLE_FULL, PEOPLE_DELTA, FRIEND_POSITIONS, CONTRACTS, SHOP, WAYPOINTS, MAP, MAP_STATUS, INCIDENT, WAVES;
        private long built,sent;
        public void built() { if (enabled) built++; }
        public void sent() { if (enabled) sent++; }
    }

    public static void committed() { if (enabled) committed++; }
    public static void saveError() { if (enabled) errors++; }
    public static void limited() { if (enabled) limited++; }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void begin(TickEvent.ServerTickEvent event) {
        if (!enabled || event.phase!=TickEvent.Phase.START) return;
        tickStart=System.nanoTime();
        if (previousStart!=0) intervals.add(tickStart-previousStart);
        previousStart=tickStart;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void finish(TickEvent.ServerTickEvent event) {
        if (enabled && event.phase==TickEvent.Phase.END) {
            Time.MSPT.end(tickStart);
            tickStart=0;
        }
    }

    private static void reset() {
        tickStart=previousStart=committed=errors=limited=0;
        intervals.clear();
        for (var metric:Time.values()) metric.window.clear();
        for (var packet:Snapshot.values()) packet.built=packet.sent=0;
    }

    @SubscribeEvent public static void stop(ServerStoppedEvent event) { enabled=false; reset(); }

    public static LiteralArgumentBuilder<CommandSourceStack> command() {
        var root=Commands.literal("perf").executes(c->report(c.getSource()));
        for (String action:new String[]{"on","off","reset"}) {
            root.then(Commands.literal(action).executes(c->{
                if (action.equals("reset")) reset();
                else {
                    enabled=action.equals("on");
                    tickStart=previousStart=0;
                }
                c.getSource().sendSuccess(()->Component.literal("Профилирование Utopia • "+action),false);
                return 1;
            }));
        }
        return root;
    }

    private static int report(CommandSourceStack source) {
        var out=new StringBuilder("Utopia perf • ").append(enabled?"on":"off");
        if (intervals.size!=0) out.append(String.format(Locale.ROOT," • TPS %.2f (%d интервалов START → START)",
                1e9/intervals.mean(),intervals.size));
        out.append("\nMSPT по Forge START → END. Вложенные замеры не суммировать.");
        out.append("\nТранзакции • попыток ").append(Time.TRANSACTION.window.count)
                .append(", успешно ").append(committed).append(", ошибок записи ").append(errors)
                .append(", ограничено C2S ").append(limited);
        for (var metric:Time.values()) if (metric.window.size>0)
            out.append('\n').append(metric.window.report(metric.name()));
        out.append("\nСнимки и обновления • собрано / отправлено");
        for (var packet:Snapshot.values()) if (packet.built!=0 || packet.sent!=0)
            out.append('\n').append(packet.name()).append(" • ").append(packet.built).append(" / ").append(packet.sent);
        source.sendSuccess(()->Component.literal(out.toString()),false);
        return 1;
    }
}
