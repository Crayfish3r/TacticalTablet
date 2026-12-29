package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.persistence.player.Nickname;
import com.makar.utopia.persistence.player.StaffStore;
import com.makar.utopia.persistence.player.TransactionCoordinator;
import com.makar.utopia.persistence.player.VerifiedIdentities;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.common.util.FakePlayer;

import java.io.IOException;
import java.util.*;

/** A capability gateway, not an operator-level adapter. Never synthesize an OP source. */
public final class StaffAccess {
    private static StaffStore store;
    private static MinecraftServer server;
    private static final Map<UUID,Integer> lastRequest=new HashMap<>();
    private static Integer lastDelegatedSurvey;
    private static final int SURVEY_COOLDOWN=1200;
    private StaffAccess() {}
    static void start(MinecraftServer s,TransactionCoordinator.Durability mode,Map<UUID,String> registered) {
        clear();server=s;
        try {
            store=new StaffStore(s.getWorldPath(LevelResource.ROOT),mode==TransactionCoordinator.Durability.REQUIRE_DIRECTORY_FORCE,registered);
            Utopia.LOGGER.info("Utopia staff roles: {} ADMIN grants loaded",store.roles().size());
        } catch(IOException|RuntimeException ex) {disable(ex);}
    }
    static void clear(){store=null;server=null;lastRequest.clear();lastDelegatedSurvey=null;}
    static void left(ServerPlayer p){lastRequest.remove(p.getUUID());}
    static void refreshAfterLogin(ServerPlayer p){
        // Vanilla sends its first command tree before PlayerList inserts the player and before
        // Forge's login event. Delegated authority is not visible until after profile attach.
        if(!StaffMode.active(p)&&admin(p))p.server.getCommands().sendCommands(p);
    }
    private static void disable(Exception ex){store=null;Utopia.LOGGER.error("Utopia staff permissions disabled; inspect world/utopia/staff before restart",ex);}
    private static boolean ready(CommandSourceStack s){
        return s.getServer()==server && server!=null && server.isSameThread() && PersistenceRuntime.active()
                && !PersistenceRuntime.poisoned() && PlayerWallet.namedUsable();
    }
    /** Existing OP4 profile operations retain authority even if the delegated-role store failed. */
    public static boolean owner(CommandSourceStack s){
        return s.hasPermission(4) && s.getServer().isSameThread() && PersistenceRuntime.active() && !PersistenceRuntime.poisoned() && PlayerWallet.namedUsable();
    }
    static boolean verified(ServerPlayer p){
        return p!=null && p.server==server && p.server.isSameThread() && !(p instanceof FakePlayer)
                && p.connection!=null && !p.hasDisconnected() && p.server.getPlayerList().getPlayer(p.getUUID())==p
                && PersistenceRuntime.registered(p.getGameProfile()) && PlayerWallet.ready(p);
    }
    private static boolean admin(ServerPlayer p){
        return store!=null && verified(p) && store.has(p.getUUID(),p.getGameProfile().getName());
    }
    public static boolean canRead(CommandSourceStack s){return owner(s) || ready(s) && s.getEntity() instanceof ServerPlayer p && admin(p);}
    static boolean canStaff(CommandSourceStack s){return store!=null && ready(s) && canRead(s);}
    static boolean canManage(CommandSourceStack s){return store!=null && ready(s) && owner(s);}
    static boolean watchPermitted(ServerPlayer p){return store!=null && verified(p) && (p.hasPermissions(4)||admin(p));}
    static boolean canStop(CommandSourceStack s){return s.getEntity() instanceof ServerPlayer p && verified(p) && StaffMode.active(p);}
    static boolean canWatch(CommandSourceStack s){return canStaff(s) && s.getEntity() instanceof ServerPlayer p && verified(p);}
    static VerifiedIdentities.Binding binding(String text)throws IOException {
        var b=PlayerWallet.identities().byName(new Nickname(text));
        if(!b.nickname().spelling().equals(PersistenceRuntime.registeredProfiles().get(b.vanillaId())))throw new IOException("Профиль не зарегистрирован");
        return b;
    }
    private static StaffStore.Actor actor(CommandSourceStack s){
        var entity=s.getEntity();
        return new StaffStore.Actor(entity instanceof ServerPlayer p?p.getGameProfile().getName():s.getTextName(),entity instanceof ServerPlayer p?p.getUUID().toString():"server",owner(s)?"OP4":"ADMIN");
    }
    private static StaffStore.Actor lifecycleActor(ServerPlayer p){return new StaffStore.Actor(p.getGameProfile().getName(),p.getUUID().toString(),"WATCH_LIFECYCLE");}
    private static void record(StaffStore.Actor actor,String action,String target,String result,String detail)throws IOException {
        if(store==null)throw new IOException("Staff audit unavailable");
        try{store.record(actor,action,target,result,detail);}catch(IOException|RuntimeException ex){disable(ex);throw new IOException("Staff audit unavailable",ex);}
    }
    /** Lifecycle restoration must never depend on audit availability. Checkpoint/WAL is authoritative. */
    static void lifecycle(ServerPlayer p,String action,String target,String result){
        try{record(lifecycleActor(p),action,target,result,"automatic recovery/observation");}
        catch(IOException|RuntimeException ex){Utopia.LOGGER.warn("Staff lifecycle audit fallback: {} {} {} {}",p.getUUID(),action,target,result,ex);}
    }
    static void auditWatch(CommandSourceStack s,String action,String target,String detail)throws IOException {
        if(!canWatch(s))throw new IOException("Staff watch not authorized");
        record(actor(s),action,target,"REQUEST",detail);
    }
    private static String safeTarget(String target){
        if(target==null||target.length()>160||target.isBlank()||target.codePoints().anyMatch(c->Character.isISOControl(c)||c==167||c>=0xd800&&c<=0xdfff))return "invalid-target";
        return target;
    }
    @FunctionalInterface interface Operation {String run()throws IOException;}
    static int read(CommandSourceStack source,String action,String target,Operation operation){return run(source,action,target,false,operation);}
    static int staff(CommandSourceStack source,String action,String target,Operation operation){return run(source,action,target,true,operation);}
    private static int run(CommandSourceStack source,String action,String target,boolean dedicated,Operation operation){
        target=safeTarget(target);
        if(!(dedicated?canStaff(source):canRead(source))){source.sendFailure(Component.literal("Недостаточно прав ADMIN / OP4"));return 0;}
        boolean delegated=!owner(source), audited=dedicated||delegated;
        // Bound synchronous audit I/O and expensive queries, including rejected requests.
        if(delegated && source.getEntity() instanceof ServerPlayer p){
            int now=p.server.getTickCount();Integer last=lastRequest.get(p.getUUID());
            if(last!=null&&now-last>=0&&now-last<10){source.sendFailure(Component.literal("Повторите через полсекунды"));return 0;}
            lastRequest.put(p.getUUID(),now);
        }
        if(delegated&&"stats.refresh".equals(action)){
            int now=source.getServer().getTickCount();
            if(lastDelegatedSurvey!=null&&now-lastDelegatedSurvey>=0&&now-lastDelegatedSurvey<SURVEY_COOLDOWN){
                source.sendFailure(Component.literal("Повторный обход доступен через минуту серверного времени"));return 0;
            }
            // Charge attempts, not only successes; this is a shared server-wide budget.
            lastDelegatedSurvey=now;
        }
        try {
            if(audited)record(actor(source),action,target,"REQUEST","authorized staff command");
            String result=operation.run();
            if(audited)record(actor(source),action,target,"OK","completed");
            source.sendSuccess(()->Component.literal(result),false);return 1;
        }catch(IOException|IllegalArgumentException|IllegalStateException ex){
            if(audited&&store!=null)try{record(actor(source),action,target,"FAILED","operation rejected");}catch(IOException|RuntimeException auditFailure){Utopia.LOGGER.warn("Staff failure audit unavailable",auditFailure);}
            source.sendFailure(Component.literal("Utopia staff: "+ex.getMessage()));return 0;
        }
    }
    /** For perf report/top. Existing OP2 path stays exactly as before; no mutation permission added. */
    public static boolean auditPerf(CommandSourceStack source,String action){
        if(source.hasPermission(2))return true;
        if(!canRead(source)){source.sendFailure(Component.literal("ADMIN required"));return false;}
        try{
            if(source.getEntity() instanceof ServerPlayer p){
                int now=p.server.getTickCount();Integer last=lastRequest.get(p.getUUID());
                if(last!=null&&now-last>=0&&now-last<10){source.sendFailure(Component.literal("Повторите через полсекунды"));return false;}
                lastRequest.put(p.getUUID(),now);
            }
            record(actor(source),action,"server","ACCESS","read-only performance report");return true;
        }catch(IOException|RuntimeException ex){source.sendFailure(Component.literal("Staff audit unavailable"));return false;}
    }
    static String change(CommandSourceStack source,String text,boolean add,String reason)throws IOException {
        if(!canManage(source))throw new IOException("OP4 required");
        var b=binding(text);var name=b.nickname().spelling();
        if(add&&source.getServer().getPlayerList().isOp(new com.mojang.authlib.GameProfile(b.vanillaId(),name)))
            throw new IllegalArgumentException("Игрок уже OP; роль ADMIN не заменяет ванильные права");
        try{store.change(actor(source),b.vanillaId(),name,add,reason,PersistenceRuntime.registeredProfiles());}
        catch(IOException ex){disable(ex);throw ex;}
        var p=source.getServer().getPlayerList().getPlayer(b.vanillaId());
        if(p!=null){
            if(!add&&StaffMode.active(p))StaffMode.finish(p,"ROLE_REVOKED");
            if(!p.hasDisconnected()){source.getServer().getCommands().sendCommands(p);
            p.sendSystemMessage(Component.literal(add?"Utopia: вам назначена роль ADMIN (без OP)":"Utopia: роль ADMIN отозвана"));}
        }
        return name+": "+(add?"ADMIN назначен":"ADMIN отозван");
    }
    static String list(CommandSourceStack source)throws IOException {
        if(!canManage(source))throw new IOException("OP4 required");
        var names=new ArrayList<>(store.roles().values());names.sort(String.CASE_INSENSITIVE_ORDER);
        return "ADMIN: "+names.size()+"\n"+String.join(", ",names);
    }
    static String info(CommandSourceStack source,String text)throws IOException {
        if(!canManage(source))throw new IOException("OP4 required");
        var b=binding(text);return b.nickname().spelling()+": "+(store.has(b.vanillaId(),b.nickname().spelling())?"ADMIN":"PLAYER")+" (vanilla OP — отдельная система)";
    }
}
