package com.makar.utopia.shop;

import com.makar.utopia.persistence.player.PaymentHistory;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

import java.io.IOException;
import java.time.Instant;
import java.util.*;

/** Explicit staff capabilities only. No raw selectors, arbitrary NBT, command execution or OP mutation. */
final class StaffCommands {
    private StaffCommands(){}
    private static String nick(CommandContext<CommandSourceStack> c){return StringArgumentType.getString(c,"nick");}
    private static ServerPlayer online(CommandContext<CommandSourceStack> c)throws IOException {
        var b=StaffAccess.binding(nick(c));var p=c.getSource().getServer().getPlayerList().getPlayer(b.vanillaId());
        if(!StaffAccess.verified(p))throw new IOException("Игрок не в доступной онлайн-сессии");return p;
    }
    private static String locate(CommandContext<CommandSourceStack> c)throws IOException {
        var p=online(c);return String.format(Locale.ROOT,"%s • %s • X %.2f Y %.2f Z %.2f%s",p.getGameProfile().getName(),
                p.serverLevel().dimension().location(),p.getX(),p.getY(),p.getZ(),StaffMode.active(p)?" • наблюдение":"");
    }
    private static String item(ItemStack stack){
        if(stack.isEmpty())return "—";
        return String.valueOf(ForgeRegistries.ITEMS.getKey(stack.getItem()))+" ×"+stack.getCount()
                +(stack.isDamageableItem()?" • "+(stack.getMaxDamage()-stack.getDamageValue())+"/"+stack.getMaxDamage():"");
    }
    private static String inventory(CommandContext<CommandSourceStack> c)throws IOException {
        var p=online(c);var inv=p.getInventory();var rows=new ArrayList<String>();
        rows.add(p.getGameProfile().getName()+" • инвентарь только для чтения (онлайн)");
        for(int i=0;i<Math.min(41,inv.getContainerSize());i++){
            var stack=inv.getItem(i);if(stack.isEmpty())continue;
            String slot=switch(i){case 36->"Ботинки";case 37->"Поножи";case 38->"Нагрудник";case 39->"Шлем";case 40->"Вторая рука";default->"Слот "+i;};
            rows.add(slot+": "+item(stack));
        }
        rows.add("Курсор: "+item(p.containerMenu.getCarried()));return String.join("\n",rows);
    }
    private static String payments(CommandContext<CommandSourceStack> c)throws IOException {
        var b=StaffAccess.binding(nick(c));var profile=PlayerWallet.offlineProfile(b.vanillaId());var rows=new ArrayList<String>();
        rows.add(profile.username().spelling()+" • последние сохранённые переводы (до 20, без комментариев)");
        for(var p:PaymentHistory.read(profile))rows.add(Instant.ofEpochMilli(p.time())+" • "+(p.incoming()?"+":"−")+Shop.dollars(p.cents())+" • "+p.peer().spelling());
        if(rows.size()==1)rows.add("Нет записей");return String.join("\n",rows);
    }
    private static int role(CommandContext<CommandSourceStack> c,boolean add,String reason){
        var source=c.getSource();if(!StaffAccess.canManage(source)){source.sendFailure(Component.literal("Требуется OP4 и исправное хранилище ролей"));return 0;}
        try{String message=StaffAccess.change(source,nick(c),add,reason);source.sendSuccess(()->Component.literal(message),false);return 1;}
        catch(IOException|IllegalArgumentException|IllegalStateException ex){source.sendFailure(Component.literal("Utopia staff: "+ex.getMessage()));return 0;}
    }
    static void register(CommandDispatcher<CommandSourceStack> dispatcher){
        // This node has both read-only branches and OP4 branches; check each branch as well as runtime.
        var staff=Commands.literal("staff").requires(s->StaffAccess.canStaff(s)||StaffAccess.canStop(s));
        for(boolean add:new boolean[]{true,false})staff.then(Commands.literal(add?"add":"remove").requires(StaffAccess::canManage)
                .then(Commands.argument("nick",StringArgumentType.word()).executes(c->role(c,add,"manual"))
                        .then(Commands.argument("reason",StringArgumentType.greedyString()).executes(c->role(c,add,StringArgumentType.getString(c,"reason"))))));
        staff.then(Commands.literal("list").requires(StaffAccess::canManage).executes(c->StaffAccess.staff(c.getSource(),"staff.list","server",()->StaffAccess.list(c.getSource()))));
        staff.then(Commands.literal("info").requires(StaffAccess::canManage).then(Commands.argument("nick",StringArgumentType.word())
                .executes(c->StaffAccess.staff(c.getSource(),"staff.info",nick(c),()->StaffAccess.info(c.getSource(),nick(c))))));
        staff.then(Commands.literal("inventory").requires(StaffAccess::canStaff).then(Commands.argument("nick",StringArgumentType.word())
                .executes(c->StaffAccess.staff(c.getSource(),"staff.inventory",nick(c),()->inventory(c)))));
        staff.then(Commands.literal("locate").requires(StaffAccess::canStaff).then(Commands.argument("nick",StringArgumentType.word())
                .executes(c->StaffAccess.staff(c.getSource(),"staff.locate",nick(c),()->locate(c)))));
        staff.then(Commands.literal("payments").requires(StaffAccess::canStaff).then(Commands.argument("nick",StringArgumentType.word())
                .executes(c->StaffAccess.staff(c.getSource(),"staff.payments",nick(c),()->payments(c)))));
        staff.then(Commands.literal("watch").requires(StaffAccess::canWatch).then(Commands.argument("nick",StringArgumentType.word())
                .executes(c->StaffAccess.staff(c.getSource(),"staff.watch",nick(c),()->StaffMode.begin(c.getSource(),online(c))))));
        staff.then(Commands.literal("stop").requires(StaffAccess::canStop).executes(c->{
            if(!StaffAccess.canStop(c.getSource())||!(c.getSource().getEntity() instanceof ServerPlayer p)){
                c.getSource().sendFailure(Component.literal("Нет активного наблюдения для этой сессии"));return 0;
            }
            return StaffMode.finish(p,"MANUAL_STOP")?1:0;
        }));
        dispatcher.register(StaffAccess.root().then(staff));
    }
}
