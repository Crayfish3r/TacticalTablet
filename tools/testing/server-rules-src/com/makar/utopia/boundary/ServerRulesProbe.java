package com.makar.utopia.boundary;

import com.makar.utopia.Utopia;
import com.makar.utopia.crate.CrateRewardsProbe;
import com.makar.utopia.shop.ShopCatalogProbe;
import com.makar.utopia.survival.Supplies;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;

import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
public final class ServerRulesProbe {
    private static final BlockPos FIRST_POSITION = new BlockPos(-24, 80, 8);
    private static final BlockPos FIXTURE = new BlockPos(32, 80, 12);
    private static final BlockPos OUTSIDE = new BlockPos(446, 80, 12);
    private static final BlockPos HILL_CENTER = new BlockPos(50, 80, -8);
    private static boolean ran;

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void verify(TickEvent.LevelTickEvent event) throws IOException, ReflectiveOperationException {
        if (ran || event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)
                || level.dimension() != Level.OVERWORLD) return;
        ran = true;
        if (Boolean.getBoolean("utopia.safeProbe")) {
            com.makar.utopia.shop.SafeLifecycleProbe.verify(level);
            level.getServer().halt(false);
            return;
        }
        if (Boolean.getBoolean("utopia.creativeProbe")) {
            com.makar.utopia.shop.CreativeFreedomProbe.verify(level);
            level.getServer().halt(false);
            return;
        }
        String marketPhase=System.getProperty("utopia.marketProbe");
        if (marketPhase!=null) {
            if (marketPhase.equals("batch")) {
                com.makar.utopia.shop.BatchSaleProbe.verify(player(level,"BatchProbe"),player(level,"BatchSwap"));
            } else if (marketPhase.equals("snapshots")) {
                ShopCatalogProbe.verify();
                com.makar.utopia.shop.EconomySnapshotProbe.main(new String[0]);
            } else if (marketPhase.equals("test") || marketPhase.equals("restart")) {
                ShopCatalogProbe.verify();
                com.makar.utopia.shop.UsedItemsProbe.market(player(level,marketPhase.equals("restart")?"MarketRestart":"MarketProbe"),marketPhase);
            } else if (!marketPhase.equals("seed")) throw new AssertionError("Unknown market phase");
            Utopia.LOGGER.info("MARKET_FORGE_PROBE PASSED phase={}",marketPhase);
            level.getServer().halt(false);
            return;
        }
        var config = LesetskConfig.load(level.getServer().getWorldPath(new LevelResource("serverconfig")));
        level.setDefaultSpawnPos(FIRST_POSITION, 0);

        var player = player(level, "RulesProbe");
        player.moveTo(Vec3.atBottomCenterOf(FIRST_POSITION));
        post(new PlayerEvent.PlayerLoggedInEvent(player));
        checkHill(config, player, "first login");

        // A saved player stays in place on reconnect even with no Utopia-specific player data.
        var directory = level.getServer().getWorldPath(LevelResource.PLAYER_DATA_DIR);
        Files.createDirectories(directory);
        NbtIo.writeCompressed(new CompoundTag(), directory.resolve(player.getStringUUID() + ".dat").toFile());
        move(player, FIRST_POSITION);
        post(new PlayerEvent.PlayerLoggedOutEvent(player));
        post(new PlayerEvent.PlayerLoggedInEvent(player));
        check(player.blockPosition().equals(FIRST_POSITION), "returning player kept their location");
        post(new PlayerEvent.PlayerRespawnEvent(player, true));
        check(player.blockPosition().equals(FIRST_POSITION), "End return kept its vanilla location");
        check(player.getInventory().countItem(Utopia.CROWBAR.get()) == 0, "no kit on login or End return");

        player.teleportTo(level.getServer().getLevel(Level.NETHER), 0.5, 80, 0.5, 0, 0);
        var oldPlayer = player(level, "OldConnection");
        player.connection.player = oldPlayer;
        post(new PlayerEvent.PlayerRespawnEvent(player, false));
        CityBoundaries.tick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
        check(player.serverLevel() != level && player.getInventory().countItem(Utopia.CROWBAR.get()) == 0,
                "wait until the connection points to the new player");
        player.connection.player = player;
        CityBoundaries.tick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
        check(player.serverLevel() == level, "death returned to the city dimension");
        checkHill(config, player, "death respawn");
        CityBoundaries.tick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
        post(new PlayerEvent.PlayerLoggedOutEvent(player));
        post(new PlayerEvent.PlayerLoggedInEvent(player));
        var inventory = player.getInventory();
        check(inventory.countItem(Utopia.CROWBAR.get()) == 1 && inventory.countItem(Supplies.CANNED_SALO.get()) == 1
                && inventory.countItem(Supplies.HARDTACK.get()) == 4 && inventory.countItem(Supplies.VODKA.get()) == 1
                && inventory.countItem(Supplies.ENERGY_DRINK.get()) == 1, "one death kit across ticks and reconnect");

        com.makar.utopia.shop.ContractServerProbe.verify(player);
        interactions(level, player);
        var attacker = player(level, "RulesAttacker");
        move(attacker, HILL_CENTER);
        move(player, HILL_CENTER);
        check(post(new LivingAttackEvent(player, level.damageSources().playerAttack(attacker), 2)), "Hill PvP blocked");
        attacker.setGameMode(GameType.CREATIVE);
        check(!post(new LivingAttackEvent(player, level.damageSources().playerAttack(attacker), 2)), "creative attack bypass");

