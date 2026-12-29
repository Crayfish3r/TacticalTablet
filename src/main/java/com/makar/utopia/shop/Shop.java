package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.CityBoundaries;
import com.makar.utopia.darkness.DarknessServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityAttributeCreationEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.UUID;

public final class Shop {
    static final BlockPos POSITION = new BlockPos(60, 85, 22);
    static final double REACH = 6;
    private static final ForgeConfigSpec CONFIG;
    static final ForgeConfigSpec.LongValue STARTING_CENTS;
    static final ForgeConfigSpec.BooleanValue PEOPLE_TRANSFERS;
    static {
        var builder = new ForgeConfigSpec.Builder();
        STARTING_CENTS = builder.comment("Initial balance for a new wallet, in cents.")
                .defineInRange("startingCents", 1000L, 0L, Long.MAX_VALUE);
        PEOPLE_TRANSFERS = builder.comment("Online transfers for NAME_JSON. Disable to suspend player payments; existing worlds keep their configured value.")
                .define("peopleTransfers",true);
        DarknessServer.define(builder);
        CONFIG = builder.build();
    }
    private static final DeferredRegister<EntityType<?>> ENTITIES =
            DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, Utopia.MOD_ID);
    private static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(ForgeRegistries.MENU_TYPES, Utopia.MOD_ID);
    public static final RegistryObject<EntityType<ShopTrader>> TRADER = ENTITIES.register("hill_trader",
            () -> EntityType.Builder.of(ShopTrader::new, MobCategory.MISC).sized(0.6f, 1.8f)
                    .clientTrackingRange(8).updateInterval(2).build("utopia:hill_trader"));
    public static final RegistryObject<EntityType<ShopTrader>> MEDIC = registerTrader("medic");
    public static final RegistryObject<EntityType<ShopTrader>> DARK_TRADER = registerTrader("dark_trader");
    public static final RegistryObject<EntityType<ShopTrader>> EDIK = registerTrader("edik");
    public static final RegistryObject<MenuType<TrainingMenu>> TRAINING_MENU =
            MENUS.register("edik_training", () -> IForgeMenuType.create(TrainingMenu::new));
    public static final RegistryObject<MenuType<ShopMenu>> MENU =
            MENUS.register("hill_shop", () -> IForgeMenuType.create(ShopMenu::new));

    private Shop() { }

    public enum Station {
        HILL("hill_shop", POSITION, TRADER),
        MEDICAL("medic_shop", new BlockPos(53, 85, 21), MEDIC),
        MARKET("black_market_shop", new BlockPos(-304, 63, -223), DARK_TRADER),
        EDIK("edik_training", new BlockPos(-134, 63, 127), Shop.EDIK);

        final String id;
        final BlockPos position;
        final RegistryObject<EntityType<ShopTrader>> trader;

        Station(String id, BlockPos position, RegistryObject<EntityType<ShopTrader>> trader) {
            this.id = id;
            this.position = position;
            this.trader = trader;
        }

        public BlockPos position() { return position; }

        public String titleKey() { return trader.get().getDescriptionId(); }

        int floorSearchRadius() { return this == MARKET ? 3 : 0; }

        UUID identity(ServerLevel level) {
            return UUID.nameUUIDFromBytes(("utopia:" + id + ":" + level.dimension().location() + ":" + position.asLong())
                    .getBytes(StandardCharsets.UTF_8));
        }
    }

    private static RegistryObject<EntityType<ShopTrader>> registerTrader(String id) {
        return ENTITIES.register(id, () -> EntityType.Builder.of(ShopTrader::new, MobCategory.MISC)
                .sized(0.6f, 1.8f).clientTrackingRange(8).updateInterval(2).build("utopia:" + id));
    }

    public static void register(FMLJavaModLoadingContext context) {
        var bus = context.getModEventBus();
        ENTITIES.register(bus);
        MENUS.register(bus);
        bus.addListener(Shop::attributes);
        DarknessServer.register(bus, CONFIG);
        context.registerConfig(ModConfig.Type.SERVER, CONFIG, "utopia-shop.toml");
        ShopNetwork.register();
    }

    private static void attributes(EntityAttributeCreationEvent event) {
        for (Station station : Station.values()) event.put(station.trader.get(), Mob.createMobAttributes().build());
    }

    static UUID station(ServerLevel level) {
        return Station.HILL.identity(level);
    }

    public static String dollars(long cents) {
        long dollars = cents / 100;
        long fraction = cents % 100;
        return fraction == 0 ? "$" + dollars : String.format(Locale.ROOT, "$%d.%02d", dollars, fraction);
    }

    @Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
    public static final class Placement {
        private static ServerLevel reportedLevel;
        private static final EnumMap<Station, String> REPORTED = new EnumMap<>(Station.class);

        private Placement() { }

        @SubscribeEvent
        public static void tick(TickEvent.LevelTickEvent event) {
            if (event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)
                    || !CityBoundaries.isLesetsk(level) || level.getGameTime() % 20 != 0) return;
            for (Station station : Station.values()) place(level, station);
        }

        private static void place(ServerLevel level, Station shop) {
            BlockPos position = shop.position;
            ChunkPos pos = new ChunkPos(position);
            var chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
            if (chunk == null || !chunk.getFullStatus().isOrAfter(FullChunkStatus.FULL)
                    || !level.areEntitiesLoaded(pos.toLong())) return;

            UUID station = shop.identity(level);
            AABB column = new AABB(pos.getMinBlockX(), level.getMinBuildHeight(), pos.getMinBlockZ(),
                    pos.getMaxBlockX() + 1, level.getMaxBuildHeight(), pos.getMaxBlockZ() + 1);
            var owned = level.getEntitiesOfClass(ShopTrader.class, column, entity -> entity.owns(station));
            var canonical = level.getEntity(station);
            ShopTrader keeper = canonical instanceof ShopTrader trader && trader.owns(station) ? trader
                    : owned.stream().findFirst().orElse(null);
            if (keeper != null) {
                for (ShopTrader duplicate : owned) {
                    if (duplicate != keeper) duplicate.discard();
                }
                if (shop == Station.MARKET && placementProblem(level, shop, position.atY(keeper.floorY())) != null) {
                    var floor = floor(level, shop);
                    if (floor.isPresent()) {
                        keeper.setFloorY(floor.getAsInt());
                        REPORTED.remove(shop);
                    } else {
                        report(level, shop, "no clear standing position within " + shop.floorSearchRadius() + " blocks vertically");
                    }
                } else {
                    REPORTED.remove(shop);
                }
                return;
            }
            if (canonical != null) {
                report(level, shop, "station UUID is already in use");
                return;
            }
            var floor = floor(level, shop);
            if (floor.isEmpty()) {
                report(level, shop, placementProblem(level, shop, position)
                        + (shop.floorSearchRadius() == 0 ? "" :
                        ". No clear standing position within " + shop.floorSearchRadius() + " blocks vertically"));
                return;
            }
            ShopTrader trader = shop.trader.get().create(level);
            if (trader == null) {
                report(level, shop, "could not create the trader");
                return;
            }
            trader.claim(station);
            int y = floor.getAsInt();
            trader.setFloorY(y);
            trader.moveTo(position.getX() + 0.5, y, position.getZ() + 0.5, 0, 0);
            if (level.addFreshEntity(trader)) {
                REPORTED.remove(shop);
                if (y != position.getY()) {
                    Utopia.LOGGER.info("Utopia trader placed at {} in {}", position.atY(y).toShortString(),
                            level.dimension().location());
                }
            } else report(level, shop, "the world rejected the entity");
        }

        private static OptionalInt floor(ServerLevel level, Station shop) {
            return TraderFloor.find(shop.position.getY(), shop.floorSearchRadius(),
                    y -> placementProblem(level, shop, shop.position.atY(y)) == null);
        }

        private static String placementProblem(ServerLevel level, Station shop, BlockPos position) {
            if (level.isOutsideBuildHeight(position) || !level.getWorldBorder().isWithinBounds(position)) {
                return "outside the world bounds";
            }
            BlockPos below = position.below();
            if (!Block.canSupportCenter(level, below, Direction.UP)) return "missing solid support";
            AABB body = shop.trader.get().getDimensions()
                    .makeBoundingBox(position.getX() + 0.5, position.getY(), position.getZ() + 0.5);
            var floor = level.getBlockState(below).getCollisionShape(level, below, CollisionContext.empty())
                    .move(below.getX(), below.getY(), below.getZ());
            if (Shapes.collide(Direction.Axis.Y, body, List.of(floor), -0.01) < -1.0E-6) return "support does not reach foot level";
            if (level.getBlockCollisions(null, body).iterator().hasNext()) return "blocked model volume";
            if (level.containsAnyLiquid(body)) return "liquid in model volume";
            return null;
        }

        private static void report(ServerLevel level, Station shop, String message) {
            if (reportedLevel != level) {
                REPORTED.clear();
                reportedLevel = level;
            }
            if (message.equals(REPORTED.put(shop, message))) return;
            Utopia.LOGGER.warn("Utopia trader could not spawn in {} at {}: {}",
                    level.dimension().location(), shop.position.toShortString(), message);
        }

        @SubscribeEvent
        public static void unloaded(net.minecraftforge.event.level.LevelEvent.Unload event) {
            if (event.getLevel() == reportedLevel) {
                reportedLevel = null;
                REPORTED.clear();
            }
        }
    }
}
