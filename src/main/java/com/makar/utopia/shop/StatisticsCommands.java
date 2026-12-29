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
        var p=c.getSource().getServer().getPlayerList().getPlayer(id);if(p!=null&&!PlayerWallet.ready(p))throw new IOException("Онлайн-профиль временно недоступен");
        return PlayerStatisticsView.snapshot(id,p);
    }
    private static String list(int page)throws IOException{
        var names=new ArrayList<>(PersistenceRuntime.registeredProfiles().values());names.sort(String.CASE_INSENSITIVE_ORDER);
        int pages=Math.max(1,(names.size()+19)/20);if(page>pages)throw new IOException("Нет такой страницы");int start=(page-1)*20;
        return "Игроков: "+names.size()+", страница "+page+"/"+pages+"\n"+String.join(", ",names.subList(start,Math.min(start+20,names.size())));
    }
    static String info(CommandContext<CommandSourceStack> c)throws IOException{
        var s=snapshot(c);
        var reps=new TreeMap<String,Integer>();for(String station:List.of("HILL","MEDICAL","MARKET"))reps.put(station,s.journal().getInt("rep_"+station));
        return s.name()+" • "+(s.online()?"онлайн":"офлайн")+" • revision="+s.revision()+" • баланс="+Shop.dollars(s.cents())+" • репутация="+reps+"\n"+String.join("\n",PlayerStatisticsView.pages(s).get(0));
    }
    static void register(CommandDispatcher<CommandSourceStack> dispatcher,Supplier<ProfileAdministration> provider){
        var player=Commands.literal("player").requires(StaffAccess::canRead);
        player.then(Commands.literal("list").executes(c->StaffAccess.read(c.getSource(),"player.list","server",()->list(1))).then(Commands.argument("page",IntegerArgumentType.integer(1)).executes(c->StaffAccess.read(c.getSource(),"player.list","server",()->list(IntegerArgumentType.getInteger(c,"page"))))));
        player.then(Commands.literal("stats").then(Commands.argument("nick",StringArgumentType.word()).executes(c->StaffAccess.read(c.getSource(),"player.stats",StringArgumentType.getString(c,"nick"),()->{var s=snapshot(c);var out=new ArrayList<String>();out.add(s.name());PlayerStatisticsView.pages(s).forEach(out::addAll);return String.join("\n",out);})))) ;
        player.then(Commands.literal("contracts").then(Commands.argument("nick",StringArgumentType.word()).executes(c->StaffAccess.read(c.getSource(),"player.contracts",StringArgumentType.getString(c,"nick"),()->{var s=snapshot(c);var active=s.journal().getCompound("active");var names=new TreeSet<>(active.getAllKeys());var out=new ArrayList<String>();out.add("Выполнено по журналу: "+s.completed());for(String id:names){var r=active.getCompound(id);out.add(id+" • step="+r.getInt("step")+" • until="+r.getLong("until"));if(out.size()>=21)break;}return String.join("\n",out);})))) ;
        player.then(Commands.literal("tutorial").then(Commands.argument("nick",StringArgumentType.word()).executes(c->StaffAccess.read(c.getSource(),"player.tutorial",StringArgumentType.getString(c,"nick"),()->{var j=snapshot(c).journal();return "Обучение: "+NewPlayerExperience.status(j)+" • этап="+Delivery.stage(j)+" • сюжет="+StoryRework.phase(j);}))));
        var balance=Commands.literal("balance").requires(StaffAccess::owner);
        for(boolean add:new boolean[]{true,false}){
            balance.then(Commands.literal(add?"add":"remove").then(Commands.argument("nick",StringArgumentType.word())
                .then(Commands.argument("dollars",StringArgumentType.word()).then(Commands.argument("reason",StringArgumentType.greedyString())
                .executes(c->run(c,op->"Committed txn="+provider.get().adjustBalance(op,nick(c),ProfileAdministration.parseCents(StringArgumentType.getString(c,"dollars")),add,StringArgumentType.getString(c,"reason"))))))));
        }
        player.then(balance);
        var stats=Commands.literal("stats").requires(StaffAccess::canRead);
        stats.then(Commands.literal("server").executes(c->StaffAccess.read(c.getSource(),"stats.server","server",()->StatisticsReport.status())));
        stats.then(Commands.literal("refresh").executes(c->StaffAccess.read(c.getSource(),"stats.refresh","server",()->StatisticsReport.refresh(c.getSource().getServer()))));
        stats.then(Commands.literal("export").requires(StaffAccess::owner).executes(c->run(c,op->StatisticsReport.export(c.getSource().getServer()))));
        dispatcher.register(Commands.literal("utopia").then(player).then(stats));
    }
}
