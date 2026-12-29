package com.makar.utopia.client.chat;

import com.makar.utopia.Utopia;
import com.makar.utopia.chat.ChatMode;
import com.makar.utopia.chat.ChatNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** A small top-right toggle while vanilla chat is open. Mouse interception avoids stealing
 * EditBox focus, moving the cursor, opening links, or interfering with Tab suggestions.
 * Mode belongs to the current connection, not the current screen or player entity. */
@Mod.EventBusSubscriber(modid = Utopia.MOD_ID, value = Dist.CLIENT)
public final class ChatModeWidget {
    private static final int TOP = 6, HEIGHT = 18, WIDTH = 118, MARGIN = 6;
    private static ClientPacketListener session;
    private static ChatMode mode = ChatMode.LOCAL;
    private ChatModeWidget() {}

    private static boolean active(ClientPacketListener listener) {
        if (session != listener) { session = listener; mode = ChatMode.LOCAL; }
        return listener != null && ChatNetwork.available(listener.getConnection());
    }
    public static boolean global(ClientPacketListener listener) {
        // PacketListener.send also runs for unrelated network traffic; only the real client
        // thread and current play connection may consult or change the UI state.
        var mc = Minecraft.getInstance();
        return mc.isSameThread() && mc.getConnection() == listener && active(listener) && mode == ChatMode.GLOBAL;
    }
    private static int width(int screenWidth) { return Math.min(WIDTH, Math.max(0, screenWidth - 2 * MARGIN)); }
    private static int left(int screenWidth) { return screenWidth - MARGIN - width(screenWidth); }
    private static boolean hit(int screenWidth, double x, double y) {
        return width(screenWidth) > 0 && x >= left(screenWidth) && x < screenWidth - MARGIN && y >= TOP && y < TOP + HEIGHT;
    }
    private static Component label() { return Component.translatable(mode == ChatMode.LOCAL ? "utopia.chat.local" : "utopia.chat.global"); }
    private static Component tooltip() { return Component.translatable(mode == ChatMode.LOCAL ? "utopia.chat.local.tooltip" : "utopia.chat.global.tooltip"); }

    @SubscribeEvent public static void render(ScreenEvent.Render.Post event) {
        if (!(event.getScreen() instanceof ChatScreen screen) || !active(Minecraft.getInstance().getConnection())) return;
        int x = left(screen.width), w = width(screen.width);
        if (w == 0) return;
        var g = event.getGuiGraphics(); var font = Minecraft.getInstance().font;
        boolean hover = hit(screen.width, event.getMouseX(), event.getMouseY());
        int accent = mode == ChatMode.LOCAL ? 0xff8db69c : 0xffa4bad7;
        g.fill(x, TOP, x + w, TOP + HEIGHT, hover ? 0xe8394946 : 0xd51b2524);
        g.fill(x, TOP, x + 2, TOP + HEIGHT, accent);
        var text = label();
        // Do not render text outside the button on very narrow GUI sizes.
        if (font.width(text) <= w - 8) g.drawCenteredString(font, text, x + w / 2, TOP + 5, accent);
        if (hover) g.renderTooltip(font, tooltip(), event.getMouseX(), event.getMouseY());
    }
    @SubscribeEvent public static void click(ScreenEvent.MouseButtonPressed.Pre event) {
        if (event.getButton() != 0 || !(event.getScreen() instanceof ChatScreen screen)
                || !active(Minecraft.getInstance().getConnection()) || !hit(screen.width, event.getMouseX(), event.getMouseY())) return;
        mode = mode == ChatMode.LOCAL ? ChatMode.GLOBAL : ChatMode.LOCAL;
        event.setCanceled(true);
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        session = null; mode = ChatMode.LOCAL;
    }
}
