package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.persistence.player.*;
import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.survival.Supplies;
import com.mojang.authlib.GameProfile;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Dedicated-server activation and fail-closed session/save gate. No fallback to NBT after activation.
 * The launcher must enforce authorization outside this mod; the mapping is not authentication. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class PersistenceRuntime {
    private static volatile MinecraftServer server;
    private static volatile boolean named, poisoned;
    private static TransactionCoordinator.Durability durability;
    private record Admission(VerifiedIdentities known,Map<UUID,String> registered) {}
    private static volatile Admission admission=new Admission(null,Map.of());
    // Only on server thread. Retain detached entities weakly until vanilla's logout save;
    // an unauthenticated or failed login may never overwrite a stored playerdata file.
    private static final Set<ServerPlayer> verified=Collections.newSetFromMap(new WeakHashMap<>());
    private static final String SPAWN="utopiaPendingHillSpawn", KIT="utopiaPendingDeathKit";
    private PersistenceRuntime(){}
    static void start(MinecraftServer s)throws IOException{
        Path world=s.getWorldPath(LevelResource.ROOT).toRealPath();
        if(!ActivationManifest.present(world)){
            if(!s.isDedicatedServer()){LegacyWalletGuard.requireLegacyWorld(world);return;}
            var mode=FreshNamedWorld.activate(world);
            Utopia.LOGGER.warn("Utopia clean-start NAME_JSON initialized; archived previous domain files in {}/utopia-clean-start-v1/previous-data; durability={}. Launcher authentication required.",world,mode);
        }
        server=s;named=true;poisoned=false;admission=new Admission(null,Map.of());verified.clear();
        TransactionCoordinator c=null;
        try{
            if(!s.isDedicatedServer())throw new IOException("Named storage requires dedicated server in 06.3");
            var base=ActivationManifest.readBase(world);durability=base.durability();c=new TransactionCoordinator(world,durability,false);
            var recovered=c.recover();var identities=c.recoverRegistrations(base.identities());
            var manifest=new ActivationManifest(durability,identities);var allowed=manifest.validate(c);
            c.migrateSafes(identities);
            var backend=new PlayerWalletBackend(c,manifest.identities());var wallet=new Stage03Wallet(backend);
            // Admin intents are resolved before any profile can advance or any global store starts.
            int audit=wallet.administration().recoverAudit(new ProfileAdministration.Operator("Startup",4));
            PlayerWallet.installJson(wallet);c=null;admission=new Admission(identities,allowed);
            StaffAccess.start(s,durability,allowed);
            Utopia.LOGGER.info("Utopia NAME_JSON active: {} admitted profiles, recovery={}, audit={}, durability={}",allowed.size(),recovered,audit,manifest.durability());
        }catch(IOException|RuntimeException ex){poisoned=true;if(c!=null)try{c.close();}catch(IOException close){ex.addSuppressed(close);}throw ex;}
    }
    static void stopped(){StaffMode.clear();StaffAccess.clear();PlayerStatistics.clear();StatisticsReport.clear();admission=new Admission(null,Map.of());verified.clear();server=null;durability=null;named=false;poisoned=false;}
    public static boolean active(){return named;}
    public static boolean poisoned(){return poisoned;}
    public static boolean usable(){return !named||!poisoned&&PlayerWallet.namedUsable();}
    /** Pure network-thread check. NEW is only a provisional admission; the launcher/gateway
     * authenticates before Minecraft login, and vanilla ban/whitelist checks still apply. */
    public static boolean permits(GameProfile profile){
        if(!named)return true;
        if(poisoned||profile==null||profile.getId()==null)return false;
        var a=admission;var verdict=AutoRegistration.classify(a.known(),profile.getId(),profile.getName());
        return verdict==AutoRegistration.Verdict.NEW||verdict==AutoRegistration.Verdict.EXISTING&&Objects.equals(a.registered().get(profile.getId()),profile.getName());
    }
    static boolean registered(GameProfile profile){return !named||!poisoned&&profile!=null&&profile.getId()!=null&&Objects.equals(admission.registered().get(profile.getId()),profile.getName());}
    static void poison(Exception failure){
        if(!named)return;
        if(!poisoned){poisoned=true;Utopia.LOGGER.error("Utopia persistence failure: suppressing vanilla saves; stop and recover WAL/audit on a copy",failure);}
        var s=server;if(s!=null)s.halt(false);
    }
    static IllegalStateException fatal(Exception failure){poison(failure);return new IllegalStateException("Utopia named persistence halted; recover before further play",failure);}
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void login(PlayerEvent.PlayerLoggedInEvent e){
        if(!(e.getEntity() instanceof ServerPlayer p))return;
        if(!named){StaffAccess.refreshAfterLogin(p);return;}
        if(p instanceof FakePlayer||!registered(p.getGameProfile())||!PlayerWallet.login(p)){
            p.connection.disconnect(Component.literal("Utopia: профиль не допущен или сохранение недоступно"));return;
        }
        verified.add(p);
        StaffMode.recover(p);
        StaffAccess.refreshAfterLogin(p);
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void refreshCommands(PlayerEvent.PlayerRespawnEvent e){
        if(e.getEntity() instanceof ServerPlayer p)StaffAccess.refreshAfterLogin(p);
    }
    static boolean onlineLocator(UUID id){var s=server;return s!=null&&s.getPlayerList().getPlayer(id)!=null;}
    static Map<UUID,String> registeredProfiles(){return admission.registered();}
    static void replaced(ServerPlayer original,ServerPlayer replacement){if(named&&verified.remove(original))verified.add(replacement);}
    /** Main-thread second admission check, before PlayerList loads the player's inventory.
     * The network-thread canPlayerLogin guard remains pure and uses the immutable mapping. */
    public static boolean beforePlace(ServerPlayer p){
        if(!named)return true;
        if(poisoned||p.server!=server||!permits(p.getGameProfile())||p instanceof FakePlayer||!p.server.isSameThread())return false;
        if(!PlayerWallet.namedUsable())return false;
        try{
            if(onlineLocator(p.getUUID()))throw new IOException("Previous player session still online");
            if(!registered(p.getGameProfile())){
                var old=admission;
                if(AutoRegistration.classify(old.known(),p.getUUID(),p.getGameProfile().getName())!=AutoRegistration.Verdict.NEW)return false;
                var identities=PlayerWallet.register(p.getUUID(),p.getGameProfile().getName(),Shop.STARTING_CENTS.get());
                var allowed=new HashMap<>(old.registered());allowed.put(p.getUUID(),p.getGameProfile().getName());
                admission=new Admission(identities,Map.copyOf(allowed));
                Utopia.LOGGER.info("Utopia automatically enrolled {} ({})",p.getGameProfile().getName(),p.getUUID());
            }
            var profile=PlayerWallet.offlineProfile(p.getUUID());
            ActivationManifest.requireBaseline(p.server.getWorldPath(LevelResource.ROOT).toRealPath(),profile,p.getUUID());return true;
        }catch(IOException|RuntimeException ex){PlayerWallet.requireKnownOutcome(ex);PlayerWallet.reportFailure("Named login preflight rejected: "+p.getGameProfile().getName(),ex);return false;}
    }
    static void ensureBaseline(ServerPlayer p,PlayerProfile profile,UUID prior)throws IOException{
        Path world=p.server.getWorldPath(LevelResource.ROOT).toRealPath();Path file=p.server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(p.getStringUUID()+".dat");
        ActivationManifest.requireBaseline(world,profile,p.getUUID());
        boolean missing=Files.notExists(file,LinkOption.NOFOLLOW_LINKS);
        if(missing&&prior!=null)throw new IOException("Unexpected live receipt on first login");
        // A fresh ticket is the durable authorization/intent. Publish and verify the
        // baseline before consuming it; Stage03Wallet attaches gameplay only afterwards.
        EnrollmentTicket.completeBaseline(world,profile.username().spelling(),p.getUUID(),file,
                durability==TransactionCoordinator.Durability.REQUIRE_DIRECTORY_FORCE,
                ()->{if(!PlayerWallet.saveNewBaseline(p))throw new IOException("Cannot publish first vanilla baseline");},
                ()->ActivationManifest.requireBaseline(world,profile,p.getUUID()));
    }
    /** Called at the HEAD of actual PlayerDataStorage.save (including autosave and logout).
     * Never write an old vanilla generation over a pending WAL commit point. */
    public static boolean beforeVanillaSave(Player player){
        if(!named||!(player instanceof ServerPlayer p))return true;
        if(poisoned||p.server!=server)return false;
        if(!p.server.isSameThread()||!PlayerWallet.namedUsable()){poison(new IOException("Vanilla save outside idle coordinator"));return false;}
        if(!verified.contains(p)||!registered(p.getGameProfile()))return false;
        var current=p.server.getPlayerList().getPlayer(p.getUUID());if(current!=null&&current!=p)return false;
        try{PlayerWallet.flushBeforeSave(p);return !poisoned;}catch(IOException|RuntimeException ex){poison(ex);return false;}
    }
    public static boolean beforeWorldSave(MinecraftServer s){
        if(!named||s!=server)return true;
        if(poisoned)return false;
        if(!s.isSameThread()||!PlayerWallet.namedUsable()){poison(new IOException("Full-world save outside idle coordinator"));return false;}
        return true;
    }
    public static boolean sessionReady(ServerPlayer p){return !named||!poisoned&&!StaffMode.active(p)&&PlayerWallet.ready(p);}
    /** Only CityBoundaries mutates these three runtime fields; named mode never stores them in ForgeData. */
    public static CompoundTag boundary(ServerPlayer p){
        if(!named)return p.getPersistentData();
        try{return PlayerWallet.boundary(p);}catch(IOException ex){throw fatal(ex);}
    }
    public static void flushBoundary(ServerPlayer p){if(!named)return;try{PlayerWallet.flushBoundary(p);}catch(IOException|RuntimeException ex){throw fatal(ex);}}
    private static ItemStack starterStack(ItemStack stack){
        stack.getOrCreateTag().putBoolean("UtopiaRespawnSupply",true);return stack;
    }
    /** Keep the grant and clearing its pending flag in the same inventory/profile transaction.
     * Full inventory: leave pending kit intact; retry in Hill when space is available. */
    public static void finishHillSpawn(ServerPlayer p){
        if(!named)throw new IllegalStateException("Named-only kit path");
        var b=boundary(p);b.remove(SPAWN);var plan=new InventoryPlan(p.getInventory());
        if(b.getBoolean(KIT)){
            if(!plan.add(starterStack(new ItemStack(Utopia.CROWBAR.get())))||!plan.add(starterStack(new ItemStack(Supplies.CANNED_SALO.get())))||!plan.add(starterStack(new ItemStack(Supplies.VODKA.get())))||!plan.add(starterStack(new ItemStack(Supplies.HARDTACK.get(),4)))||!plan.add(starterStack(new ItemStack(Supplies.ENERGY_DRINK.get())))){
                flushBoundary(p);p.displayClientMessage(Component.literal("Освободите место в инвентаре для набора возрождения"),true);return;
            }
            b.remove(KIT);
            try{PlayerWallet.commitBoundary(p,plan.changes());}catch(IOException|RuntimeException ex){throw fatal(ex);}
            p.inventoryMenu.broadcastChanges();
        }else flushBoundary(p);
    }
    @SubscribeEvent public static void commands(RegisterCommandsEvent e){Stage03ProfileCommands.register(e.getDispatcher(),PlayerWallet::administration);}
}
