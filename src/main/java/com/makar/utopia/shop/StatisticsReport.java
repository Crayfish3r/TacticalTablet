package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.persistence.player.PlayerStatisticsData.Key;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static com.makar.utopia.persistence.player.PlayerStatisticsData.Key.*;

/** Read-only, incremental server-thread survey. A completed report is a rolling sample, not a simultaneous snapshot. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class StatisticsReport {
    private StatisticsReport(){}
    private record Summary(long start,long end,int registered,int online,int activeDay,int activeWeek,BigInteger cash,BigInteger contracts,BigInteger deaths,BigInteger npcKills) {
        String csv(){return "start_ms,end_ms,registered,online_sampled,active_24h_observed,active_7d_observed,balance_cents,contracts,deaths_observed,npc_kills_observed\n"+start+","+end+","+registered+","+online+","+activeDay+","+activeWeek+","+cash+","+contracts+","+deaths+","+npcKills+"\n";}
        String description(){return "Игроков: "+registered+", онлайн при обходе: "+online+", активны 24ч/7д: "+activeDay+"/"+activeWeek+", баланс (центы): "+cash+", контракты: "+contracts+", смертей: "+deaths+", NPC: "+npcKills+". Завершение выборки (UTC): "+java.time.Instant.ofEpochMilli(end)+"; длительность "+(end-start)+" мс, статистика с начала учёта.";}
    }
    private static final class Job {
        final MinecraftServer server;final long start=System.currentTimeMillis();final Iterator<UUID> ids;final int size;
        int read,online,day,week;BigInteger cash=BigInteger.ZERO,contracts=BigInteger.ZERO,deaths=BigInteger.ZERO,npc=BigInteger.ZERO;
        Job(MinecraftServer server,Map<UUID,String> names){this.server=server;size=names.size();ids=names.keySet().iterator();}
        void one()throws IOException {
            var id=ids.next();var p=server.getPlayerList().getPlayer(id);if(p!=null&&!PlayerWallet.ready(p))throw new IOException("Online profile unavailable during survey");
            var s=PlayerStatisticsView.snapshot(id,p);read++;if(s.online())online++;
            long seen=s.n(LAST_SEEN);if(s.online()||seen>0&&seen>=start-86_400_000L)day++;if(s.online()||seen>0&&seen>=start-604_800_000L)week++;
            cash=cash.add(BigInteger.valueOf(s.cents()));contracts=contracts.add(BigInteger.valueOf(s.completed()));deaths=deaths.add(BigInteger.valueOf(s.n(DEATHS)));
            for(Key k:List.of(BANDIT_KILLS,PIER_KILLS,FACTORY_KILLS,NORTH_KILLS,OTHER_NPC_KILLS))npc=npc.add(BigInteger.valueOf(s.n(k)));
        }
        Summary finish(){return new Summary(start,Math.max(start,System.currentTimeMillis()),size,online,day,week,cash,contracts,deaths,npc);}
    }
    private static Job job;private static Summary last;private static String error;
    static void clear(){job=null;last=null;error=null;}
    static String refresh(MinecraftServer server){if(job!=null)return status();error=null;job=new Job(server,PersistenceRuntime.registeredProfiles());return status();}
    static String status(){return (job!=null?"Обход: "+job.read+"/"+job.size+". ":"")+(error!=null?"Ошибка последнего обхода: "+error+". ":"")+(last==null?"Нет готовой сводки; /utopia stats refresh":last.description());}
    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent e){
        if(e.phase!=TickEvent.Phase.END||job==null||job.server!=e.getServer())return;
        if(!PlayerWallet.namedUsable()){job=null;error="NAME_JSON недоступен";return;}
        try{if(job.ids.hasNext())job.one();if(!job.ids.hasNext()){last=job.finish();job=null;}}
        catch(IOException|RuntimeException ex){PlayerWallet.requireKnownOutcome(ex);Utopia.LOGGER.error("Player statistics survey failed",ex);job=null;error="проверка профиля не пройдена";}
    }
    static String export(MinecraftServer server)throws IOException {
        if(last==null||job!=null||error!=null)throw new IOException("Сначала завершите успешный обход /utopia stats refresh");
        Path dir=server.getWorldPath(LevelResource.ROOT).toRealPath().resolve("data");if(!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS)||!dir.toRealPath().equals(dir))throw new IOException("Unsafe report directory");
        Path file=dir.resolve("utopia-player-statistics.csv");if(Files.exists(file,LinkOption.NOFOLLOW_LINKS)&&!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))throw new IOException("Unsafe report path");
        Path tmp=Files.createTempFile(dir,".utopia-statistics-",".tmp");
        try{try(var channel=FileChannel.open(tmp,StandardOpenOption.WRITE)){var bytes=ByteBuffer.wrap(last.csv().getBytes(StandardCharsets.UTF_8));while(bytes.hasRemaining())channel.write(bytes);channel.force(true);}Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        finally{Files.deleteIfExists(tmp);}return "CSV: "+file.getFileName();
    }
}
