package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.CityBoundaries;
import com.makar.utopia.persistence.player.StaffCheckpoint;
import com.makar.utopia.persistence.player.TransactionCoordinator;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityTravelToDimensionEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;
import java.util.*;

/** Controlled, reversible spectator session. Marker and vanilla generation commit together via
 * existing WAL. No OP promotion, copied inventory, or separate authoritative player save. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class StaffMode {
    private static final class Active {
        final ServerPlayer player; final StaffCheckpoint checkpoint;
        boolean restoring; int deniedAt; boolean deniedOnce;
        Active(ServerPlayer player,StaffCheckpoint checkpoint){this.player=player;this.checkpoint=checkpoint;}
    }
    private static final Map<UUID,Active> watchers=new HashMap<>();
    private StaffMode(){}
    /** Server thread only; no profile I/O or gameplay object traversal. */
    public static boolean active(ServerPlayer p){return p!=null&&p.server.isSameThread()&&watchers.containsKey(p.getUUID());}
    private static void publish(){StaffPolicy.publishWatchers(watchers.keySet());}
    static void clear(){watchers.clear();publish();}
    static void rebind(ServerPlayer oldPlayer,ServerPlayer newPlayer){
        var a=watchers.get(oldPlayer.getUUID());
        if(a!=null&&a.player==oldPlayer){watchers.put(newPlayer.getUUID(),new Active(newPlayer,a.checkpoint));publish();}
    }
    static void left(ServerPlayer p){
        var a=watchers.get(p.getUUID());
        if(a!=null&&a.player==p){
            // Keep the durable checkpoint. A disconnected player cannot continue gameplay;
            // recovery on next login does not depend on the still-existing role.
            StaffAccess.lifecycle(p,"WATCH_SUSPEND",a.checkpoint.target().toString(),"LOGOUT");
            watchers.remove(p.getUUID());publish();
        }
        StaffAccess.left(p);
    }
    static boolean valid(CompoundTag journal){
        if(!journal.contains(StaffCheckpoint.KEY))return true;
        if(!journal.contains(StaffCheckpoint.KEY,Tag.TAG_STRING))return false;
        try{StaffCheckpoint.decode(journal.getString(StaffCheckpoint.KEY));return true;}catch(IllegalArgumentException ex){return false;}
    }
    private static StaffCheckpoint checkpoint(ServerPlayer p,CompoundTag journal)throws IOException {
        if(!valid(journal))throw new IOException("Malformed staff return checkpoint");
        if(!journal.contains(StaffCheckpoint.KEY))return null;
        var cp=StaffCheckpoint.decode(journal.getString(StaffCheckpoint.KEY));
        if(!p.getUUID().equals(cp.owner()))throw new IOException("Staff checkpoint owner mismatch");
        return cp;
    }
    private static void commit(ServerPlayer p,CompoundTag journal)throws IOException {
        if(!PlayerWallet.namedUsable()||!NamedPlayerTransactions.adminIdle()||!Market.consistent(p))throw new IOException("Staff checkpoint transaction unavailable");
        var expected=PlayerWallet.jsonSnapshot(p);
        if(PlayerWallet.commitJson(p,expected,Map.of(),expected.balanceCents(),journal,UUID.randomUUID(),Map.of(),()->{})!=TransactionCoordinator.Outcome.COMMITTED)
            throw new IOException("Staff checkpoint commit not confirmed");
    }
    private static boolean targetReady(ServerPlayer watcher,ServerPlayer target){
        return target!=watcher && StaffAccess.verified(target) && target.isAlive() && !target.isSpectator()
                && !active(target) && watcher.serverLevel()==target.serverLevel();
    }
    static String begin(CommandSourceStack source,ServerPlayer target)throws IOException {
        if(!StaffAccess.canWatch(source)||!(source.getEntity() instanceof ServerPlayer p))throw new IOException("Verified ADMIN/OP4 player required");
        if(active(p)||!p.isAlive()||p.isSpectator()||p.isCreative()||!p.onGround()||p.isPassenger()||p.isVehicle()
                ||p.isSleeping()||p.isUsingItem()||p.isOnFire()||p.isInWaterOrBubble()||p.isFallFlying()
                ||!p.getShoulderEntityLeft().isEmpty()||!p.getShoulderEntityRight().isEmpty()
                ||p.containerMenu!=p.inventoryMenu||!p.inventoryMenu.getCarried().isEmpty())
            throw new IOException("Нужен обычный живой игрок на земле, вне контейнера, без транспорта, с пустым курсором");
        if(!targetReady(p,target))throw new IOException("Цель должна быть онлайн, жива и в том же измерении");
        var j=PlayerWallet.journal(p);if(checkpoint(p,j)!=null)throw new IOException("Незавершённое наблюдение: требуется восстановление");
        var b=PlayerWallet.boundary(p);
        if(b.getBoolean("utopiaPendingHillSpawn")||b.getBoolean("utopiaPendingDeathKit")||!CityBoundaries.prepareStaffWatch(p))
            throw new IOException("Наблюдение доступно только с безопасной позиции на Холме вне боя и незавершённого возрождения");
        var cp=new StaffCheckpoint(UUID.randomUUID(),p.getUUID(),target.getUUID(),p.serverLevel().dimension().location().toString(),
                p.getX(),p.getY(),p.getZ(),p.getYRot(),p.getXRot(),p.gameMode.getGameModeForPlayer().getName());
        // Preflight audit before changing the player. A failure cannot enter spectator.
        StaffAccess.auditWatch(source,"WATCH_START",target.getGameProfile().getName()+"/"+target.getUUID(),cp.token().toString());
        j.putString(StaffCheckpoint.KEY,cp.encode());commit(p,j);
        var a=new Active(p,cp);watchers.put(p.getUUID(),a);publish();
        try {
            p.setDeltaMovement(Vec3.ZERO);p.fallDistance=0;
            p.setGameMode(GameType.SPECTATOR);
            if(!p.isSpectator())throw new IOException("Spectator transition was refused");
            p.setCamera(target);
            if(p.getCamera()!=target||p.serverLevel()!=target.serverLevel())throw new IOException("Camera transition was refused");
            StaffAccess.lifecycle(p,"WATCH_START",cp.token()+"/"+cp.target(),"ACTIVE");
            p.server.getCommands().sendCommands(p);
        }catch(IOException|RuntimeException ex){
            // Marker is already durable: restore instead of granting a partial observer session.
            finish(p,"START_FAILED");throw new IOException("Не удалось начать наблюдение",ex);
        }
        return "Наблюдение за "+target.getGameProfile().getName()+" • Shift или /utopia staff stop — вернуться";
    }
    /** Invoked by NAME_JSON login after wallet attach, before ordinary gameplay listeners. */
    static void recover(ServerPlayer p){
        try {
            var cp=checkpoint(p,PlayerWallet.journal(p));if(cp==null)return;
            watchers.put(p.getUUID(),new Active(p,cp));publish();
            finish(p,"LOGIN_RECOVERY");
        }catch(IOException|RuntimeException ex){throw PersistenceRuntime.fatal(ex);}
    }
    static boolean finish(ServerPlayer p,String reason){
        var a=watchers.get(p.getUUID());if(a==null)return true;
        final CompoundTag j;final StaffCheckpoint cp;final net.minecraft.server.level.ServerLevel level;final Vec3 origin,destination;
        try {
            j=PlayerWallet.journal(p);cp=checkpoint(p,j);
            if(cp==null||!cp.equals(a.checkpoint)||a.player!=p)throw new IOException("Staff return checkpoint/session mismatch");
            // Vanilla spectators can open a read-only container. Do not remove any cursor item.
            if(!p.isAlive()||!p.containerMenu.getCarried().isEmpty()||!p.inventoryMenu.getCarried().isEmpty())throw new IOException("Unsafe watcher restoration state");
            if(p.containerMenu!=p.inventoryMenu)p.closeContainer();
            if(p.containerMenu!=p.inventoryMenu)throw new IOException("Watcher container could not close");
            var key=ResourceKey.create(Registries.DIMENSION,new ResourceLocation(cp.dimension()));
            level=p.server.getLevel(key);if(level==null)throw new IOException("Staff origin dimension unavailable");
            origin=new Vec3(cp.x(),cp.y(),cp.z());destination=CityBoundaries.staffReturnPoint(level,p,origin);
            if(destination==null)throw new IOException("No safe Hill return point for watcher; checkpoint retained");
        }catch(IOException|RuntimeException ex){
            PlayerWallet.requireKnownOutcome(ex);
            // A blocked preflight is not a partial WAL commit. Keep the durable marker and
            // disconnect only this player. No gameplay resumes at the observed location.
            Utopia.LOGGER.error("Staff restoration blocked for {}; repair Hill/origin before reconnect",p.getUUID(),ex);
            StaffAccess.lifecycle(p,"WATCH_STOP",a.checkpoint.token()+"/"+a.checkpoint.target(),"RECOVERY_BLOCKED");
            p.connection.disconnect(Component.literal("Utopia: точка возврата недоступна. Наблюдение сохранено; обратитесь к владельцу сервера."));
            return false;
        }
        try {
            a.restoring=true;
            p.setCamera(p);p.setDeltaMovement(Vec3.ZERO);p.fallDistance=0;
            p.teleportTo(level,destination.x,destination.y,destination.z,cp.yaw(),cp.pitch());
            if(p.serverLevel()!=level||p.distanceToSqr(destination)>0.01)throw new IOException("Staff return teleport refused");
            var mode=cp.mode().equals("adventure")?GameType.ADVENTURE:GameType.SURVIVAL;
            if(p.gameMode.getGameModeForPlayer()!=mode)p.setGameMode(mode);
            if(p.gameMode.getGameModeForPlayer()!=mode)throw new IOException("Original game mode restoration refused");
            p.setDeltaMovement(Vec3.ZERO);p.fallDistance=0;
            j.remove(StaffCheckpoint.KEY);commit(p,j);
            watchers.remove(p.getUUID());publish();
        }catch(IOException|RuntimeException ex){
            // Do not continue with a partially restored survival entity or consume the marker.
            // The profile/vanilla pair remains recoverable through the existing WAL.
            throw PersistenceRuntime.fatal(ex);
        }
        StaffAccess.lifecycle(p,"WATCH_STOP",cp.token()+"/"+cp.target(),reason);
        if(!p.hasDisconnected()){
            p.server.getCommands().sendCommands(p);
            p.sendSystemMessage(Component.literal("Наблюдение завершено • "+(origin.equals(destination)?"исходная позиция восстановлена":"безопасная точка Холма восстановлена")));
        }
        return true;
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void tick(TickEvent.ServerTickEvent event){
        if(event.phase!=TickEvent.Phase.START||watchers.isEmpty()||PersistenceRuntime.poisoned())return;
        for(var a:List.copyOf(watchers.values())){
            var p=a.player;if(p.server!=event.getServer()||a.restoring||p.hasDisconnected())continue;
            var target=p.server.getPlayerList().getPlayer(a.checkpoint.target());
            if(!StaffAccess.watchPermitted(p)||!targetReady(p,target)||!p.isSpectator()||p.getCamera()!=target)
                finish(p,"AUTO_STOP");
        }
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void interact(PlayerInteractEvent event){if(event.isCancelable()&&event.getEntity() instanceof ServerPlayer p&&active(p))event.setCanceled(true);}
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void attack(AttackEntityEvent event){if(event.getEntity() instanceof ServerPlayer p&&active(p))event.setCanceled(true);}
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void damage(LivingAttackEvent event){
        if(event.getEntity() instanceof ServerPlayer p&&active(p)||event.getSource().getEntity() instanceof ServerPlayer attacker&&active(attacker))event.setCanceled(true);
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void travel(EntityTravelToDimensionEvent event){
        if(event.getEntity() instanceof ServerPlayer p&&active(p)&&!watchers.get(p.getUUID()).restoring)event.setCanceled(true);
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void command(CommandEvent event){
        var context=event.getParseResults().getContext();var source=context.getSource();
        var p=source.source instanceof ServerPlayer sender && active(sender)?sender:source.getPlayer();
        if(!active(p))return;
        var nodes=context.getNodes().stream().map(n->n.getNode().getName()).toList();
        if(source.source==p && source.getEntity()==p && !event.getParseResults().getReader().canRead()
                && StaffPolicy.watchCommand(nodes,context.getChild()!=null))return;
        event.setCanceled(true);source.sendFailure(Component.literal("Команда недоступна в режиме наблюдения"));
        var a=watchers.get(p.getUUID());int tick=p.server.getTickCount();
        if(!a.deniedOnce||tick-a.deniedAt>=20||tick-a.deniedAt<0){a.deniedOnce=true;a.deniedAt=tick;StaffAccess.lifecycle(p,"WATCH_COMMAND","server","DENIED");}
    }
}
