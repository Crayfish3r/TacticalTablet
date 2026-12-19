package com.makar.utopia.boundary;

import com.google.gson.Gson;
import com.makar.utopia.Utopia;
import com.makar.utopia.Performance;
import com.makar.utopia.crate.IndustrialCrateBlock;
import com.makar.utopia.network.MapNetwork;
import com.makar.utopia.persistence.DurableFiles;
import com.makar.utopia.shop.*;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.server.*;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class Incidents {
    private static final Gson JSON=new Gson();
    private static Incidents active;
    private enum Phase { WAIT, WARNING, FIGHT, LOOT, SUPPLY, CANCEL }
    private static final class State {
        Phase phase=Phase.WAIT;
        int seconds;
        String last="";
        UUID id=UUID.randomUUID();
        IncidentSite site;
        Polygon area;
        List<Integer> alive=new ArrayList<>();
        int total;
        List<Long> boxes=new ArrayList<>();
        Set<Long> opened=new HashSet<>();
        Map<Long,Long> opening=new HashMap<>();
    }

    private final ServerLevel level;
    private final Path file;
    private final Map<String,IncidentSite> sites=new LinkedHashMap<>();
    private final Set<UUID> visitors=new HashSet<>();
    private final IncidentMobs mobs=new IncidentMobs();
    private State state;
    private boolean failed;
    private boolean delivering;

    private Incidents(ServerLevel level) throws IOException {
        this.level=level;
        Path root=level.getServer().getWorldPath(LevelResource.ROOT);
        file=root.resolve("data/utopia-incidents.json");
        var config=root.resolve("serverconfig/utopia/incidents.json");
        if (Files.notExists(config)) {
            try (var in=Utopia.class.getResourceAsStream("/defaults/utopia/incidents.json")) {
                write(config,Objects.requireNonNull(in).readAllBytes());
            }
        }
        if (Files.size(config)>65536) throw new IOException("Oversized "+config);
        for (var site:JSON.fromJson(Files.readString(config),IncidentSite[].class)) {
            site.validate(site.polygon(CityBoundaries.district(MapDistrict.BLACK_MARKET)));
            if (sites.putIfAbsent(site.id(),site)!=null) throw new IOException("Duplicate "+site.id());
        }
        var delivery=root.resolve("serverconfig/utopia/supply.json");
        if (Files.notExists(delivery)) {
            try (var in=Utopia.class.getResourceAsStream("/defaults/utopia/supply.json")) {
                write(delivery,Objects.requireNonNull(in).readAllBytes());
            }
        }
        if (Files.size(delivery)>16384) throw new IOException("Oversized "+delivery);
        var shipment=JSON.fromJson(Files.readString(delivery),IncidentSite.class);
        shipment.validate(shipment.polygon(null));
        if (!shipment.shipment() || !shipment.owner().equals("HILL") || sites.putIfAbsent("supply",shipment)!=null)
            throw new IOException("Invalid supply profile");
        if (sites.size()<2) throw new IOException("At least two incidents required");
        if (!Files.notExists(file)) {
            if (Files.size(file)>65536) throw new IOException("Oversized "+file);
            state=Objects.requireNonNull(JSON.fromJson(Files.readString(file),State.class));
            if (state.phase==null || state.id==null || !state.boxes.containsAll(state.opened)
                    || !state.boxes.containsAll(state.opening.keySet()) || state.opening.containsValue(null)
                    || !Collections.disjoint(state.opened,state.opening.keySet()))
                throw new IOException("Invalid incident crate journal");
            if (state.phase!=Phase.WAIT) state.site.validate(state.area);
            if ((state.phase==Phase.FIGHT || state.phase==Phase.LOOT || state.phase==Phase.SUPPLY) && !placeBoxes())
                finish("Ошибка восстановления ящиков. Отмена без потерь");
        } else {
            state=new State();
            state.seconds=delay();
        }
    }

    private static void write(Path file,byte[] bytes) throws IOException {
        if (bytes.length>65536) throw new IOException("Oversized "+file);
        DurableFiles.write(file,bytes);
    }

    private boolean save(State next) {
        try {
            write(file,JSON.toJson(next).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            state=next;
            return true;
        } catch (IOException|RuntimeException ex) {
            Performance.saveError();
            if (!failed) Utopia.LOGGER.error("Cannot save incidents, suspending",ex);
            failed=true;
            return false;
        }
    }

    @SubscribeEvent
    public static void start(ServerStartedEvent e) {
        for (var level:e.getServer().getAllLevels()) if (CityBoundaries.isLesetsk(level)) {
            try { active=new Incidents(level); }
            catch (IOException|RuntimeException ex) { Utopia.LOGGER.error("City incidents unavailable",ex); }
        }
    }

    @SubscribeEvent
    public static void stop(ServerStoppingEvent e) {
        if (active==null) return;
        active.save(active.state);
        active.mobs.clear(active.level,active.state.id);
        active=null;
    }

    public static Integer markerHeight(ServerLevel level,int x,int z) {
        if (active==null || active.level!=level || active.state.site==null) return null;
        var center=active.state.site.center();
        return center.get(0)==x && center.get(2)==z?center.get(1):null;
    }

    /** Check event ownership, not the NPC name, skin or its current coordinates. */
    public static boolean eventNpc(net.minecraft.world.entity.LivingEntity entity) {
        var a=active;
        return a!=null && a.level==entity.level() && (a.state.phase==Phase.FIGHT || a.state.phase==Phase.SUPPLY)
                && NewPlayerNpcCompat.owned(entity,a.state.id);
    }

    public static boolean inside(ServerLevel level,double x,double z) {
        var a=active;
        return a!=null && a.level==level && (a.state.phase==Phase.FIGHT || a.state.phase==Phase.LOOT || a.state.phase==Phase.SUPPLY)
                && a.state.area.contains(x,z);
    }

    /** Personal radio offers wait until the global incident is idle. */
    public static boolean refugeeBusy(ServerLevel level) {
        return active!=null && active.level==level && active.state.phase!=Phase.WAIT && active.state.phase!=Phase.CANCEL;
    }

    public static boolean fighting(Shop.Station owner) {
        return active!=null && active.state.phase==Phase.FIGHT && active.state.site.owner().equals(owner.name());
    }

    public static boolean closed(Shop.Station owner) { return owner==Shop.Station.MARKET && fighting(owner); }

    public static boolean unlocked(ServerLevel level,BlockPos pos) {
        return active!=null && !active.failed && active.level==level && active.state.phase==Phase.LOOT
                && active.state.seconds>2 && active.state.boxes.contains(pos.asLong())
                && !active.state.opened.contains(pos.asLong()) && !active.state.opening.containsKey(pos.asLong());
    }

    public enum Claim { GRANTED, ALREADY_GRANTED, DENIED, SAVE_FAILED, RETRY }

    public static boolean beginOpening(ServerLevel level,BlockPos pos) {
        if (!unlocked(level,pos) || !IndustrialCrateBlock.incidentOpening(level.getBlockState(pos))) return false;
        var a=active;
        a.state.opening.put(pos.asLong(),level.random.nextLong());
        if (a.save(a.state)) return true;
        a.state.opening.remove(pos.asLong());
        return false;
    }

    public static Claim finishOpening(ServerLevel level,BlockPos pos) {
        var a=active;
        long key=pos.asLong();
        if (a==null || a.level!=level || a.state.phase!=Phase.LOOT || a.state.seconds<=0
                || !a.state.boxes.contains(key) || !IndustrialCrateBlock.incidentOpening(level.getBlockState(pos)))
            return Claim.DENIED;
        if (a.state.opened.contains(key)) return Claim.ALREADY_GRANTED;
        Long seed=a.state.opening.get(key);
        if (seed==null) return Claim.DENIED;
        if (a.failed) return Claim.SAVE_FAILED;
        if (a.delivering) return Claim.RETRY;
        a.delivering=true;
        try {
            return a.deliver(pos,seed);
        } finally {
            a.delivering=false;
        }
    }

    private Claim deliver(BlockPos pos,long seed) {
        // Stage the actual drops on the server thread in one tick. They cannot be picked
        // up before commit. No opened marker is written until every spawn has succeeded.
        var staged=new ArrayList<ItemEntity>();
        boolean committed=false;
        try {
            var items=FieldLoot.incident(owner(),RandomSource.create(seed));
            if (level.getGameRules().getBoolean(GameRules.RULE_DOBLOCKDROPS)) {
                for (var item:items) {
                    var drop=new ItemEntity(level,pos.getX()+0.25+level.random.nextDouble()*0.5,
                            pos.getY()+1.125+level.random.nextDouble()*0.5,
                            pos.getZ()+0.25+level.random.nextDouble()*0.5,item);
                    IncidentDropAccess.mark(drop,state.id);
                    drop.setNeverPickUp();
                    staged.add(drop);
                    if (!level.addFreshEntity(drop) || drop.isRemoved()) return Claim.RETRY;
                }
            }
            if (state.phase!=Phase.LOOT || !IndustrialCrateBlock.incidentOpening(level.getBlockState(pos)))
                return Claim.DENIED;
            committed=commitOpening(pos.asLong());
            return committed ? Claim.GRANTED : Claim.SAVE_FAILED;
        } finally {
            for (var drop:staged) {
                if (committed) drop.setDefaultPickUpDelay();
                else drop.discard();
            }
        }
    }

    private boolean commitOpening(long key) {
        Long seed=state.opening.remove(key);
        state.opened.add(key);
        if (save(state)) return true;
        state.opened.remove(key);
        if (seed!=null) state.opening.put(key,seed);
        return false;
    }

    /** Compatibility for direct callers that take ownership of the returned stacks. */
    @Deprecated
    public static List<ItemStack> claim(ServerLevel level,BlockPos pos) {
        if (!unlocked(level,pos)) return List.of();
        var a=active;
        var items=FieldLoot.incident(a.owner(),level.random);
        return a.commitOpening(pos.asLong()) ? items : List.of();
    }

    private Shop.Station owner() { return Shop.Station.valueOf(state.site.owner()); }
    private int delay() { return level.random.nextIntBetweenInclusive(35,55)*60; }
    private void announce(String text) {
        level.getServer().getPlayerList().broadcastSystemMessage(Component.literal("§6Лесецк • §f"+text),false);
    }
    private int playerCount() {
        int count=0;
        for (var player:level.players()) if (!(player instanceof FakePlayer) && !player.isSpectator()) count++;
        return count;
    }

    private boolean warn(IncidentSite site) {
        if (failed || state.phase!=Phase.WAIT || site==null) return false;
        State next=new State();
        next.site=site;
        next.last=site.id();
        next.phase=Phase.WARNING;
        next.seconds=180;
        next.area=site.polygon(CityBoundaries.district(MapDistrict.BLACK_MARKET));
        if (!save(next)) return false;
        announce(site.title()+" • Через 3 минуты в отмеченной области включится PvP");
        sync();
        return true;
    }

    private void choose() {
        var choices=new ArrayList<IncidentSite>();
        for (var site:sites.values()) if (!state.last.equals(site.id())) {
            int weight=site.weight();
            if (Market.critical(Shop.Station.valueOf(site.owner()))) weight=site.shipment()?weight*2:weight/2;
            choices.addAll(Collections.nCopies(weight,site));
        }
        warn(choices.get(level.random.nextInt(choices.size())));
    }

    static BlockPos pos(List<Integer> point) { return new BlockPos(point.get(0),point.get(1),point.get(2)); }

    private void begin(int online) {
        var site=state.site;
        var next=new State();
        next.site=site;
        next.area=state.area;
        next.last=site.id();
        next.phase=site.shipment()?Phase.SUPPLY:Phase.FIGHT;
        next.seconds=site.minutes()*60;
        var boxes=new ArrayList<>(site.crates());
        Collections.shuffle(boxes);
        int target=site.shipment()?boxes.size():site.minimum()+level.random.nextInt(2);
        for (var point:boxes) {
            var p=pos(point);
            if (level.isEmptyBlock(p)) next.boxes.add(p.asLong());
            if (next.boxes.size()==target) break;
        }
        for (int i=0;i<site.npcs().size();i++) {
            var p=pos(site.npcs().get(i));
            if (level.getBlockState(p).getCollisionShape(level,p).isEmpty()
                    && level.getBlockState(p.above()).getCollisionShape(level,p.above()).isEmpty())
                next.alive.add(i);
        }
        Collections.shuffle(next.alive);
        next.total=site.shipment()?Math.min(next.alive.size(),level.random.nextBoolean()?0:level.random.nextIntBetweenInclusive(1,3))
                :site.count(online);
        if (next.alive.size()<next.total || next.boxes.size()<site.minimum()) {
            Utopia.LOGGER.warn("Blocked sites for {}: {} valid spawns, {} boxes",site.id(),next.alive.size(),next.boxes.size());
            finish("Недостаточно свободных точек. Отмена без потерь");
            return;
        }
        next.alive=new ArrayList<>(next.alive.subList(0,next.total));
        if (!save(next)) return;
        if (!placeBoxes()) { finish("Ошибка размещения ящиков. Отмена без потерь"); return; }
        if (site.shipment()) {
            announce(site.title()+" • Супермаркет • PvP • Пустой рукой берите до трёх ящиков. Сдайте Бодяну по $8. Монтировка — еда и штраф репутации.");
            return;
        }
        announce(site.title()+" • PvP включено • Целей: "+state.total+" • $"+site.price()+" за жетон • "+consequence());
    }

    private String consequence() {
        if (state.site.shipment()) return "До 3 ящиков Бодяну • Монтировка: −3 реп.";
        return switch (owner()) {
            case MARKET -> state.phase==Phase.WARNING?"Спектр приостановит торговлю":"Спектр закрыт. Риск потери половины склада";
            case HILL -> "Под угрозой поставки Бодяна";
            case MEDICAL -> "Под угрозой запас медикаментов Дока";
            case EDIK -> throw new IllegalStateException("Incidents do not target the trainer");
        };
    }

    public record Supply(UUID id,List<Long> boxes) {}

    public static Supply supply(ServerLevel level) {
        var a=active;
        return a!=null && a.level==level && a.state.phase==Phase.SUPPLY
                ? new Supply(a.state.id,List.copyOf(a.state.boxes)) : null;
    }

    public static boolean collect(ServerPlayer player,BlockPos pos,boolean pry) {
        var a=active;
        if (a==null || a.failed || a.level!=player.level() || a.state.phase!=Phase.SUPPLY
                || player instanceof FakePlayer || player.isSpectator() || !player.isAlive()
                || player.containerMenu!=player.inventoryMenu || !player.inventoryMenu.getCarried().isEmpty()
                || !pos.closerToCenterThan(player.position(),6) || !a.level.getBlockState(pos).is(Utopia.PINE.get())) return false;
        int slot=a.state.boxes.indexOf(pos.asLong());
        if (slot<0 || (Market.collected(a.state.id)&(1L<<slot))!=0) return false;
        if (!NewPlayerExperience.canStart(player)) { NewPlayerExperience.hint(player,NewPlayerExperience.LOCKED); return false; }
        if (!Shipment.take(player,a.state.id,slot,pry)) return false;
        a.level.setBlockAndUpdate(pos,Utopia.PINE.get().defaultBlockState().setValue(com.makar.utopia.crate.PineCrate.OPEN,true));
        a.level.playSound(null,pos,Utopia.CRATE_OPEN_1.get(),net.minecraft.sounds.SoundSource.BLOCKS,1,1);
        return true;
    }

    private net.minecraft.world.level.block.Block boxType() {
        return state.site.shipment()?Utopia.PINE.get():Utopia.INCIDENT_CRATE.get();
    }

    private boolean placeBoxes() {
        for (long key:state.boxes) {
            var p=BlockPos.of(key);
            if (!state.site.shipment()) {
                // Older saves only recorded OPENING in the chunk.
                if (state.phase==Phase.LOOT && !state.opened.contains(key)
                        && IndustrialCrateBlock.incidentOpening(level.getBlockState(p)))
                    state.opening.computeIfAbsent(key,unused->level.random.nextLong());
                if (!IndustrialCrateBlock.restoreIncident(level,p,state.opening.containsKey(key),state.opened.contains(key)))
                    return false;
                continue;
            }
            var block=boxType();
            var target=block.defaultBlockState();
            target=target.setValue(com.makar.utopia.crate.PineCrate.OPEN,
                    (Market.collected(state.id)&(1L<<state.boxes.indexOf(key)))!=0);
            if (level.getBlockState(p)!=target && ((!level.isEmptyBlock(p) && !level.getBlockState(p).is(block))
                    || !level.setBlockAndUpdate(p,target))) return false;
            com.makar.utopia.crate.PineCrate.shipment(level,p,state.id);
        }
        return true;
    }

    private boolean finish(String message) {
        if (delivering) return false;
        state.phase=Phase.CANCEL;
        if (!save(state)) return false;
        mobs.clear(level,state.id);
        for (long key:state.boxes) {
            var p=BlockPos.of(key);
            if (level.getBlockState(p).is(boxType())) level.removeBlock(p,false);
        }
        var next=new State();
        next.seconds=delay();
        next.last=state.last;
        if (!save(next)) return false;
        visitors.clear();
        announce(message);
        sync();
        return true;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void drops(LivingDropsEvent e) {
        var a=active;
        if (a==null || a.level!=e.getEntity().level() || (a.state.phase!=Phase.FIGHT && a.state.phase!=Phase.SUPPLY) || a.state.seconds==0) return;
        var s=a.state;
        Integer slot=a.mobs.killed(e.getEntity(),s.id);
        if (slot==null || !s.alive.remove(slot)) return;
        if (!a.save(s)) { s.alive.add(slot); return; }
        a.mobs.reward(e,s.id,s.site);
        for (var drop:e.getDrops()) IncidentDropAccess.mark(drop,s.id);
        if (!s.site.shipment() && e.getSource().getEntity() instanceof ServerPlayer player && !player.isCreative())
            Market.participation(player,a.owner());
    }

    @SubscribeEvent
    public static void tick(TickEvent.LevelTickEvent e) {
        if (active!=null && e.level==active.level && e.phase==TickEvent.Phase.END && e.level.getGameTime()%20==0) {
            long started=Performance.Time.INCIDENT_TICK.start();
            try { active.update(); }
            finally { Performance.Time.INCIDENT_TICK.end(started); }
        }
    }

    private void update() {
        var s=state;
        if (failed) {
            if (level.getGameTime()%200==0 && save(s)) failed=false;
            return;
        }
        if (s.phase==Phase.CANCEL) { finish("Происшествие завершено"); return; }
        advance(playerCount());
    }

    private void advance(int count) {
        var s=state;
        if (count==0) return;
        if (s.seconds>0) s.seconds--;
        switch (s.phase) {
            case WAIT -> {
                if (s.seconds==0 && count>=2 && BanditConfig.ENABLED.get()) choose();
                else if (s.seconds>0 && s.seconds%60==0) save(s);
                return; // warn() publishes and synchronizes the transition itself.
            }
            case WARNING -> {
                if (s.seconds==0) {
                    begin(count);
                    if (!failed && state.phase!=Phase.WAIT) sync();
                    return;
                }
            }
            case FIGHT -> {
                if (s.alive.isEmpty() || s.seconds==0) {
                    boolean won=s.alive.isEmpty();
                    if (!save(s) || !Market.resolve(owner(),s.id,won)) return;
                    if (!won) { finish(s.site.title()+" • Провал. Запасы торговца сократились"); return; }
                    s.phase=Phase.LOOT;
                    s.seconds=600;
                    if (!save(s)) return;
                    announce(s.site.title()+" • Зачистка завершена. Ящики доступны 10 минут, PvP остаётся активным");
                    sync();
                    return;
                } else if (!mobs.update(level,s.id,s.site,s.alive)) {
                    finish("Ошибка появления NPC. Отмена без потерь");
                    return;
                }
            }
            case SUPPLY -> {
                if (s.seconds==0 || Long.bitCount(Market.collected(s.id))>=s.boxes.size()) {
                    finish("Остатки товаров • Сбор закончен. Взятые ящики можно сдать Бодяну.");
                    return;
                }
                mobs.update(level,s.id,s.site,s.alive);
            }
            case LOOT -> { if (s.seconds==0) { finish("Сбор добычи завершён"); return; } }
        }
        if (state.seconds%15==0 && !save(state)) return;
        sync();
    }

    private void sync() {
        var s=state;
        MapNetwork.Incident info=s.phase==Phase.WAIT?new MapNetwork.Incident(null,"","","",0,0):
                new MapNetwork.Incident(s.area,s.site.title(),switch (s.phase) {
                    case WARNING -> "До начала";
                    case SUPPLY -> "PvP • Ящиков: "+(s.boxes.size()-Long.bitCount(Market.collected(s.id)));
                    case LOOT -> "Ящики • PvP";
                    default -> "PvP • "+(s.total-s.alive.size())+"/"+s.total+" • $"+s.site.price();
                }+" • "+String.format(Locale.ROOT,"%02d:%02d",s.seconds/60,s.seconds%60),
                        s.phase==Phase.LOOT?"Откройте промышленные ящики монтировкой":consequence(),
                        s.site.center().get(0),s.site.center().get(2));
        Performance.Snapshot.INCIDENT.built();
        Set<UUID> current=new HashSet<>();
        for (var player:level.players()) {
            if (player instanceof FakePlayer) continue;
            MapNetwork.sendIncident(player,info);
            if (inside(level,player.getX(),player.getZ())) {
                current.add(player.getUUID());
                if (visitors.add(player.getUUID()))
                    player.sendSystemMessage(Component.literal(NewPlayerExperience.protectedPlayer(player)
                            ?"§6Участие в происшествиях станет доступно после завершения обучения"
                            :"§cВнимание! В зоне происшествия разрешено PvP"));
            }
        }
        visitors.retainAll(current);
    }

    @SubscribeEvent
    public static void commands(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("incident").requires(src -> src.hasPermission(2))
                .then(Commands.literal("status").executes(c -> {
                    if (active==null) return 0;
                    var s=active.state;
                    c.getSource().sendSuccess(() -> Component.literal(s.phase+" "+(s.site==null?"":s.site.id())
                            +" • "+s.seconds+" с • Осталось целей: "+s.alive.size()),false);
                    return 1;
                }))
                .then(Commands.literal("stop").executes(c -> active!=null && active.state.phase!=Phase.WAIT
                        && active.finish("Происшествие остановлено администратором")?1:0))
                .then(Commands.literal("start").then(Commands.argument("site",StringArgumentType.word())
                        .suggests((c,b) -> SharedSuggestionProvider.suggest(active==null?Set.<String>of():active.sites.keySet(),b))
                        .executes(c -> active!=null && active.warn(active.sites.get(StringArgumentType.getString(c,"site")))?1:0))));
    }
}
