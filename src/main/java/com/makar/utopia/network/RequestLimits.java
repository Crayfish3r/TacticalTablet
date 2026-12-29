package com.makar.utopia.network;

import com.makar.utopia.Performance;
import com.makar.utopia.Utopia;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Server-thread token buckets. One token per period in game ticks, up to burst tokens.
 * Applied after Forge dispatch, before expensive validation, state copies or I/O. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class RequestLimits {
    public enum Action {
        TRADE(5,3), CONTRACT(3,1), TRACK(3,1), DIALOGUE(2,4), TRAINING(3,3), RADIO(4,2),
        ROSTER_OPEN(6,3), ROSTER_CLOSE(2,4), RESYNC(20,1), BOARD_OPEN(6,3),
        MESSAGE(6,1), FRIEND(6,1), WAYPOINT(3,1), SAFE(5,1), ECONOMY(20,1), TUTORIAL(20,2), STORY(5,2),
        PEOPLE_PROFILE(6,2), PIN_SHARE(40,2), PIN_DECISION(6,2),
        SOS_SEND(40,1), SOS_DECISION(6,2), SOS_LIST(15,2),
        MONEY_ASK(40,1), MONEY_PREVIEW(10,2), MONEY_CONFIRM(10,1), MONEY_VIEW(8,2);

        private final int period,capacity;
        Action(int period,int burst) { this.period=period; capacity=period*burst; }
    }

    private static final Map<UUID,EnumMap<Action,Bucket>> clients=new HashMap<>();
    private static final class Bucket {
        int tick,credit;
        Bucket(int tick,int credit) { this.tick=tick; this.credit=credit; }
    }
    private RequestLimits() {}

    public static boolean allow(ServerPlayer player,Action action) {
        if (player==null || com.makar.utopia.shop.StaffMode.active(player) || player.server.getPlayerList().getPlayer(player.getUUID())!=player) return false;
        int now=player.server.getTickCount();
        var buckets=clients.computeIfAbsent(player.getUUID(),id->new EnumMap<>(Action.class));
        var bucket=buckets.get(action);
        if (bucket==null) {
            bucket=new Bucket(now,action.capacity);
            buckets.put(action,bucket);
        }
        int elapsed=now-bucket.tick;
        if (elapsed!=0) {
            bucket.credit=elapsed<0 || elapsed>=action.capacity?action.capacity:
                    Math.min(action.capacity,bucket.credit+elapsed);
            bucket.tick=now;
        }
        if (bucket.credit<action.period) {
            Performance.limited();
            return false;
        }
        bucket.credit-=action.period;
        return true;
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clients.remove(player.getUUID());
    }

    @SubscribeEvent public static void stop(ServerStoppedEvent event) { clients.clear(); }
}
