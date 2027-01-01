package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.persistence.player.Nickname;
import com.makar.utopia.persistence.player.StaffStore;
import com.makar.utopia.persistence.player.TransactionCoordinator;
import com.makar.utopia.persistence.player.VerifiedIdentities;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.Commands;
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
        // Vanilla builds the initial tree before PlayerList insertion and profile attachment.
        if (!p.hasDisconnected() && (p.hasPermissions(2) || admin(p) || StaffMode.active(p)))
            p.server.getCommands().sendCommands(p);
    }
    private static void disable(Exception ex){
        boolean wasActive=store!=null;
        store=null;
        Utopia.LOGGER.error("Utopia staff permissions disabled; inspect world/utopia/staff before restart",ex);
        if (wasActive && server!=null && server.isSameThread())
            for (var p:server.getPlayerList().getPlayers()) if (!p.hasDisconnected()) server.getCommands().sendCommands(p);
    }
    // Brigadier retains the first merged root's requirement. Every registration must use this factory.
    public static LiteralArgumentBuilder<CommandSourceStack> root(){
        return Commands.literal("utopia").requires(s->canInspect(s) || canStop(s));
    }
    private static boolean direct(CommandSourceStack s,ServerPlayer p){
        return s.source==p && s.getServer()==p.server && p.server.isSameThread()
                && !(p instanceof FakePlayer) && p.connection!=null && !p.hasDisconnected()
                && p.server.getPlayerList().getPlayer(p.getUUID())==p
                && p.getGameProfile().getName().equals(s.getTextName());
    }
    private static boolean operator(CommandSourceStack s,int level){
        if(s.getServer()==null || !s.getServer().isSameThread() || !s.hasPermission(level))return false;
        if(s.getEntity() instanceof ServerPlayer p)return direct(s,p) && p.hasPermissions(level);
        return !(s.source instanceof ServerPlayer) && s.getEntity()==null;
    }
    private static boolean watching(CommandSourceStack s){
        return s.getEntity() instanceof ServerPlayer p && StaffMode.active(p);
    }
    public static boolean op2(CommandSourceStack s){return operator(s,2) && !watching(s);}
    public static boolean op4(CommandSourceStack s){return operator(s,4) && !watching(s);}
    public static boolean requireOp2(CommandSourceStack s){
        if(op2(s))return true;
        s.sendFailure(Component.literal("Utopia • требуется OP2 или выше вне наблюдения"));return false;
    }
    public static boolean requireOp4(CommandSourceStack s){
        if(op4(s))return true;
        s.sendFailure(Component.literal("Utopia • требуется OP4 вне наблюдения"));return false;
    }
    private static boolean ready(CommandSourceStack s){
        return s.getServer()==server && server!=null && server.isSameThread() && PersistenceRuntime.active()
                && !PersistenceRuntime.poisoned() && PlayerWallet.namedUsable();
    }
    /** OP4 profile operations retain authority even if the delegated-role store failed. */
    public static boolean owner(CommandSourceStack s){return op4(s) && ready(s);}
    static boolean verified(ServerPlayer p){
        return p!=null && p.server==server && p.server.isSameThread() && !(p instanceof FakePlayer)
                && p.connection!=null && !p.hasDisconnected() && p.server.getPlayerList().getPlayer(p.getUUID())==p
                && PersistenceRuntime.registered(p.getGameProfile()) && PlayerWallet.ready(p);
    }
    private static boolean admin(ServerPlayer p){
        return store!=null && verified(p) && store.has(p.getUUID(),p.getGameProfile().getName());
    }
    public static boolean canRead(CommandSourceStack s){
        return ready(s) && (operator(s,4) || s.getEntity() instanceof ServerPlayer p && direct(s,p) && admin(p));
    }
    public static boolean canInspect(CommandSourceStack s){return operator(s,2) || canRead(s);}
    static boolean canStaff(CommandSourceStack s){return store!=null && ready(s) && canRead(s);}
    static boolean canManage(CommandSourceStack s){return store!=null && ready(s) && owner(s);}
    static boolean watchPermitted(ServerPlayer p){return store!=null && verified(p) && (p.hasPermissions(4)||admin(p));}
    static boolean canStop(CommandSourceStack s){return s.getEntity() instanceof ServerPlayer p && direct(s,p) && verified(p) && StaffMode.active(p);}
    static boolean canWatch(CommandSourceStack s){return canStaff(s) && s.getEntity() instanceof ServerPlayer p && verified(p) && !StaffMode.active(p);}
    static VerifiedIdentities.Binding binding(String text)throws IOException {
        var b=PlayerWallet.identities().byName(new Nickname(text));
        if(!b.nickname().spelling().equals(PersistenceRuntime.registeredProfiles().get(b.vanillaId())))throw new IOException("Профиль не зарегистрирован");
        return b;
    }
    private static StaffStore.Actor actor(CommandSourceStack s){
        var entity=s.getEntity();
        return new StaffStore.Actor(entity instanceof ServerPlayer p?p.getGameProfile().getName():s.getTextName(),entity instanceof ServerPlayer p?p.getUUID().toString():"server",operator(s,4)?"OP4":"ADMIN");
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
    static void auditSafe(CommandSourceStack s,String action,String target,String result)throws IOException {
        if(!canManage(s))throw new IOException("Safe administration unavailable");
        record(actor(s),"safes."+action,safeTarget(target),result,"safe administration");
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
        boolean delegated=!operator(source,4), audited=dedicated||delegated;
        if(delegated && !charge(source))return 0;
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
    private static boolean charge(CommandSourceStack source){
        if(!(source.getEntity() instanceof ServerPlayer p))return false;
        int now=p.server.getTickCount();Integer last=lastRequest.get(p.getUUID());
        if(last!=null&&now-last>=0&&now-last<10){
            source.sendFailure(Component.literal("Повторите через полсекунды"));return false;
        }
        lastRequest.put(p.getUUID(),now);
        return true;
    }
    /** Existing OP2 diagnostics need no named wallet. Audit delegated access before any output. */
    static boolean auditInspection(CommandSourceStack source,String action,String target){
        if(operator(source,2))return true;
        if(!canRead(source)){
            source.sendFailure(Component.literal("Utopia • требуется ADMIN или OP2 и выше"));return false;
        }
        if(!charge(source))return false;
        try{
            record(actor(source),action,safeTarget(target),"ACCESS","read-only diagnostics");
            return true;
        }catch(IOException|RuntimeException ex){
            source.sendFailure(Component.literal("Аудит ADMIN недоступен. Доступ закрыт."));return false;
        }
    }
    public static boolean auditPerf(CommandSourceStack source,String action){
        return auditInspection(source,action,"server");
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
            boolean observing=!add && StaffMode.active(p);
            if(observing && !StaffMode.finish(p,"ROLE_REVOKED"))
                return name+": ADMIN отозван. Восстановление наблюдателя отложено до входа";
            if(!p.hasDisconnected()){
                // A successful finish has already sent the post-revocation tree.
                if(!observing)source.getServer().getCommands().sendCommands(p);
                p.sendSystemMessage(Component.literal(add?"Utopia: вам назначена роль ADMIN (без OP)":"Utopia: роль ADMIN отозвана"));
            }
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
