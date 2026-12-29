package com.makar.utopia.shop;

import com.makar.utopia.persistence.player.Nickname;
import com.makar.utopia.persistence.player.ProfileAdministration;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import java.io.IOException;
import java.util.*;
import java.util.function.Supplier;

/** OP4 only. Never resolve a supplied nickname to an invented UUID. */
final class StatisticsCommands {
    private StatisticsCommands(){}
    private static boolean allowed(CommandSourceStack s){return s.hasPermission(4)&&PersistenceRuntime.active()&&!PersistenceRuntime.poisoned()&&PlayerWallet.namedUsable();}
    private static int run(CommandContext<CommandSourceStack> c,Stage03ProfileCommands.Operation op){if(!allowed(c.getSource())){c.getSource().sendFailure(Component.literal("NAME_JSON / OP4 required"));return 0;}return Stage03ProfileCommands.run(c,op);}
    private static Nickname nick(CommandContext<CommandSourceStack> c){return new Nickname(StringArgumentType.getString(c,"nick"));}
    private static PlayerStatisticsView.Snapshot snapshot(CommandContext<CommandSourceStack> c)throws IOException{
        var binding=PlayerWallet.identities().byName(nick(c));var id=binding.vanillaId();
        if(!PersistenceRuntime.registeredProfiles().containsKey(id))throw new IOException("Профиль не зарегистрирован");
        var p=c.getSource().getServer().getPlayerList().getPlayer(id);if(p!=null&&!PlayerWallet.ready(p))p=null;
        return PlayerStatisticsView.snapshot(id,p);
    }
    private static String list(int page)throws IOException{
        var names=new ArrayList<>(PersistenceRuntime.registeredProfiles().values());names.sort(String.CASE_INSENSITIVE_ORDER);
        int pages=Math.max(1,(names.size()+19)/20);if(page>pages)throw new IOException("Нет такой страницы");int start=(page-1)*20;
        return "Игроков: "+names.size()+", страница "+page+"/"+pages+"\n"+String.join(", ",names.subList(start,Math.min(start+20,names.size())));
    }
    static String info(CommandContext<CommandSourceStack> c,ProfileAdministration provider,ProfileAdministration.Operator op)throws IOException{
        var p=provider.info(op,nick(c));var s=snapshot(c);
        return p.username()+" • "+(p.online()?"онлайн":"офлайн")+" • revision="+p.revision()+" • баланс="+Shop.dollars(p.balanceCents())+" • репутация="+p.reputation()+"\n"+String.join("\n",PlayerStatisticsView.pages(s).get(0));
    }
    static void register(CommandDispatcher<CommandSourceStack> dispatcher,Supplier<ProfileAdministration> provider){
        var player=Commands.literal("player").requires(StatisticsCommands::allowed);
        player.then(Commands.literal("list").executes(c->run(c,op->list(1))).then(Commands.argument("page",IntegerArgumentType.integer(1)).executes(c->run(c,op->list(IntegerArgumentType.getInteger(c,"page"))))));
        player.then(Commands.literal("stats").then(Commands.argument("nick",StringArgumentType.word()).executes(c->run(c,op->{var s=snapshot(c);var out=new ArrayList<String>();out.add(s.name());PlayerStatisticsView.pages(s).forEach(out::addAll);return String.join("\n",out);})))) ;
        player.then(Commands.literal("contracts").then(Commands.argument("nick",StringArgumentType.word()).executes(c->run(c,op->{var s=snapshot(c);var active=s.journal().getCompound("active");var names=new TreeSet<>(active.getAllKeys());var out=new ArrayList<String>();out.add("Выполнено по журналу: "+s.completed());for(String id:names){var r=active.getCompound(id);out.add(id+" • step="+r.getInt("step")+" • until="+r.getLong("until"));if(out.size()>=21)break;}return String.join("\n",out);})))) ;
        player.then(Commands.literal("tutorial").then(Commands.argument("nick",StringArgumentType.word()).executes(c->run(c,op->{var j=snapshot(c).journal();return "Обучение: "+NewPlayerExperience.status(j)+" • этап="+Delivery.stage(j)+" • сюжет="+StoryRework.phase(j);}))));
        var balance=Commands.literal("balance");
        for(boolean add:new boolean[]{true,false}){
            balance.then(Commands.literal(add?"add":"remove").then(Commands.argument("nick",StringArgumentType.word())
                .then(Commands.argument("dollars",StringArgumentType.word()).then(Commands.argument("reason",StringArgumentType.greedyString())
                .executes(c->run(c,op->"Committed txn="+provider.get().adjustBalance(op,nick(c),ProfileAdministration.parseCents(StringArgumentType.getString(c,"dollars")),add,StringArgumentType.getString(c,"reason"))))))));
        }
        player.then(balance);
        var stats=Commands.literal("stats").requires(StatisticsCommands::allowed);
        stats.then(Commands.literal("server").executes(c->run(c,op->StatisticsReport.status())));
        stats.then(Commands.literal("refresh").executes(c->run(c,op->StatisticsReport.refresh(c.getSource().getServer()))));
        stats.then(Commands.literal("export").executes(c->run(c,op->StatisticsReport.export(c.getSource().getServer()))));
        dispatcher.register(Commands.literal("utopia").then(player).then(stats));
    }
}
