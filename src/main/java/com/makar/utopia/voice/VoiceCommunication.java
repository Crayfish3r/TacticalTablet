package com.makar.utopia.voice;

import com.makar.utopia.shop.StaffAccess;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.PersistenceRuntime;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Dedicated-server hints and read-only diagnostics. No custom voice packets, no profile writes.
 * All player queries are server-thread only; no voice-thread Minecraft access. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class VoiceCommunication {
    private static final int CHECK_DELAY=400;
    private static final Map<UUID,Integer> pending=new HashMap<>();
    private static boolean policyChecked, errorLogged;
    private VoiceCommunication() {}
    private static boolean installed(){return ModList.get().isLoaded("voicechat");}
    private static boolean eligible(ServerPlayer p){
        return p.server.isDedicatedServer()&&p.server.isSameThread()&&!(p instanceof FakePlayer)
                &&p.connection!=null&&!p.hasDisconnected()&&p.server.getPlayerList().getPlayer(p.getUUID())==p
                &&PersistenceRuntime.sessionReady(p);
    }
    private static void report(Throwable error){
        if(!errorLogged){errorLogged=true;Utopia.LOGGER.warn("Utopia voice diagnostics failed; voice API unavailable",error);}
    }
    private static VoiceAccess.Status status(ServerPlayer p){
        if(!installed())return VoiceAccess.Status.MOD_ABSENT;
        try{return VoiceAccess.status(p.getUUID());}
        catch(RuntimeException|LinkageError ex){report(ex);return VoiceAccess.Status.API_ERROR;}
    }
    private static Component message(VoiceAccess.Status s){
        return Component.literal(switch(s){
            case MOD_ABSENT -> "Связь • голосовой мод на сервере не установлен.";
            case UNAVAILABLE, API_ERROR -> "Связь • голосовой сервис недоступен. Сообщите администрации.";
            case UNKNOWN -> "Связь • состояние пока не определено. Откройте меню голосового чата и проверьте /utopia voice status.";
            case NOT_INSTALLED -> "Связь • клиент не подтвердил наличие совместимого Simple Voice Chat. Проверьте сборку.";
            case DISCONNECTED -> "Связь • нет голосового подключения. Проверьте значок связи и настройки; при необходимости сообщите администрации (UDP).";
            case DISABLED -> "Связь • голосовой чат отключён в настройках клиента. Включите его при желании.";
            case CONNECTED -> "Связь • голосовое подключение установлено. Проверка микрофона и звука — в меню голосового чата.";
        });
    }
    /** Invoked after successful acknowledgement of the existing first-login welcome. */
    public static void tutorialHint(ServerPlayer p){
        if(!eligible(p)||!installed())return;
        p.sendSystemMessage(Component.literal("Связь • голоса слышны поблизости. Откройте меню голосового чата (по умолчанию V), назначьте клавиши разговора и шёпота. Микрофон не обязателен для обучения."));
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void login(PlayerEvent.PlayerLoggedInEvent event){
        if(event.getEntity() instanceof ServerPlayer p&&eligible(p)&&installed())
            pending.put(p.getUUID(),p.server.getTickCount()+CHECK_DELAY);
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event){
        if(event.getEntity() instanceof ServerPlayer p&&p.server.isSameThread())pending.remove(p.getUUID());
    }
    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent event){
        if(event.phase!=TickEvent.Phase.END)return;
        var server=event.getServer();
        if(!server.isDedicatedServer()||!server.isSameThread())return;
        int now=server.getTickCount();
        if(now%20!=0)return;
        // SVC and Forge startup callbacks may run in different order. Check after startup.
        if(!policyChecked&&now>=CHECK_DELAY){
            policyChecked=true;
            if(!installed())Utopia.LOGGER.warn("Utopia voice release profile: Simple Voice Chat is not installed");
            else if(!VoiceAccess.active())Utopia.LOGGER.warn("Utopia voice release profile: SVC server API unavailable; inspect voicechat startup log");
            else try{
                var differences=VoiceAccess.differences();
                if(differences.isEmpty())Utopia.LOGGER.info("Utopia voice release profile verified: 25/5 blocks, proximity only");
                else Utopia.LOGGER.warn("Utopia voice config differs from release profile: {}",differences);
            }catch(RuntimeException|LinkageError ex){report(ex);}
        }
        if(pending.isEmpty())return;
        for(var it=pending.entrySet().iterator();it.hasNext();){
            var entry=it.next();
            // Tick-count subtraction handles int wrap for short deadlines.
            if(now-entry.getValue()<0)continue;
            var p=server.getPlayerList().getPlayer(entry.getKey());
            it.remove();
            if(p==null||!eligible(p))continue;
            var state=status(p);
            if(state!=VoiceAccess.Status.CONNECTED)p.sendSystemMessage(message(state));
        }
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event){
        pending.clear();policyChecked=false;errorLogged=false;
    }
    @SubscribeEvent public static void commands(RegisterCommandsEvent event){
        var voice=Commands.literal("voice").requires(StaffAccess::op2);
        voice.then(Commands.literal("status").executes(c->{
            if(!StaffAccess.requireOp2(c.getSource()))return 0;
            var p=c.getSource().getPlayerOrException();
            if(!eligible(p)){c.getSource().sendFailure(Component.literal("Связь • проверка доступна подключённому игроку на сервере."));return 0;}
            var state=status(p);
            c.getSource().sendSuccess(()->message(state),false);
            return state==VoiceAccess.Status.CONNECTED?1:0;
        }));
        voice.then(Commands.literal("policy").requires(StaffAccess::op4).executes(c->{
            var source=c.getSource();
            if(!StaffAccess.requireOp4(source))return 0;
            if(!installed()||!VoiceAccess.active()){source.sendFailure(Component.literal("Voice API unavailable"));return 0;}
            try{
                var differences=VoiceAccess.differences();
                if(!differences.isEmpty()){source.sendFailure(Component.literal("Voice release profile differs: "+String.join(", ",differences)));return 0;}
                source.sendSuccess(()->Component.literal("Voice release profile OK (config only; UDP/audio require live test)"),false);return 1;
            }catch(RuntimeException|LinkageError ex){report(ex);source.sendFailure(Component.literal("Voice policy check failed"));return 0;}
        }));
        event.getDispatcher().register(StaffAccess.root().then(voice));
    }
}
