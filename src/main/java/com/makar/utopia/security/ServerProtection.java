package com.makar.utopia.security;

import com.makar.utopia.Utopia;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.GameRules;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Central execution guard: Brigadier merges same-name roots without replacing the first requirement. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class ServerProtection {
    private ServerProtection() {}
    static boolean protectedRoot(String name) {
        return name.equals("utopia") || name.equals("utopiahints") || name.startsWith("utopia:");
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void command(CommandEvent event) {
        var root=event.getParseResults().getContext();
        var source=root.getSource();
        if (source.hasPermission(2)) return;
        // Inspect parsed nodes including redirect contexts; do not rely on user-provided raw prefix.
        for (var ctx=root;ctx!=null;ctx=ctx.getChild()) {
            for (var parsed:ctx.getNodes()) if (protectedRoot(parsed.getNode().getName())) {
                event.setCanceled(true);
                source.sendFailure(Component.literal("Utopia: требуется уровень OP 2 или выше")); return;
            }
        }
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void start(ServerStartingEvent event) {
        var server=event.getServer();
        if (server.isDedicatedServer()) server.getGameRules().getRule(GameRules.RULE_REDUCEDDEBUGINFO).set(true,server);
    }
}