        move(player, OUTSIDE);
        CityBoundaries.tick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
        check(config.perimeter().contains(player.getX(), player.getZ()), "perimeter enforced in survival");
        player.setGameMode(GameType.CREATIVE);
        move(player, OUTSIDE);
        CityBoundaries.tick(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player));
        check(player.blockPosition().equals(OUTSIDE), "creative perimeter bypass");

        CrateRewardsProbe.verify(level);
        ShopCatalogProbe.verify();
        Utopia.LOGGER.info("SERVER_RULES_PROBE PASSED: spawn, reconnect, respawn, interactions, particles, PvP, perimeter");
        level.getServer().halt(false);
    }

    @SuppressWarnings("unchecked")
    private static void interactions(ServerLevel level, ServerPlayer player) throws ReflectiveOperationException {
        move(player, FIXTURE.north());
        level.setBlockAndUpdate(FIXTURE.below(), Blocks.STONE.defaultBlockState());
        var door = Blocks.OAK_DOOR.defaultBlockState();
        level.setBlockAndUpdate(FIXTURE, door);
        level.setBlockAndUpdate(FIXTURE.above(), door.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
        player.setShiftKeyDown(true);
        click(player, FIXTURE, Items.DIRT.getDefaultInstance());
        player.setShiftKeyDown(false);
        check(level.getBlockState(FIXTURE).getValue(BlockStateProperties.OPEN), "door opens while sneaking with an item in hand");
        level.setBlockAndUpdate(FIXTURE.above(), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(FIXTURE, Blocks.OAK_FENCE_GATE.defaultBlockState());
        click(player, FIXTURE, Items.DIRT.getDefaultInstance());
        check(level.getBlockState(FIXTURE).getValue(BlockStateProperties.OPEN), "fence gate opens with an item in hand");
        click(player, FIXTURE, ItemStack.EMPTY);
        check(!level.getBlockState(FIXTURE).getValue(BlockStateProperties.OPEN), "fence gate closes");
        level.setBlockAndUpdate(FIXTURE, Blocks.OAK_TRAPDOOR.defaultBlockState());
        click(player, FIXTURE, ItemStack.EMPTY);
        check(level.getBlockState(FIXTURE).getValue(BlockStateProperties.OPEN), "trapdoor opens");

        level.setBlockAndUpdate(FIXTURE, Blocks.STONE_BUTTON.defaultBlockState()
                .setValue(BlockStateProperties.ATTACH_FACE, AttachFace.FLOOR));
        click(player, FIXTURE, ItemStack.EMPTY);
        check(level.getBlockState(FIXTURE).getValue(BlockStateProperties.POWERED), "button powers");
        level.setBlockAndUpdate(FIXTURE, Blocks.STONE_PRESSURE_PLATE.defaultBlockState());
        move(player, FIXTURE);
        var plate = level.getBlockState(FIXTURE);
        plate.entityInside(level, FIXTURE, player);
        check(level.getBlockState(FIXTURE).getValue(BlockStateProperties.POWERED), "pressure plate powers");

        move(player, FIXTURE.north());
        level.setBlockAndUpdate(FIXTURE, Blocks.CHEST.defaultBlockState());
        click(player, FIXTURE, ItemStack.EMPTY);
        check(player.containerMenu == player.inventoryMenu, "chest remains blocked in survival");
        check(!player.gameMode.destroyBlock(FIXTURE), "breaking remains blocked in survival");
        var frame = EntityType.ITEM_FRAME.create(level);
        check(post(new PlayerInteractEvent.EntityInteract(player, InteractionHand.MAIN_HAND, frame)), "frame remains protected");

        var color = (EntityDataAccessor<Integer>) ObfuscationReflectionHelper
                .findField(LivingEntity.class, "f_20962_").get(null);
        player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 1200));
        player.doTick();
        check(player.getEntityData().get(color) == 0, "survival effects hidden");
        player.setGameMode(GameType.CREATIVE);
        player.doTick();
        check(player.getEntityData().get(color) != 0, "ongoing effects become visible in creative");
        click(player, FIXTURE, ItemStack.EMPTY);
        check(player.containerMenu != player.inventoryMenu, "creative chest access");
        player.closeContainer();
        check(player.gameMode.destroyBlock(FIXTURE), "creative breaking");
        check(!post(new PlayerInteractEvent.EntityInteract(player, InteractionHand.MAIN_HAND, frame)), "creative frame access");
        player.setGameMode(GameType.SURVIVAL);
        player.doTick();
        check(player.getEntityData().get(color) == 0, "ongoing effects are hidden again in survival");
    }

    private static ServerPlayer player(ServerLevel level, String name) {
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), name));
        var connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        connection.setProtocol(ConnectionProtocol.PLAY);
        new ServerGamePacketListenerImpl(level.getServer(), connection, player);
        player.setGameMode(GameType.SURVIVAL);
        return player;
    }

    private static void move(ServerPlayer player, BlockPos pos) {
        player.moveTo(Vec3.atBottomCenterOf(pos));
    }

    private static void click(ServerPlayer player, BlockPos pos, ItemStack stack) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        player.gameMode.useItemOn(player, player.serverLevel(), stack, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
    }

    private static boolean post(Event event) {
        return MinecraftForge.EVENT_BUS.post(event);
    }

    private static void checkHill(LesetskConfig config, ServerPlayer player, String scenario) {
        check(config.hill().contains(player.getX(), player.getZ()), scenario + " placed the player on the Hill");
    }

    private static void check(boolean passed, String scenario) {
        if (!passed) throw new AssertionError(scenario);
    }
}
