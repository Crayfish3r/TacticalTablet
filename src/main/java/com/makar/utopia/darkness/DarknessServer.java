package com.makar.utopia.darkness;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlParser;
import com.electronwill.nightconfig.toml.TomlWriter;
import com.makar.utopia.Utopia;
import com.makar.utopia.environment.EnvironmentSettings;
import com.makar.utopia.environment.WorldClock;
import com.makar.utopia.network.MapNetwork;
import com.makar.utopia.persistence.DurableFiles;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.event.config.ModConfigEvent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.function.UnaryOperator;

import static com.makar.utopia.darkness.DarknessSettings.DEFAULTS;

public final class DarknessServer {
    private final ForgeConfigSpec spec;
    private CommentedFileConfig file;
    private EnvironmentSettings current;
    private volatile Runnable queueReload;

    private DarknessServer(ForgeConfigSpec spec) {
        this.spec = spec;
    }

    public static void define(ForgeConfigSpec.Builder builder) {
        builder.push("darkness");
        builder.define("enabled", DEFAULTS.enabled());
        builder.comment("Extra shade in complete darkness. Zero leaves vanilla lighting unchanged.")
                .defineInRange("darkness", DEFAULTS.darkness(), 0.0, 1.0);
        builder.comment("Effective light level at which the additional shade disappears.")
                .defineInRange("fullLight", DEFAULTS.fullLight(), 1.0, 15.0);
        builder.comment("Keep vanilla Night Vision and underwater Conduit Power lighting.")
                .define("respectNightVision", DEFAULTS.respectNightVision());
        builder.pop();
        EnvironmentSettings.define(builder);
    }

    public static void register(IEventBus modBus, ForgeConfigSpec spec) {
        var controller = new DarknessServer(spec);
        modBus.addListener(controller::loaded);
        modBus.addListener(controller::reloaded);
        MinecraftForge.EVENT_BUS.register(controller);
    }

    private void loaded(ModConfigEvent.Loading event) {
        if (event.getConfig().getSpec() == spec && event.getConfig().getConfigData() instanceof CommentedFileConfig data)
            file = data;
    }

    private void reloaded(ModConfigEvent.Reloading event) {
        // Forge's file watcher may call this on a background thread. Remote config sync is not a file.
        var enqueue = queueReload;
        if (enqueue != null && event.getConfig().getSpec() == spec && event.getConfig().getConfigData() == file)
            enqueue.run();
    }

    private static DarknessSettings readDarkness(CommentedConfig data) {
        Number strength = data.get("darkness.darkness");
        Number threshold = data.get("darkness.fullLight");
        return new DarknessSettings(data.get("darkness.enabled"), strength.doubleValue(), threshold.doubleValue(),
                data.get("darkness.respectNightVision"));
    }

    @SubscribeEvent
    public void start(ServerStartingEvent event) {
        var server = event.getServer();
        try {
            current = EnvironmentSettings.read(file, readDarkness(file));
        } catch (RuntimeException failure) {
            Utopia.LOGGER.error("Cannot read environment settings, using server defaults", failure);
            current = EnvironmentSettings.DEFAULTS;
        }
        WorldClock.serverSettings(current.cycle());
        queueReload = () -> server.execute(() -> {
            if (file == null) return;
            EnvironmentSettings updated;
            try {
                updated = EnvironmentSettings.read(file, readDarkness(file));
            } catch (RuntimeException failure) {
                Utopia.LOGGER.error("Rejected invalid environment reload, keeping previous settings", failure);
                return;
            }
            publish(server, updated);
        });
    }

    @SubscribeEvent
    public void stop(ServerStoppingEvent event) {
        queueReload = null;
        WorldClock.serverSettings(null);
        current = null;
        file = null;
    }

    @SubscribeEvent
    public void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !(player instanceof FakePlayer) && current != null)
            MapNetwork.sendDarkness(player, current);
    }

    private void publish(MinecraftServer server, EnvironmentSettings settings) {
        if (settings.equals(current)) return;
        current = settings;
        WorldClock.serverSettings(settings.cycle());
        for (var player : server.getPlayerList().getPlayers()) MapNetwork.sendDarkness(player, settings);
    }

    @SubscribeEvent
    public void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("darkness").requires(source -> source.hasPermission(2))
                .then(Commands.literal("enable").executes(c -> enabled(c.getSource(), true)))
                .then(Commands.literal("disable").executes(c -> enabled(c.getSource(), false)))
                .then(Commands.literal("strength").then(Commands.argument("value", DoubleArgumentType.doubleArg(0, 1))
                        .executes(c -> change(c.getSource(), old -> new DarknessSettings(old.enabled(),
                                DoubleArgumentType.getDouble(c, "value"), old.fullLight(), old.respectNightVision())))))
                .then(Commands.literal("fulllight").then(Commands.argument("value", DoubleArgumentType.doubleArg(1, 15))
                        .executes(c -> change(c.getSource(), old -> new DarknessSettings(old.enabled(),
                                old.darkness(), DoubleArgumentType.getDouble(c, "value"), old.respectNightVision())))))
                .then(Commands.literal("reset").executes(c -> change(c.getSource(), old -> DEFAULTS)))
                .then(Commands.literal("status").executes(c -> status(c.getSource()))));
    }

    private int enabled(CommandSourceStack source, boolean enabled) {
        return change(source, old -> new DarknessSettings(enabled, old.darkness(), old.fullLight(), old.respectNightVision()));
    }

    private int change(CommandSourceStack source, UnaryOperator<DarknessSettings> change) {
        EnvironmentSettings snapshot;
        try {
            // Edit a detached TOML tree. NightConfig autosave on the live tree could expose a partial reset.
            var path = file.getNioPath();
            CommentedConfig data;
            try (var reader = Files.newBufferedReader(path)) {
                data = new TomlParser().parse(reader);
            }
            var old = readDarkness(data);
            var next = change.apply(old);
            snapshot = EnvironmentSettings.read(data, next);
            if (!next.equals(old)) {
                data.set("darkness.enabled", next.enabled());
                data.set("darkness.darkness", next.darkness());
                data.set("darkness.fullLight", next.fullLight());
                data.set("darkness.respectNightVision", next.respectNightVision());
                DurableFiles.write(path, new TomlWriter().writeToString(data).getBytes(StandardCharsets.UTF_8));
                file.load();
                spec.afterReload();
                if (!snapshot.equals(EnvironmentSettings.read(file, readDarkness(file))))
                    throw new IOException("Environment settings changed during save");
            }
        } catch (IOException | RuntimeException failure) {
            Utopia.LOGGER.error("Cannot save or verify Darkness settings", failure);
            source.sendFailure(Component.translatable("commands.utopia.darkness.error"));
            return 0;
        }
        publish(source.getServer(), snapshot);
        return status(source);
    }

    private int status(CommandSourceStack source) {
        var snapshot = current.darkness();
        source.sendSuccess(() -> Component.translatable("commands.utopia.darkness.status",
                Component.translatable(snapshot.enabled() ? "options.on" : "options.off"),
                Double.toString(snapshot.darkness()), Double.toString(snapshot.fullLight()),
                Component.translatable(snapshot.respectNightVision() ? "options.on" : "options.off")), false);
        return 1;
    }
}
