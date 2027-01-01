package com.makar.utopia.shop;

import com.makar.utopia.Performance;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.CityBoundaries;
import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.network.RequestLimits;
import com.makar.utopia.network.MapNetwork;
import net.minecraft.core.BlockPos;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.UuidArgument;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.makar.utopia.persistence.player.NamedOwnership;
import net.minecraft.network.chat.ClickEvent;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;
import java.util.*;

import static com.makar.utopia.shop.SafeStore.*;

@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class Safes {
    private static final String ITEM_ID="utopia:player_safe", ITEM_SAFE="UtopiaSafeId", ITEM_TOKEN="UtopiaSafeToken", ITEM_OWNER="UtopiaSafeOwner", ITEM_SLOT="UtopiaSafeSlot";
    private static final double REACH_SQR=16.0;
    private static final int OPEN_TICKS=600;
    // Reserved synthetic owner: never a player slot, never shown on a player's map.
    private static final UUID TEST_OWNER=UUID.nameUUIDFromBytes("utopia:admin_safe_test".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    private static final Map<UUID,SortedSet<UUID>> byOwner=new HashMap<>();
    private static final SortedSet<UUID> installed=new TreeSet<>();
    private static SafeStore store;
    private static boolean committing;
    private static final Map<UUID,SafeMenu> sessions=new HashMap<>();
    private static final Map<UUID,Breach> breaches=new HashMap<>();
    private static final Map<UUID,Long> failures=new HashMap<>();
    private record ChunkKey(ResourceKey<Level> dimension,long chunk) {}
    private static final com.makar.utopia.PerfTrackedQueue<ChunkKey> pendingChunks=new com.makar.utopia.PerfTrackedQueue<>();
    public static long pendingChunkDepth() { return pendingChunks.depth(); }
    private static void enqueueChunk(ChunkKey key) {
        Performance.safeQueueEnqueued(pendingChunks.add(key));
    }
    private static final Map<ChunkKey,Set<UUID>> index=new HashMap<>();
    private record Breach(UUID actor,UUID id,long revision,int slot,ItemStack tool, float health,float absorption,long until) {}
    private Safes() {}

    @SubscribeEvent public static void start(ServerStartedEvent event) {
        try { store=new SafeStore(event.getServer()); rebuild(); }
        catch(IOException|RuntimeException ex) { store=null; if(PlayerWallet.jsonActive())throw new IllegalStateException("Cannot restore named safes",ex); Utopia.LOGGER.error("Safes disabled: cannot restore authoritative storage",ex); }
    }
    @SubscribeEvent public static void stop(ServerStoppedEvent event) {
        store=null; committing=false; sessions.clear(); breaches.clear(); pendingChunks.clear(); installed.clear(); byOwner.clear(); index.clear(); failures.clear();
    }
    private static void rebuild() {
        long perfStarted = Performance.Time.SAFE_INDEX_REBUILD.start();
        try {
            index.clear();
            byOwner.clear();
            installed.clear();
            for(var s:store.current().values()) updateIndex(null,s);
        } finally { Performance.Time.SAFE_INDEX_REBUILD.end(perfStarted); }
    }
    private static ChunkKey chunk(Site site){
        var dim=ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,net.minecraft.resources.ResourceLocation.tryParse(site.dimension()));
        return new ChunkKey(dim,new ChunkPos(site.pos()).toLong());
    }
    private static void updateIndex(Safe previous,Safe next){
        if(previous!=null&&next!=null&&previous.owner().equals(next.owner())&&Objects.equals(previous.site(),next.site()))return;
        if(previous!=null){
            var owned=byOwner.get(previous.owner());
            owned.remove(previous.id());
            if(owned.isEmpty())byOwner.remove(previous.owner());
            if(previous.site()!=null){
                installed.remove(previous.id());
                var key=chunk(previous.site());
                var group=index.get(key);
                group.remove(previous.id());
                if(group.isEmpty())index.remove(key);
            }
            failures.remove(previous.id());
        }
        if(next!=null){
            byOwner.computeIfAbsent(next.owner(),k->new TreeSet<>()).add(next.id());
            if(next.site()!=null){
                installed.add(next.id());
                index.computeIfAbsent(chunk(next.site()),k->new HashSet<>()).add(next.id());
            }
        }
    }
    static boolean product(ShopCatalog.Product p) { return ITEM_ID.equals(p.itemId().toString()); }
    static long price(Shop.Station station) { return station==Shop.Station.HILL?20000L:station==Shop.Station.MARKET?30000L:0L; }
    static boolean canBuy(ServerPlayer p,Shop.Station station) {
        return store!=null && price(station)>0 && store.current().size()<NamedOwnership.SAFE_LIMIT
                && PlayerWallet.jsonSessionReady(p) && !StaffMode.active(p) && !p.isCreative() && !p.isSpectator();
    }
    static ShopMenu.Result purchase(ServerPlayer p,Shop.Station station,long price) {
        if(!canBuy(p,station)) return ShopMenu.Result.OUT_OF_STOCK;
        if(price!=price(station)) return ShopMenu.Result.CHANGED;
        long balance=PlayerWallet.balance(p); if(balance<price) return ShopMenu.Result.NO_MONEY;
        var s=new Safe(UUID.randomUUID(),p.getUUID(),UUID.randomUUID(),0,null,false,0,emptyItems());
        var plan=new InventoryPlan(p.getInventory()); if(!plan.add(packed(s))) return ShopMenu.Result.NO_SPACE;
        return commit(p,s,plan,balance-price)?ShopMenu.Result.BOUGHT:ShopMenu.Result.SAVE_FAILED;
    }
    private static ItemStack packed(Safe s) {
        var item=new ItemStack(Utopia.SAFE_ITEM.get()); var tag=item.getOrCreateTag();
        tag.putUUID(ITEM_SAFE,s.id());
        tag.putUUID(ITEM_TOKEN,s.token());
        return item;
    }
    private static Safe token(ItemStack item) {
        if(store==null || !item.is(Utopia.SAFE_ITEM.get()) || item.getCount()!=1 || !item.hasTag()) return null;
        var tag=item.getTag();
        if(!tag.hasUUID(ITEM_SAFE))return null;
        UUID value=tag.getUUID(ITEM_SAFE);
        if(tag.contains(ITEM_TOKEN)){
            var s=live(value);
            return s!=null&&s.site()==null&&s.legacySlot()==0&&tag.hasUUID(ITEM_TOKEN)&&s.token().equals(tag.getUUID(ITEM_TOKEN))?s:null;
        }
        var s=live(NamedOwnership.legacySafeId(value));
        return s!=null && s.site()==null && value.equals(s.token()) && s.legacySlot()>0
                && tag.contains(ITEM_SLOT,net.minecraft.nbt.Tag.TAG_INT) && tag.getInt(ITEM_SLOT)==s.legacySlot()
                && PlayerOwners.tagMatches(tag,ITEM_OWNER,s.owner())?s:null;
    }
    private static boolean commit(ServerPlayer actor,Safe s,InventoryPlan plan,long balance) {
        long perfStarted = Performance.Time.SAFE_TRANSACTION.start();
        Performance.Counter.SAFE_ATTEMPTS.inc();
        boolean perfSuccess = false;
        try {
            perfSuccess = commitMeasured(actor,s,plan,balance);
            return perfSuccess;
        } finally {
            if (perfSuccess) Performance.Counter.SAFE_SUCCESS.inc();
            else Performance.Counter.SAFE_REJECTED.inc();
            Performance.Time.SAFE_TRANSACTION.end(perfStarted);
        }
    }
    private static boolean commitMeasured(ServerPlayer actor,Safe s,InventoryPlan plan,long balance) {
        if(store==null || committing || !PlayerWallet.jsonSessionReady(actor) || StaffMode.active(actor) || !actor.isAlive() || actor.isSpectator() || actor.isCreative()) return false;
        committing=true;
        try {
            var previous=live(s.id());
            if(previous==null?s.revision()!=0:s.revision()!=previous.revision()+1) return false;
            Change next;
            try { next=store.change(s.id(),s); }
            catch(IOException|RuntimeException ex){PlayerWallet.reportFailure("Invalid safe change",ex);return false;}
            var journal=TransactionService.journal(actor);
            TransactionService.Result result;
            if(PlayerWallet.jsonActive()){
                result=NamedPlayerTransactions.withSafe(actor,store,next,()->TransactionService.commit(actor,plan.changes(),balance,journal,null));
            }else{
                try { store.prepare(actor.getUUID(),journal,next); }
                catch(IOException|RuntimeException ex) { PlayerWallet.reportFailure("Cannot prepare safe transaction",ex); return false; }
                result=TransactionService.commit(actor,plan.changes(),balance,journal,null);
                if(result.ok())store.committed(next);
            }
            if(!result.ok()) return false;
            updateIndex(previous,s);
            // Failure to compact is NOT rollback: the actor's durable receipt already selects next.
            if(!PlayerWallet.jsonActive())try { store.checkpoint(); } catch(IOException|RuntimeException ex) { PlayerWallet.reportFailure("Safe transaction committed; checkpoint deferred",ex); }
            actor.inventoryMenu.broadcastChanges();
            if(previous!=null&&!Objects.equals(previous.site(),s.site())){
                var oldOwner=actor.server.getPlayerList().getPlayer(previous.owner());
                if(oldOwner!=null)syncMap(oldOwner);
                if(!previous.owner().equals(s.owner()))syncMap(actor);
            }
            return true;
        } finally { committing=false; }
    }
    static void syncMap(ServerPlayer p) {
        if(!PlayerWallet.jsonSessionReady(p))return;
        String dim=p.serverLevel().dimension().location().toString();
        MapNetwork.sendSafePins(p,dim,pins(p,dim));
    }
    static List<MapNetwork.SafePin> pins(ServerPlayer p,String dim){
        var pins=new ArrayList<MapNetwork.SafePin>();
        for(var id:byOwner.getOrDefault(p.getUUID(),Collections.emptySortedSet())){
            var s=live(id);
            if(s.site()!=null && dim.equals(s.site().dimension()) && !TEST_OWNER.equals(s.owner()) && PlayerOwners.matches(s.owner(),p)) {
                var pos=s.site().pos(); pins.add(new MapNetwork.SafePin(pins.size()+1,pos.getX(),pos.getY(),pos.getZ()));
            }
        }
        return pins;
    }
    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent e) {
        if(e.getEntity() instanceof ServerPlayer p) syncMap(p);
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        if(e.getEntity() instanceof ServerPlayer p) syncMap(p);
    }
    @SubscribeEvent public static void respawn(PlayerEvent.PlayerRespawnEvent e) {
        if(e.getEntity() instanceof ServerPlayer p) syncMap(p);
    }
    private static boolean ready(ServerPlayer p) { return store!=null && !StaffMode.active(p) && PlayerWallet.jsonSessionReady(p) && p.server.getPlayerList().getPlayer(p.getUUID())==p && p.isAlive() && !p.isCreative() && !p.isSpectator() && CityBoundaries.isLesetsk(p.serverLevel()); }
    private static boolean loaded(ServerLevel level,BlockPos pos) { return level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null; }
    private static boolean near(ServerPlayer p,BlockPos pos) { return p.distanceToSqr(Vec3.atCenterOf(pos))<=REACH_SQR; }
    private static boolean rate(ServerPlayer p) { return RequestLimits.allow(p,RequestLimits.Action.SAFE); }
    private static void hint(ServerPlayer p,String text) { p.displayClientMessage(Component.literal(text),true); }
    private static boolean allowed(ServerLevel level,BlockPos pos) {
        if(!CityBoundaries.isLesetsk(level) || !"NEUTRAL".equals(CityBoundaries.contractArea(level,pos.getX()+.5,pos.getZ()+.5))) return false;
        if(!loaded(level,pos) || level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos)) return false;
        for(var station:Shop.Station.values()) if(station.position().distSqr(pos)<400) return false;
        // Exclude existing contract search areas, not just their center blocks.
        if(Contracts.book!=null) for(var point:Contracts.book.points().values()) if(point.contains(pos.getX(),pos.getZ())) return false;
        return true;
    }
    public static void place(ServerPlayer p,UseOnContext ctx) {
        if(ctx.getHand()!=InteractionHand.MAIN_HAND) return;
        place(p,ctx.getClickedPos(),ctx.getClickedFace());
    }
    /** Route before ordinary contract interactions, including adventure-mode item use. */
    static boolean route(ServerPlayer p,BlockPos pos,Direction face,BlockState state) {
        if(state.is(Utopia.SAFE.get())) { use(p.serverLevel(),pos,p); return true; }
        if(p.getMainHandItem().is(Utopia.SAFE_ITEM.get())) { place(p,pos,face); return true; }
        return false;
    }
    private static void place(ServerPlayer p,BlockPos clicked,Direction face) {
        if(!ready(p) || p.containerMenu!=p.inventoryMenu || !p.inventoryMenu.getCarried().isEmpty() || !rate(p)) return;
        var s=token(p.getMainHandItem()); if(s==null) { hint(p,"Недействительный или уже установленный сейф"); return; }
        var level=p.serverLevel(); var pos=clicked.relative(face);
        if(face!=Direction.UP || !placement(p,pos)) { hint(p,"Здесь нельзя поставить сейф: нужно свободное место высотой в два блока"); return; }
        if(!spaced(level,pos)) { hint(p,"Слишком близко к другому сейфу"); return; }
        var next=s.place(p.getUUID(),new Site(level.dimension().location().toString(),pos,p.getDirection().getOpposite()));
        var plan=new InventoryPlan(p.getInventory()); plan.set(p.getInventory().selected,ItemStack.EMPTY);
        if(!commit(p,next,plan,PlayerWallet.balance(p))) { hint(p,"Не удалось сохранить сейф"); return; }
        project(level,next); hint(p,"Сейф установлен");
    }
    private static boolean placement(ServerPlayer p,BlockPos pos) {
        var level=p.serverLevel(); var above=pos.above();
        return allowed(level,pos) && !level.isOutsideBuildHeight(above) && level.getWorldBorder().isWithinBounds(above)
                && level.mayInteract(p,pos) && level.mayInteract(p,above) && near(p,pos)
                && level.isEmptyBlock(pos) && level.isEmptyBlock(above)
                && level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),Direction.UP)
                && level.noCollision(new AABB(pos).expandTowards(0,.5,0));
    }
    private static boolean spaced(ServerLevel level,BlockPos pos) {
        var center=new ChunkPos(pos);
        for(int x=center.x-1;x<=center.x+1;x++)for(int z=center.z-1;z<=center.z+1;z++){
            var ids=index.get(new ChunkKey(level.dimension(),ChunkPos.asLong(x,z)));
            if(ids!=null)for(var id:ids)if(live(id).site().pos().distSqr(pos)<225)return false;
        }
        return true;
    }
    private static Safe at(ServerLevel level,BlockPos pos) {
        if(store==null || !loaded(level,pos)) return null;
        var keys=index.get(new ChunkKey(level.dimension(),new ChunkPos(pos).toLong())); if(keys==null) return null;
        for(var key:keys) { var s=store.get(key); if(s!=null && s.site()!=null && s.site().pos().equals(pos)) return s; }
        return null;
    }
    private static boolean present(ServerLevel level,Safe s) {
        return s.site()!=null && s.site().dimension().equals(level.dimension().location().toString()) && loaded(level,s.site().pos())
                && level.getBlockState(s.site().pos()).is(Utopia.SAFE.get()) && !level.getBlockState(s.site().pos()).getValue(SafeBlock.UPPER)
                && level.getBlockEntity(s.site().pos()) instanceof SafeBlock.Marker marker && s.id().equals(marker.id);
    }
    public static void use(ServerLevel level,BlockPos pos,ServerPlayer p) {
        if(!ready(p) || p.containerMenu!=p.inventoryMenu || !p.inventoryMenu.getCarried().isEmpty() || !rate(p) || !near(p,pos)) return;
        var clicked=pos;
        var state=level.getBlockState(clicked);
        if(state.is(Utopia.SAFE.get()) && state.getValue(SafeBlock.UPPER)) pos=clicked.below();
        var s=at(level,pos);
        if(s==null || !near(p,pos) || !present(level,s) || !clicked.equals(pos) && !matchesPart(level,clicked,s,true)) { hint(p,"Сейф недоступен"); return; }
        boolean owner=PlayerOwners.matches(s.owner(),p);
        if(sessions.containsKey(s.id())) { hint(p,"Сейф уже открыт"); return; }
        if(breaches.containsKey(s.id())) { hint(p,"Сейф уже вскрывают"); return; }
        if((owner || s.breached() && !TEST_OWNER.equals(s.owner())) && p.isShiftKeyDown() && p.getMainHandItem().isEmpty()) {
            if(owner && s.breached()) {
                if(commit(p,s.lock(false),new InventoryPlan(p.getInventory()),PlayerWallet.balance(p))) hint(p,"Замок восстановлен");
                else hint(p,"Не удалось сохранить замок");
                return;
            }
            if(!s.empty()) { hint(p,"Перед переносом опустошите сейф"); return; }
            var next=s.pack(p.getUUID()); var plan=new InventoryPlan(p.getInventory());
            if(!plan.add(packed(next))) { hint(p,"Нет места в инвентаре"); return; }
            if(commit(p,next,plan,PlayerWallet.balance(p))) { removeProjection(level,s); hint(p,"Сейф упакован"); }
            else hint(p,"Не удалось сохранить сейф");
            return;
        }
        if(owner || s.breached()) { open(p,s); return; }
        if(!p.getMainHandItem().is(Utopia.CROWBAR.get())) { hint(p,"Заперто. Нужна монтировка"); return; }
        if(breaches.values().stream().anyMatch(b->b.actor().equals(p.getUUID()))) return;
        var b=new Breach(p.getUUID(),s.id(),s.revision(),p.getInventory().selected,p.getMainHandItem(),p.getHealth(),p.getAbsorptionAmount(),level.getGameTime()+OPEN_TICKS);
        breaches.put(s.id(),b); hint(p,"Взлом сейфа: 30 сек.");
    }
    private static void open(ServerPlayer p,Safe s) {
        if(p.containerMenu!=p.inventoryMenu || !p.inventoryMenu.getCarried().isEmpty()) { hint(p,"Освободите курсор инвентаря"); return; }
        if(!present(p.serverLevel(),s) || sessions.containsKey(s.id())) return;
        p.openMenu(new SimpleMenuProvider((id,inv,player)->{
            var menu=new SafeMenu(id,inv,p,s); sessions.put(s.id(),menu); return menu;
        },Component.literal("Сейф · Shift+ЛКМ")));
        if(p.containerMenu instanceof SafeMenu menu && sessions.get(s.id())==menu) door(p.serverLevel(),s,true);
    }
    private static void door(ServerLevel level,Safe s,boolean open) {
        if(!present(level,s)) return; var pos=s.site().pos(); var state=level.getBlockState(pos);
        if(state.getValue(SafeBlock.OPEN)==open) return;
        level.setBlock(pos,state.setValue(SafeBlock.OPEN,open),Block.UPDATE_CLIENTS);
        level.playSound(null,pos,open?SoundEvents.IRON_DOOR_OPEN:SoundEvents.IRON_DOOR_CLOSE,SoundSource.BLOCKS,.5f,.8f);
    }
    static Safe live(UUID key) { return store==null?null:store.get(key); }
    static boolean valid(SafeMenu menu,ServerPlayer p,UUID id) {
        var s=live(id);
        return ready(p) && s!=null && s.site()!=null && s.id().equals(id) && sessions.get(id)==menu && near(p,s.site().pos())
                && present(p.serverLevel(),s) && (PlayerOwners.matches(s.owner(),p) || s.breached());
    }
    static void closed(SafeMenu menu,ServerPlayer p,UUID id) {
        if(sessions.remove(id,menu)) { var s=live(id); if(s!=null && s.id().equals(id)) door(p.serverLevel(),s,false); }
    }
    private static boolean storable(ItemStack item) {
        return storable(item,0);
    }
    private static boolean storable(ItemStack item,int depth) {
        if(depth>8 || item.isEmpty() || item.is(Utopia.SAFE_ITEM.get()) || item.is(Utopia.CONTRACT_CARGO.get())
                || UsedItems.bound(item) || HillContracts.bound(item) || StoryRework.bound(item)) return false;
        if(!item.hasTag())return true;
        // Vanilla bundles and block inventories (including shulker boxes).
        for(var container:List.of(item.getTag(),item.getTag().getCompound("BlockEntityTag"))){
            var contents=container.getList("Items",net.minecraft.nbt.Tag.TAG_COMPOUND);
            for(int i=0;i<contents.size();i++){
                var child=contents.getCompound(i);
                if(child.getByte("Count")>0&&!storable(ItemStack.of(child.copy()),depth+1))return false;
            }
        }
        for(String key:List.of(ITEM_TOKEN,"UtopiaCargo","UtopiaQuest","UtopiaDocOrder","PortRental","PressureRun","UtopiaRefugeeAttempt"))
            if(item.getTag().contains(key)) return false;
        return true;
    }
    static boolean transfer(SafeMenu menu,ServerPlayer p,UUID id,long revision,int index) {
        if(!rate(p) || !valid(menu,p,id) || !menu.getCarried().isEmpty()) return false;
        var s=live(id); if(s.revision()!=revision) return false;
        var items=new ArrayList<>(s.items()); var plan=new InventoryPlan(p.getInventory());
        if(index>=0 && index<SIZE) {
            var stack=items.get(index); if(stack.isEmpty() || !plan.add(stack)) { if(!stack.isEmpty()) hint(p,"Нет места в инвентаре"); return false; } items.set(index,ItemStack.EMPTY);
        } else if(index>=SIZE && index<SIZE+Inventory.INVENTORY_SIZE && PlayerOwners.matches(s.owner(),p)) {
            // ChestMenu order: main 9..35, then hotbar 0..8.
            int relative=index-SIZE, slot=relative<27?relative+9:relative-27;
            var stack=p.getInventory().getItem(slot); if(!storable(stack)) { hint(p,"Этот предмет нельзя положить в сейф"); return false; }
            int remaining=stack.getCount(), limit=stack.getMaxStackSize();
            for(int i=0;i<SIZE && remaining>0;i++) {
                var item=items.get(i); if(item.isEmpty() || !ItemStack.isSameItemSameTags(item,stack)) continue;
                int n=Math.min(remaining,limit-item.getCount()); if(n>0) { items.set(i,item.copyWithCount(item.getCount()+n)); remaining-=n; }
            }
            for(int i=0;i<SIZE && remaining>0;i++) if(items.get(i).isEmpty()) {
                int n=Math.min(remaining,limit); items.set(i,stack.copyWithCount(n)); remaining-=n;
            }
            if(remaining==stack.getCount()) { hint(p,"В сейфе нет места"); return false; }
            plan.set(slot,remaining==0?ItemStack.EMPTY:stack.copyWithCount(remaining));
        } else return false;
        boolean ok=commit(p,s.contents(items),plan,PlayerWallet.balance(p));
        if(!ok) hint(p,"Не удалось сохранить содержимое сейфа");
        return ok;
    }
    @SubscribeEvent public static void damaged(LivingHurtEvent event) {
        if(event.getEntity() instanceof ServerPlayer p && event.getAmount()>0) cancelBreach(p);
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if(event.getEntity() instanceof ServerPlayer p) {
            cancelBreach(p);
            for(var menu:List.copyOf(sessions.values())) if(menu.owner()==p) menu.release();
        }
    }
    private static void cancelBreach(ServerPlayer p) {
        if(breaches.values().removeIf(b->b.actor().equals(p.getUUID()))) hint(p,"Взлом прерван");
    }
    @SubscribeEvent public static void protect(BlockEvent.BreakEvent event) {
        if(event.getState().is(Utopia.SAFE.get())) event.setCanceled(true);
    }
    @SubscribeEvent public static void commands(RegisterCommandsEvent event) {
        var root=Commands.literal("safes").requires(StaffAccess::op2)
                .then(Commands.literal("list").executes(c->listing(c.getSource(),null,1))
                        .then(Commands.argument("page",IntegerArgumentType.integer(1)).executes(c->
                                listing(c.getSource(),null,IntegerArgumentType.getInteger(c,"page")))))
                .then(Commands.literal("status").then(Commands.argument("nickname",StringArgumentType.word())
                        .executes(c->listing(c.getSource(),StringArgumentType.getString(c,"nickname"),1))
                        .then(Commands.argument("page",IntegerArgumentType.integer(1)).executes(c->
                                listing(c.getSource(),StringArgumentType.getString(c,"nickname"),IntegerArgumentType.getInteger(c,"page"))))));
        for(String action:List.of("info","locate","recover")){
            root.then(Commands.literal(action).requires(s->action.equals("recover")?StaffAccess.op4(s):StaffAccess.op2(s))
                    .then(Commands.argument("safeId",UuidArgument.uuid()).executes(c->{
                        UUID id=UuidArgument.getUuid(c,"safeId");
                        return action.equals("recover")?mutate(c.getSource(),action,id):inspect(c.getSource(),id,action.equals("locate"));
                    })));
        }
        var tests=Commands.literal("test").then(Commands.literal("status").executes(c->test(c.getSource(),"status")));
        for(String action:List.of("create","reset","remove"))
            tests.then(Commands.literal(action).requires(StaffAccess::op4).executes(c->mutate(c.getSource(),action,null)));
        event.getDispatcher().register(StaffAccess.root().then(root.then(tests)));
    }
    private static Component copyable(String value){
        return Component.literal(value).withStyle(style->style.withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD,value)));
    }
    private static Component describe(Safe s)throws IOException {
        String owner=TEST_OWNER.equals(s.owner())?NamedOwnership.TEST_OWNER:PlayerWallet.identities().byId(s.owner()).nickname().spelling();
        String state=s.site()==null?"упакован":s.breached()?"взломан":"закрыт";
        long used=s.items().stream().filter(i->!i.isEmpty()).count();
        var line=Component.empty().append(copyable(s.id().toString())).append(" • "+owner+" • "+state+" • "+used+"/"+SIZE);
        return s.site()==null?line:line.append(" • ").append(location(s));
    }
    private static Component location(Safe s){
        var pos=s.site().pos();
        return Component.literal(s.site().dimension()+" ").append(copyable(pos.getX()+" "+pos.getY()+" "+pos.getZ()));
    }
    private static int listing(CommandSourceStack source,String name,int page){
        if(!StaffAccess.requireOp2(source))return 0;
        try{
            if(store==null)throw new IOException("Хранилище недоступно");
            var ids=name==null?installed:byOwner.getOrDefault(StaffAccess.binding(name).vanillaId(),Collections.emptySortedSet());
            int pages=Math.max(1,(ids.size()+7)/8);
            if(page>pages)throw new IOException("Нет такой страницы");
            source.sendSuccess(()->Component.literal("Сейфы • "+ids.size()+" • "+page+"/"+pages),false);
            for(var id:ids.stream().skip((page-1L)*8).limit(8).toList()){
                var line=describe(live(id));
                source.sendSuccess(()->line,false);
            }
            return 1;
        }catch(IOException|IllegalArgumentException ex){source.sendFailure(Component.literal(ex.getMessage()));return 0;}
    }
    private static int inspect(CommandSourceStack source,UUID id,boolean locate){
        if(!StaffAccess.requireOp2(source))return 0;
        try{
            var s=live(id);
            if(s==null)throw new IOException("Сейф не найден");
            if(locate&&s.site()==null)throw new IOException("Сейф не установлен");
            var line=locate?location(s):describe(s);
            source.sendSuccess(()->line,false);
            return 1;
        }catch(IOException ex){source.sendFailure(Component.literal(ex.getMessage()));return 0;}
    }
    private static int mutate(CommandSourceStack source,String action,UUID id)throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if(!StaffAccess.requireOp4(source))return 0;
        String target=id==null?"test":id.toString();
        try{StaffAccess.auditSafe(source,action,target,"REQUEST");}
        catch(IOException ex){source.sendFailure(Component.literal("Аудит недоступен"));return 0;}
        int result=0;
        try{
            if(id==null)result=test(source,action);
            else{
                recover(source.getServer(),id);
                result=1;
                source.sendSuccess(()->Component.literal("Сейф "+id+" выдан владельцу. Старый токен отозван."),false);
            }
            return result;
        }catch(IOException ex){
            PlayerWallet.requireKnownOutcome(ex);
            source.sendFailure(Component.literal("Восстановление отклонено: "+ex.getMessage()));return 0;
        }finally{
            try{StaffAccess.auditSafe(source,action,target,result==1?"OK":"FAILED");}
            catch(IOException ex){Utopia.LOGGER.error("Safe audit outcome unavailable: {} {} {}",action,target,result,ex);
                source.sendFailure(Component.literal("Не удалось записать результат в аудит"));}
        }
    }
    private static int test(net.minecraft.commands.CommandSourceStack source,String action) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if(!(action.equals("status")?StaffAccess.requireOp2(source):StaffAccess.requireOp4(source)))return 0;
        if(store==null || committing) { source.sendFailure(Component.literal("Safe store unavailable")); return 0; }
        var previous=byOwner.containsKey(TEST_OWNER)?live(byOwner.get(TEST_OWNER).first()):null;
        if(action.equals("status")) {
            String info=previous==null?"No test safe": "Test safe: "+previous.site().dimension()+" "+previous.site().pos().toShortString()+" / "+(previous.breached()?"breached":"locked");
            source.sendSuccess(()->Component.literal(info),false); return 1;
        }
        if(previous!=null && (sessions.containsKey(previous.id()) || breaches.containsKey(previous.id()))) {
            source.sendFailure(Component.literal("Test safe is in use")); return 0;
        }
        Safe replacement=null;
        if(action.equals("create")) {
            if(previous!=null) { source.sendFailure(Component.literal("Test safe already exists; use reset or remove")); return 0; }
            var p=source.getPlayerOrException();
            var hit=p.pick(4,1,false);
            if(!(hit instanceof net.minecraft.world.phys.BlockHitResult block) || hit.getType()!=net.minecraft.world.phys.HitResult.Type.BLOCK
                    || block.getDirection()!=Direction.UP || !placement(p,block.getBlockPos().above()) || !spaced(p.serverLevel(),block.getBlockPos().above())) {
                source.sendFailure(Component.literal("Look at a free permitted floor (two blocks of air, 15 blocks from other safes)")); return 0;
            }
            var site=new Site(p.serverLevel().dimension().location().toString(),block.getBlockPos().above(),p.getDirection().getOpposite());
            replacement=new Safe(UUID.randomUUID(),TEST_OWNER,null,0,site,false,0,testItems());
        } else {
            if(previous==null) { source.sendFailure(Component.literal("No test safe")); return 0; }
            if(action.equals("reset")) {
                replacement=new Safe(previous.id(),TEST_OWNER,null,0,previous.site(),false,previous.revision()+1,testItems());
            } else if(!action.equals("remove"))return 0;
        }
        try { store.replace(store.change(previous==null?replacement.id():previous.id(),replacement)); updateIndex(previous,replacement); }
        catch(IOException|RuntimeException ex) { PlayerWallet.requireKnownOutcome(ex); PlayerWallet.reportFailure("Cannot change test safe",ex); source.sendFailure(Component.literal("Test safe save failed")); return 0; }
        var target=replacement==null?previous:replacement;
        var dim=chunk(target.site()).dimension();
        var level=source.getServer().getLevel(dim);
        if(level!=null && loaded(level,target.site().pos())) {
            if(replacement==null) removeProjection(level,target); else project(level,target);
        }
        String message="Test safe "+action+": "+target.site().pos().toShortString();
        source.sendSuccess(()->Component.literal(message),false); return 1;
    }
    private static List<ItemStack> testItems() {
        var items=new ArrayList<>(emptyItems());
        items.set(0,new ItemStack(net.minecraft.world.item.Items.PAPER,3));
        items.set(SIZE-1,new ItemStack(net.minecraft.world.item.Items.PAPER,1));
        return items;
    }
    private static void recover(MinecraftServer server,UUID id)throws IOException {
        var s=live(id);
        if(s==null||s.site()!=null||committing||TEST_OWNER.equals(s.owner()))throw new IOException("Нужен упакованный сейф");
        var binding=PlayerWallet.identities().byId(s.owner());
        var next=s.pack(s.owner());
        var p=server.getPlayerList().getPlayer(binding.vanillaId());
        if(p==null){
            committing=true;
            try{
                var change=store.change(id,next);
                PlayerWallet.recoverSafe(binding,packed(next),s.token(),store.namedCandidate(change),()->store.committed(change));
            }finally{committing=false;}
            return;
        }
        if(!PlayerOwners.matches(s.owner(),p)||!PlayerWallet.jsonSessionReady(p)||p.containerMenu!=p.inventoryMenu
                ||!p.inventoryMenu.getCarried().isEmpty())throw new IOException("Инвентарь занят");
        for(int i=0;i<p.getInventory().getContainerSize();i++)if(token(p.getInventory().getItem(i))==s)
            throw new IOException("Сейф уже в инвентаре");
        var plan=new InventoryPlan(p.getInventory());
        if(!plan.add(packed(next))||!commit(p,next,plan,PlayerWallet.balance(p)))throw new IOException("Нет места или запись отклонена");
    }
    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent event) {
        if(event.phase!=TickEvent.Phase.END || store==null) return;
        long perfTick = Performance.Time.SAFE_TICK.start();
        try {
        var server=event.getServer();
        int perfPolled=0;
        for(int i=0;i<32;i++) {
            var ck=pendingChunks.poll(); if(ck==null) break;
            perfPolled++;
            Performance.Counter.SAFE_QUEUE_POLLED.inc();
            reconcile(server,ck);
        }
        if(perfPolled==32) Performance.Counter.SAFE_QUEUE_BUDGET_HIT.inc();
        if(Performance.enabled()) {
            Performance.Gauge.SAFE_QUEUE_DEPTH.set(pendingChunkDepth());
            store.samplePerformance();
            Performance.Gauge.SAFE_COUNT.set(store.current().size());
            Performance.Gauge.SAFE_INSTALLED.set(installed.size());
            Performance.Gauge.SAFE_MENUS.set(sessions.size());
            Performance.Gauge.SAFE_BREACHES.set(breaches.size());
        }
        // No per-safe tick. Only active breach sessions are checked.
        for(var b:List.copyOf(breaches.values())) {
            var p=server.getPlayerList().getPlayer(b.actor()); var s=live(b.id());
            if(p==null || s==null || !ready(p) || !s.id().equals(b.id()) || s.revision()!=b.revision() || !present(p.serverLevel(),s)
                    || !near(p,s.site().pos()) || p.getInventory().selected!=b.slot() || p.getMainHandItem()!=b.tool()
                    || !p.getMainHandItem().is(Utopia.CROWBAR.get()) || p.getHealth()<b.health() || p.getAbsorptionAmount()<b.absorption()
                    || p.containerMenu!=p.inventoryMenu) {
                breaches.remove(b.id()); if(p!=null) hint(p,"Взлом прерван"); continue;
            }
            long left=b.until()-p.serverLevel().getGameTime();
            if(left>0) {
                if(left%20==0) { hint(p,"Взлом сейфа: "+((left+19)/20)+" сек."); p.serverLevel().playSound(null,s.site().pos(),SoundEvents.IRON_TRAPDOOR_OPEN,SoundSource.BLOCKS,.7f,1.3f); }
                continue;
            }
            breaches.remove(b.id()); var plan=new InventoryPlan(p.getInventory()); var tool=p.getMainHandItem().copy();
            int damage=tool.getDamageValue()+Math.round(net.minecraft.world.item.Tiers.STONE.getUses()/15.0f);
            if(damage>=tool.getMaxDamage()) plan.set(b.slot(),ItemStack.EMPTY); else { tool.setDamageValue(damage); plan.set(b.slot(),tool); }
            var next=s.lock(true); if(commit(p,next,plan,PlayerWallet.balance(p))) { hint(p,"Сейф взломан"); open(p,next); }
            else hint(p,"Не удалось сохранить взлом");
        }
        // Menu validity is checked by Minecraft; ensure an externally removed/replaced menu cannot strand its door.
        for(var menu:List.copyOf(sessions.values())) if(menu.owner().containerMenu!=menu || !menu.stillValid(menu.owner())) {
            if(menu.owner().containerMenu==menu) menu.owner().closeContainer(); else menu.release();
        }
        } finally { Performance.Time.SAFE_TICK.end(perfTick); }
    }
    @SubscribeEvent public static void load(ChunkEvent.Load event) {
        if(event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk chunk)
            enqueueChunk(new ChunkKey(level.dimension(),chunk.getPos().toLong()));
    }
    public static void removed(ServerLevel level,BlockPos pos) {
        if(store!=null) enqueueChunk(new ChunkKey(level.dimension(),new ChunkPos(pos).toLong()));
    }
    private static void reconcile(MinecraftServer server,ChunkKey ck) {
        long perfStarted = Performance.Time.SAFE_RECONCILE.start();
        try {
            var level=server.getLevel(ck.dimension()); if(level==null) { Performance.Counter.SAFE_QUEUE_UNAVAILABLE.inc(); return; }
            var pos=new ChunkPos(ck.chunk()); var chunk=level.getChunkSource().getChunkNow(pos.x,pos.z); if(chunk==null) { Performance.Counter.SAFE_QUEUE_UNAVAILABLE.inc(); return; }
            for(var entry:List.copyOf(chunk.getBlockEntities().entrySet())) if(entry.getValue() instanceof SafeBlock.Marker marker) {
                var part=entry.getKey(); var state=level.getBlockState(part);
                if(!state.is(Utopia.SAFE.get())) continue;
                var s=at(level,state.getValue(SafeBlock.UPPER)?part.below():part);
                if(s==null || marker.id!=null && !marker.id.equals(s.id())) level.removeBlock(part,false);
            }
            var keys=index.get(ck); if(keys!=null) for(var id:List.copyOf(keys)) { var s=live(id); if(s!=null) project(level,s); }
            Performance.Counter.SAFE_QUEUE_RECONCILED.inc();
        } finally { Performance.Time.SAFE_RECONCILE.end(perfStarted); }
    }
    private static void project(ServerLevel level,Safe s) {
        if(s.site()==null || !s.site().dimension().equals(level.dimension().location().toString()) || !loaded(level,s.site().pos())) return;
        var pos=s.site().pos(); var state=level.getBlockState(pos);
        if(state.isAir()) {
            if(!level.setBlock(pos,Utopia.SAFE.get().defaultBlockState().setValue(SafeBlock.FACING,s.site().facing()),Block.UPDATE_ALL)) return;
        } else if(!state.is(Utopia.SAFE.get()) || state.getValue(SafeBlock.UPPER)) {
            blocked(s,pos); return;
        }
        if(level.getBlockEntity(pos) instanceof SafeBlock.Marker marker && (marker.id==null || marker.id.equals(s.id()))) {
            if(marker.id==null) marker.bind(s.id());
            var actual=level.getBlockState(pos); var wanted=actual.setValue(SafeBlock.FACING,s.site().facing()).setValue(SafeBlock.OPEN,sessions.containsKey(s.id()));
            if(!actual.equals(wanted)) level.setBlock(pos,wanted,Block.UPDATE_CLIENTS);
            projectUpper(level,s);
        }
    }
    private static void blocked(Safe s,BlockPos pos) {
        long now=System.currentTimeMillis();
        if(now>=failures.getOrDefault(s.id(),0L)) {
            failures.put(s.id(),now+60000); Utopia.LOGGER.warn("Safe {} blocked by world object at {}",s.id(),pos);
        }
    }
    private static void projectUpper(ServerLevel level,Safe s) {
        var pos=s.site().pos().above();
        if(level.isOutsideBuildHeight(pos)) { blocked(s,pos); return; }
        var state=level.getBlockState(pos);
        if(state.isAir()) {
            if(!level.setBlock(pos,Utopia.SAFE.get().defaultBlockState().setValue(SafeBlock.FACING,s.site().facing()).setValue(SafeBlock.UPPER,true),Block.UPDATE_ALL)) return;
        } else if(!state.is(Utopia.SAFE.get()) || !state.getValue(SafeBlock.UPPER)) { blocked(s,pos); return; }
        if(level.getBlockEntity(pos) instanceof SafeBlock.Marker marker && (marker.id==null || marker.id.equals(s.id()))) {
            if(marker.id==null) marker.bind(s.id());
            var actual=level.getBlockState(pos); var wanted=actual.setValue(SafeBlock.FACING,s.site().facing()).setValue(SafeBlock.OPEN,false);
            if(!actual.equals(wanted)) level.setBlock(pos,wanted,Block.UPDATE_CLIENTS);
        }
    }
    private static boolean matchesPart(ServerLevel level,BlockPos pos,Safe s,boolean upper) {
        if(!loaded(level,pos)) return false;
        var state=level.getBlockState(pos);
        return state.is(Utopia.SAFE.get()) && state.getValue(SafeBlock.UPPER)==upper
                && level.getBlockEntity(pos) instanceof SafeBlock.Marker marker && s.id().equals(marker.id);
    }
    private static void removeProjection(ServerLevel level,Safe s) {
        var pos=s.site().pos();
        if(matchesPart(level,pos.above(),s,true)) level.removeBlock(pos.above(),false);
        if(matchesPart(level,pos,s,false)) level.removeBlock(pos,false);
    }
}
