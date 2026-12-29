package com.makar.utopia.shop;

import com.makar.utopia.persistence.player.*;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.util.Objects;

/** Explicit registration entry point, NOT an event subscriber. Never register until the activation
 * gate, online command routing, recovery and launcher authorization have been verified in 04. */
final class Stage03ProfileCommands {
    private Stage03ProfileCommands(){}
    @FunctionalInterface interface Operation{String run(ProfileAdministration.Operator op)throws IOException;}
    static int run(CommandContext<CommandSourceStack> c,Operation action){
        var source=c.getSource();if(!StaffAccess.owner(source)){source.sendFailure(Component.literal("OP4 required"));return 0;}
        try{String result=action.run(new ProfileAdministration.Operator(source.getTextName(),4));source.sendSuccess(()->Component.literal(result),false);return 1;}
        catch(IOException|IllegalArgumentException|IllegalStateException ex){source.sendFailure(Component.literal("Utopia profile operation blocked: "+ex.getMessage()));return 0;}
    }
    private static Nickname nick(CommandContext<CommandSourceStack> c,String key){return new Nickname(StringArgumentType.getString(c,key));}
    static void register(CommandDispatcher<CommandSourceStack> dispatcher,java.util.function.Supplier<ProfileAdministration> provider){
        Objects.requireNonNull(provider);
        var player=Commands.literal("player").requires(StaffAccess::canRead);
        player.then(Commands.literal("info").then(Commands.argument("nick",StringArgumentType.word()).executes(c->StaffAccess.read(c.getSource(),"player.info",StringArgumentType.getString(c,"nick"),()->StatisticsCommands.info(c)))));
        player.then(Commands.literal("validate").requires(StaffAccess::owner).then(Commands.argument("nick",StringArgumentType.word()).executes(c->run(c,op->{provider.get().validate(op,nick(c,"nick"));return "Profile structure valid (not a world-wide integrity check)";}))));
        player.then(Commands.literal("backup").requires(StaffAccess::owner).then(Commands.argument("nick",StringArgumentType.word()).executes(c->run(c,op->{provider.get().backup(op,nick(c,"nick"));return "Verified profile backup";}))));
        player.then(Commands.literal("balance").requires(StaffAccess::owner).then(Commands.literal("set").then(Commands.argument("nick",StringArgumentType.word()).then(Commands.argument("dollars",StringArgumentType.word()).then(Commands.argument("reason",StringArgumentType.greedyString()).executes(c->run(c,op->"Committed txn="+provider.get().balance(op,nick(c,"nick"),ProfileAdministration.parseCents(StringArgumentType.getString(c,"dollars")),StringArgumentType.getString(c,"reason")))))))));
        player.then(Commands.literal("reputation").requires(StaffAccess::owner).then(Commands.literal("set").then(Commands.argument("nick",StringArgumentType.word()).then(Commands.argument("station",StringArgumentType.word()).then(Commands.argument("value",IntegerArgumentType.integer(0)).then(Commands.argument("reason",StringArgumentType.greedyString()).executes(c->run(c,op->"Committed txn="+provider.get().reputation(op,nick(c,"nick"),StringArgumentType.getString(c,"station"),IntegerArgumentType.getInteger(c,"value"),StringArgumentType.getString(c,"reason"))))))))));
        player.then(Commands.literal("rename").requires(StaffAccess::owner).then(Commands.argument("old",StringArgumentType.word()).then(Commands.argument("new",StringArgumentType.word()).executes(c->run(c,op->{var p=provider.get().rename(op,nick(c,"old"),nick(c,"new"));return "DRY-RUN ONLY: profiles changed="+p.profilesChanged()+" scanned="+p.profilesScanned()+"; no files written; full migration required";})))));
        var data=Commands.literal("data").requires(s->s.hasPermission(4)&&PersistenceRuntime.active()&&!PersistenceRuntime.poisoned());
        data.then(Commands.literal("audit").executes(c->run(c,op->"Unresolved administrative intents="+provider.get().audit(op).pending())));
        data.then(Commands.literal("migration").then(Commands.literal("status").executes(c->run(c,op->"NAME_JSON active; audited online/offline adapter; full Forge acceptance required"))));
        dispatcher.register(Commands.literal("utopia").then(player).then(data));
        StatisticsCommands.register(dispatcher,provider);
        StaffCommands.register(dispatcher);
    }
}
