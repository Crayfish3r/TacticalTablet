package com.makar.utopia.shop;

import com.makar.utopia.Performance;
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

    static java.util.Map<String,Delivery.Site> sites(MinecraftServer server) {
        var path=server.getWorldPath(new LevelResource("serverconfig")).resolve("utopia/delivery.json");
        try {
            if (Files.notExists(path)) {
                Files.createDirectories(path.getParent());
                var tmp=Files.createTempFile(path.getParent(),"delivery-",".tmp");
                try (var source=ContractConfig.class.getResourceAsStream("/defaults/utopia/delivery.json")) {
                    if (source==null) throw new IOException("Missing default delivery sites");
                    Files.copy(source,tmp,StandardCopyOption.REPLACE_EXISTING);
                    Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE);
                } finally { Files.deleteIfExists(tmp); }
            }
            if (Files.size(path)>8192) throw new IOException("File exceeds 8 KiB");
            var data=com.google.gson.JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            var map=new java.util.HashMap<String,Delivery.Site>();
            for (var key:List.of("training","shipment","reserve","personal")) {
                var point=data.getAsJsonArray(key);
                var site=new Delivery.Site(point.get(0).getAsInt(),point.get(1).getAsInt(),point.get(2).getAsInt());
                if (Math.abs((long)site.x())>29999984 || Math.abs((long)site.z())>29999984
                        || site.y() < -2032 || site.y()>2031 || map.containsValue(site)) throw new IOException(key);
                map.put(key,site);
            }
            return java.util.Map.copyOf(map);
        } catch (IOException|RuntimeException ex) { throw new IllegalStateException("Проверьте "+path,ex); }
    }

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
            var source=ContractBook.parse(Files.readString(file));
            if (source.format()==0) Utopia.LOGGER.info("Legacy contract definitions in {}. See docs/development/DEVELOPMENT_GUIDE.md before switching to format 2",file);
            return source.withPartners();
        } catch (IOException | RuntimeException ex) {
            throw new IllegalStateException("Ошибка чтения " + file,ex);
        }
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var root = StaffAccess.root();
        root.then(Performance.command());
        root.then(Commands.literal("story").requires(StaffAccess::op4).then(Commands.literal("reload")
                .executes(c -> StoryService.reload(c.getSource()))));
        var contracts = Commands.literal("contracts").requires(StaffAccess::op4);
        contracts.then(Commands.literal("reload").executes(c -> {
            if (!StaffAccess.requireOp4(c.getSource())) return 0;
            var server = c.getSource().getServer();
            try {
                Contracts.reload(load(server),server.getPlayerList().getPlayers(),sites(server));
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
                    .suggests((c,b) -> SharedSuggestionProvider.suggest(Contracts.book.jobs().stream().filter(j->!j.story()
                            && !(action.equals("give") && j.id().equals(ContractBook.AMBULANCE)))
                            .map(ContractBook.Job::id),b))
                    .executes(c -> {
                        if (!StaffAccess.requireOp4(c.getSource())) return 0;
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
