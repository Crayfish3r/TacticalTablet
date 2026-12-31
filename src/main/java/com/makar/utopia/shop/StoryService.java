package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

@Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
public final class StoryService {
    private static StoryBook current;

    private StoryService() {}

    static StoryBook current() { return current; }

    @SubscribeEvent
    public static void start(ServerStartingEvent event) {
        current = load(event.getServer());
    }

    @SubscribeEvent
    public static void stop(ServerStoppedEvent event) { current = null; }

    static int reload(net.minecraft.commands.CommandSourceStack source) {
        if(!StaffAccess.requireOp4(source))return 0;
        try {
            current = load(source.getServer());
            source.sendSuccess(() -> Component.literal("История Лесецка обновлена. Откройте разговор заново."), true);
            return 1;
        } catch (RuntimeException ex) {
            Utopia.LOGGER.error("Could not reload Lesetsk story",ex);
            source.sendFailure(Component.literal("Проверьте story.json. Сохранена прежняя версия."));
            return 0;
        }
    }

    private static StoryBook load(MinecraftServer server) {
        var file = server.getWorldPath(new LevelResource("serverconfig")).resolve("utopia/story.json");
        try {
            if (Files.notExists(file)) {
                Files.createDirectories(file.getParent());
                var tmp = Files.createTempFile(file.getParent(),"story-", ".tmp");
                try (var source = Utopia.class.getResourceAsStream("/defaults/utopia/story.json")) {
                    if (source == null) throw new IOException("Missing default story");
                    Files.copy(source,tmp, StandardCopyOption.REPLACE_EXISTING);
                    StoryBook.parse(Files.readString(tmp));
                    Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE);
                } finally {
                    Files.deleteIfExists(tmp);
                }
            }
            if (Files.size(file) > 512*1024) throw new IOException("Story exceeds 512 KiB");
            return StoryBook.parse(Files.readString(file));
        } catch (IOException | RuntimeException ex) {
            throw new IllegalStateException("Ошибка чтения " + file, ex);
        }
    }
}
