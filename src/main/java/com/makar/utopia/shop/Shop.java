package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.CityBoundaries;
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
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class Shop {
    static final BlockPos POSITION = new BlockPos(60, 85, 22);
    static final double REACH = 6;
    private static final ForgeConfigSpec CONFIG;
    static final ForgeConfigSpec.LongValue STARTING_CENTS;
    static {
        var builder = new ForgeConfigSpec.Builder();
        STARTING_CENTS = builder.comment("Initial balance for a new wallet, in cents.")
                .defineInRange("startingCents", 1000L, 0L, Long.MAX_VALUE);
        CONFIG = builder.build();
    }
    private static final DeferredRegister<EntityType<?>> ENTITIES =
            DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, Utopia.MOD_ID);
    private static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(ForgeRegistries.MENU_TYPES, Utopia.MOD_ID);
    public static final RegistryObject<EntityType<ShopTrader>> TRADER = ENTITIES.register("hill_trader",
            () -> EntityType.Builder.of(ShopTrader::new, MobCategory.MISC).sized(0.6f, 1.8f)
                    .clientTrackingRange(8).updateInterval(2).build("utopia:hill_trader"));
    public static final RegistryObject<MenuType<ShopMenu>> MENU =
            MENUS.register("hill_shop", () -> IForgeMenuType.create(ShopMenu::new));

    private Shop() { }

    public static void register(FMLJavaModLoadingContext context) {
        var bus = context.getModEventBus();
        ENTITIES.register(bus);
        MENUS.register(bus);
        bus.addListener(Shop::attributes);
        context.registerConfig(ModConfig.Type.SERVER, CONFIG, "utopia-shop.toml");
        ShopNetwork.register();
    }

    private static void attributes(EntityAttributeCreationEvent event) {
        event.put(TRADER.get(), Mob.createMobAttributes().build());
    }

    static UUID station(ServerLevel level) {
        return UUID.nameUUIDFromBytes(("utopia:hill_shop:" + level.dimension().location() + ":" + POSITION.asLong())
                .getBytes(StandardCharsets.UTF_8));
    }

    public static String dollars(long cents) {
        long dollars = cents / 100;
        long fraction = cents % 100;
        return fraction == 0 ? "$" + dollars : String.format(Locale.ROOT, "$%d.%02d", dollars, fraction);
    }

    @Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
    public static final class Placement {
        private static ServerLevel reportedLevel;
        private static String reportedProblem;

        private Placement() { }

        @SubscribeEvent
        public static void tick(TickEvent.LevelTickEvent event) {
            if (event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)
                    || !CityBoundaries.isLesetsk(level) || level.getGameTime() % 20 != 0) return;
            ChunkPos pos = new ChunkPos(POSITION);
            var chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
            if (chunk == null || !chunk.getFullStatus().isOrAfter(FullChunkStatus.FULL)
                    || !level.areEntitiesLoaded(pos.toLong())) return;

            UUID station = station(level);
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
                reportedProblem = null;
                return;
            }
            if (canonical != null) {
                report(level, "station UUID is already in use");
                return;
            }
            String problem = placementProblem(level);
            if (problem != null) {
                report(level, problem);
                return;
            }
            ShopTrader trader = TRADER.get().create(level);
            if (trader == null) {
                report(level, "could not create the trader");
                return;
            }
            trader.claim(station);
            trader.moveTo(POSITION.getX() + 0.5, POSITION.getY(), POSITION.getZ() + 0.5, 0, 0);
            if (level.addFreshEntity(trader)) reportedProblem = null;
            else report(level, "the world rejected the entity");
        }

        private static String placementProblem(ServerLevel level) {
            if (level.isOutsideBuildHeight(POSITION) || !level.getWorldBorder().isWithinBounds(POSITION)) {
                return "outside the world bounds";
            }
            BlockPos below = POSITION.below();
            if (!Block.canSupportCenter(level, below, Direction.UP)) return "missing solid support";
            AABB body = TRADER.get().getDimensions().makeBoundingBox(POSITION.getX() + 0.5, POSITION.getY(), POSITION.getZ() + 0.5);
            var floor = level.getBlockState(below).getCollisionShape(level, below, CollisionContext.empty())
                    .move(below.getX(), below.getY(), below.getZ());
            if (Shapes.collide(Direction.Axis.Y, body, List.of(floor), -0.01) < -1.0E-6) return "support does not reach foot level";
            if (level.getBlockCollisions(null, body).iterator().hasNext()) return "blocked model volume";
            if (level.containsAnyLiquid(body)) return "liquid in model volume";
            return null;
        }

        private static void report(ServerLevel level, String message) {
            if (reportedLevel == level && message.equals(reportedProblem)) return;
            reportedLevel = level;
            reportedProblem = message;
            Utopia.LOGGER.warn("Utopia trader could not spawn in {} at {}: {}",
                    level.dimension().location(), POSITION.toShortString(), message);
        }

        @SubscribeEvent
        public static void unloaded(net.minecraftforge.event.level.LevelEvent.Unload event) {
            if (event.getLevel() == reportedLevel) {
                reportedLevel = null;
                reportedProblem = null;
            }
        }
    }
}
