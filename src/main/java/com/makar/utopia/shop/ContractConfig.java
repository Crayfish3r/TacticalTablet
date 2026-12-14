package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;

@Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
public final class ContractConfig {
    private ContractConfig() {}

    static ContractBook load(MinecraftServer server) {
        var file = server.getWorldPath(new LevelResource("serverconfig")).resolve("utopia/contracts.json");
        try {
            if (Files.notExists(file)) {
                Files.createDirectories(file.getParent());
                var temp = Files.createTempFile(file.getParent(),"contracts-", ".tmp");
                try (var source = Utopia.class.getResourceAsStream("/defaults/utopia/contracts.json")) {
                    if (source == null) throw new IOException("Missing default contracts");
                    Files.copy(source,temp,StandardCopyOption.REPLACE_EXISTING);
                    ContractBook.parse(Files.readString(temp));
                    Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE);
                } finally {
                    Files.deleteIfExists(temp);
                }
            }
            if (Files.size(file) > 512*1024) throw new IOException("File exceeds 512 KiB");
            return ContractBook.parse(Files.readString(file));
        } catch (IOException | RuntimeException ex) {
            throw new IllegalStateException("Ошибка чтения " + file,ex);
        }
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("utopia").requires(s -> s.hasPermission(2));
        root.then(Commands.literal("story").then(Commands.literal("reload")
                .executes(c -> StoryService.reload(c.getSource()))));
        var contracts = Commands.literal("contracts");
        contracts.then(Commands.literal("reload").executes(c -> {
            var server = c.getSource().getServer();
            try {
                Contracts.reload(load(server),server.getPlayerList().getPlayers());
                c.getSource().sendSuccess(() -> Component.literal("Контракты обновлены"),true);
                return 1;
            } catch (RuntimeException ex) {
                Utopia.LOGGER.error("Could not reload contracts",ex);
                c.getSource().sendFailure(Component.literal(String.valueOf(ex.getMessage())));
                return 0;
            }
        }));
        for (String action : List.of("give","reset")) {
            contracts.then(Commands.literal(action).then(Commands.argument("player",EntityArgument.player())
                    .then(Commands.argument("id",StringArgumentType.word())
                    .suggests((c,b) -> SharedSuggestionProvider.suggest(Contracts.book.jobs().stream()
                            .map(ContractBook.Job::id),b))
                    .executes(c -> {
                        if (!Contracts.admin(EntityArgument.getPlayer(c,"player"),
                                StringArgumentType.getString(c,"id"),action.equals("give"))) {
                            c.getSource().sendFailure(Component.literal("Проверьте ID, лимит и состояние контракта"));
                            return 0;
                        }
                        c.getSource().sendSuccess(() -> Component.literal("Журнал обновлён"),true);
                        return 1;
                    }))));
        }
        event.getDispatcher().register(root.then(contracts));
    }
}
