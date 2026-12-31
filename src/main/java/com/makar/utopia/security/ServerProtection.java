package com.makar.utopia.security;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.StaffAccess;
import com.makar.utopia.shop.StaffPolicy;
import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.commands.CommandSourceStack;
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
    private static boolean contains(CommandNode<CommandSourceStack> branch,CommandNode<CommandSourceStack> target) {
        if (branch==target) return true;
        for (var child:branch.getChildren()) if (contains(child,target)) return true;
        return false;
    }

    private static void deny(CommandEvent event,String message) {
        event.setCanceled(true);
        event.getParseResults().getContext().getSource().sendFailure(Component.literal("Utopia • "+message));
    }

    @SubscribeEvent(priority=EventPriority.HIGH)
    public static void command(CommandEvent event) {
        var parse=event.getParseResults();
        var root=parse.getContext();
        var source=root.getSource();
        var dispatcher=root.getDispatcher().getRoot();
        if (root.getChild()!=null) {
            // Redirects can target the root, a subcommand, or an argument directly.
            var utopia=dispatcher.getChild("utopia");
            for (var ctx=root;ctx!=null;ctx=ctx.getChild()) {
                var target=ctx.getRootNode();
                boolean nested=target!=dispatcher && target!=dispatcher.getChild("execute") && utopia!=null && contains(utopia,target);
                if (nested || !ctx.getNodes().isEmpty() && protectedRoot(ctx.getNodes().get(0).getNode().getName())) {
                    deny(event,"используйте команду напрямую, без перенаправления");
                    return;
                }
            }
            return;
        }

        // A failed .requires() stops the parse before that node. Unparsed text is
        // used only for denial feedback and never grants command access.
        var nodes=root.getNodes();
        if (nodes.isEmpty()) {
            String input=parse.getReader().getRemaining();
            if (input.equals("utopia") || input.startsWith("utopia ")) deny(event,"требуется "+StaffPolicy.required(input));
            return;
        }
        String name=nodes.get(0).getNode().getName();
        if (!protectedRoot(name)) return;
        if (!name.equals("utopia")) {
            if (!StaffAccess.op2(source)) deny(event,"требуется OP2 или выше");
            return;
        }
        for (var parsed:nodes) if (!parsed.getNode().canUse(source)) {
            deny(event,"права изменились. Проверьте роль ADMIN или уровень OP");
            return;
        }
        if (parse.getReader().canRead()) {
            String next=parse.getReader().getRemaining().stripLeading().split(" ",2)[0];
            var hidden=nodes.get(nodes.size()-1).getNode().getChild(next);
            if (hidden!=null && !hidden.canUse(source)) {
                deny(event,"требуется "+StaffPolicy.required(parse.getReader().getString()));
            }
            return;
        }
        if (root.getCommand()==null || StaffAccess.op2(source)) return;
        var path=nodes.stream().map(n->n.getNode().getName()).toList();
        if (!StaffPolicy.delegatedCommand(path)) deny(event,"недостаточно прав ADMIN для этой команды");
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void start(ServerStartingEvent event) {
        var server=event.getServer();
        if (server.isDedicatedServer()) server.getGameRules().getRule(GameRules.RULE_REDUCEDDEBUGINFO).set(true,server);
    }
}
