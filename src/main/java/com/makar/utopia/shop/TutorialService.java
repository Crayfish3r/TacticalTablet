package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.tutorial.TutorialRules;
import com.makar.utopia.tutorial.TutorialRules.Step;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.util.Map;

/** Cosmetic progress in the existing player journal; no new world file or polling on the server. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class TutorialService {
    private static final String KEY="tutorial055";
    private TutorialService() {}
    static boolean available(ServerPlayer p) {
        return Contracts.eligible(p) && !p.isCreative() && PlayerWallet.ready(p);
    }
    private static boolean enabled(CompoundTag journal) {
        var hints=journal.getCompound(KEY);
        return hints.contains("enabled",Tag.TAG_BYTE)?hints.getBoolean("enabled"):
                Delivery.stage(journal)!=DeliveryRules.Stage.END;
    }
    private static int done(CompoundTag journal) { return journal.getCompound(KEY).getInt("done"); }
    static boolean introDone(CompoundTag journal) { return TutorialRules.introDone(done(journal)); }
    static void complete(CompoundTag journal) {
        write(journal,false,done(journal)); Waypoints.clearTrainingPins(journal);
    }
    private static void write(CompoundTag journal,boolean enabled,int done) {
        var hints=journal.getCompound(KEY).copy();
        hints.putBoolean("enabled",enabled);
        hints.putInt("done",done);
        journal.put(KEY,hints);
    }
    static void sync(ServerPlayer p) {
        if (!available(p)) { TutorialNetwork.send(p,false,false,0); return; }
        var journal=PlayerWallet.journal(p);
        TutorialNetwork.send(p,true,enabled(journal),done(journal)&TutorialRules.ALL);
    }
    static void receive(ServerPlayer p,int observed) {
        if (!available(p)) { sync(p); return; }
        var current=PlayerWallet.journal(p);
        if (observed!=0 && enabled(current)) {
            int next=TutorialRules.mergeClient(done(current),observed);
            if (next!=done(current)) {
                var journal=current.copy();
                write(journal,true,next);
                boolean removed=introDone(journal) && Waypoints.clearTrainingPins(journal);
                // No notification or market change. Only publish a committed journal.
                if (!TransactionService.commit(p,Map.of(),PlayerWallet.balance(p),journal,null).ok()) {
                    sync(p); return;
                }
                if (removed) Waypoints.sync(p);
            }
        }
        // On failure this returns the unchanged state, so the client retains and retries the pending bits.
        sync(p);
    }
    /** Use on a working journal inside an already validated server transaction. */
    static boolean observeServer(CompoundTag journal,Step step) {
        if (step.client || !enabled(journal) || TutorialRules.done(done(journal),step)) return false;
        write(journal,true,done(journal)|step.bit);
        return true;
    }
    static boolean needs(ServerPlayer p,Step step) {
        if (!available(p)) return false;
        var journal=PlayerWallet.journal(p);
        return enabled(journal) && !TutorialRules.done(done(journal),step);
    }
    /** Post-action, cosmetic only. At most one extra journal save per newly learned action. */
    public static void observed(ServerPlayer p,Step step) {
        if (!available(p)) return;
        var current=PlayerWallet.journal(p);
        if (!enabled(current) || TutorialRules.done(done(current),step)) return;
        var journal=current.copy();
        if (observeServer(journal,step)
                && TransactionService.commit(p,Map.of(),PlayerWallet.balance(p),journal,null).ok()) sync(p);
    }
    /** ModernDamage may use a custom action; only a genuine vanilla finish event is counted here. */
    @SubscribeEvent public static void medicine(net.minecraftforge.event.entity.living.LivingEntityUseItemEvent.Finish event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        var id=net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(event.getItem().getItem());
        if (id!=null && id.toString().equals("moderndamage:israeli_bandage")) observed(p,Step.MED_USE);
    }
    @SubscribeEvent public static void commands(RegisterCommandsEvent event) {
        // All Utopia command roots are administrative on the public server.
        event.getDispatcher().register(Commands.literal("utopiahints").requires(StaffAccess::op2)
                .executes(c->setting(c.getSource(),null))
                .then(Commands.literal("status").executes(c->setting(c.getSource(),null)))
                .then(Commands.literal("on").executes(c->setting(c.getSource(),true)))
                .then(Commands.literal("off").executes(c->setting(c.getSource(),false))));
    }
    private static int setting(CommandSourceStack source,Boolean requested) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if(!StaffAccess.requireOp2(source))return 0;
        var p=source.getPlayerOrException();
        if (!available(p)) {
            source.sendFailure(Component.literal("Подсказки доступны в Лесецке в режиме выживания или приключений.")); return 0;
        }
        var journal=PlayerWallet.journal(p);
        if (requested!=null && (!journal.getCompound(KEY).contains("enabled",Tag.TAG_BYTE) || requested!=enabled(journal))) {
            var next=journal.copy();
            write(next,requested,done(journal));
            if (!TransactionService.commit(p,Map.of(),PlayerWallet.balance(p),next,null).ok()) {
                source.sendFailure(Component.literal("Не удалось сохранить настройку подсказок.")); return 0;
            }
        }
        sync(p);
        var saved=PlayerWallet.journal(p);
        source.sendSuccess(()->Component.literal("Подсказки: "+(enabled(saved)?"включены":"выключены")+
                " • освоено "+TutorialRules.completed(done(saved))+"/"+TutorialRules.COUNT),false);
        return 1;
    }
}
