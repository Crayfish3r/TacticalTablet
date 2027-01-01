package com.makar.utopia.client;

import com.makar.utopia.Utopia;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.event.GameShuttingDownEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/** The screen owns the tablet session and the first-person animation. */
@Mod.EventBusSubscriber(modid = Utopia.MOD_ID, value = Dist.CLIENT)
public final class TabletPrototypeClient {
    private static final TabletAnimationController MOTION = new TabletAnimationController(0.65/1.5, 0.45);
    private static ClientLevel level;
    private static CameraType previousCamera;
    private static boolean previousHideGui;

    private TabletPrototypeClient() { }

    private static void open(Minecraft mc) {
        if (SpawnCurtain.active() || mc.player==null || mc.level==null || !mc.player.isAlive() || mc.player.isSpectator()
                || mc.player.isUsingItem() || mc.screen!=null || TabletPrototypeModel.INSTANCE.model()==null) return;
        pressUse();
        if (!MOTION.active()) return;
        level = mc.level;
        previousCamera = mc.options.getCameraType();
        previousHideGui = mc.options.hideGui;
        mc.options.setCameraType(CameraType.FIRST_PERSON);
        mc.options.hideGui = false;
        mc.options.keyPlayerList.setDown(false);
        mc.setScreen(new TabletPrototypeScreen(level.dimension()));
        PeoplePanel.openRoster();
        com.makar.utopia.shop.ContractNetwork.request(com.makar.utopia.shop.ContractNetwork.Action.OPEN,"",0);
    }

    static void pressUse() { MOTION.pressUse(System.nanoTime()); }
    static void releaseUse() { MOTION.releaseUse(); }
    static void close() { MOTION.requestClose(System.nanoTime()); }
    static boolean isOpen() { return MOTION.state() == TabletAnimationController.State.OPEN; }

    private static boolean valid(Minecraft mc) {
        return mc.level!=null && mc.level==level && mc.player!=null && mc.player.isAlive() && !mc.player.isSpectator();
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        TabletMapState.discardStale(mc.level);
        TabletTimer.tick();
        PeopleMail.flush(false);
        if (!mc.isWindowActive() || !InputConstants.isKeyDown(mc.getWindow().getWindow(),GLFW.GLFW_KEY_TAB))
            MOTION.releaseUse();
        if (!(mc.screen instanceof TabletPrototypeScreen)) return;
        mc.options.keyPlayerList.setDown(false);
        MOTION.update(System.nanoTime());
        if (!MOTION.active() || !mc.isWindowActive() || !valid(mc)) reset();
    }

    @SubscribeEvent
    public static void key(InputEvent.Key event) {
        if (event.getKey()!=GLFW.GLFW_KEY_TAB) return;
        if (event.getAction()==GLFW.GLFW_RELEASE) MOTION.releaseUse();
        else if (event.getAction()==GLFW.GLFW_PRESS) {
            Minecraft mc = Minecraft.getInstance();
            if (CreativeFreedomClient.active() && mc.options.keyPlayerList.matches(event.getKey(), event.getScanCode())) return;
            open(mc);
        }
    }

    @SubscribeEvent
    public static void renderHand(RenderHandEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (!MOTION.active() || !valid(mc) || !(mc.screen instanceof TabletPrototypeScreen)) return;
        long now = System.nanoTime();
        MOTION.update(now);
        if (!MOTION.active()) return;
        event.setCanceled(true);
        // Vanilla can suppress the offhand render event, for example for a charged crossbow.
        // The main hand still has a render pass while the player is not actively using an item.
        if (event.getHand() == InteractionHand.MAIN_HAND) {
            boolean right = mc.player.getMainArm() == HumanoidArm.RIGHT;
            TabletPrototypeRenderer.renderFirstPerson(event.getPoseStack(), event.getMultiBufferSource(),
                    event.getPackedLight(), right, MOTION.clip(), MOTION.seconds(now)*("draw".equals(MOTION.clip())?1.5:1), event.getPartialTick());
        }
    }

    @SubscribeEvent
    public static void login(ClientPlayerNetworkEvent.LoggingIn event) {
        PeopleMail.login(event.getPlayer());
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        TabletMapState.clear();
        TabletTimer.clear();
        ContractPanel.clear();
        PeoplePanel.clear();
        MapMarkers.clear();
        reset();
    }

    @SubscribeEvent
    public static void shutdown(GameShuttingDownEvent event) {
        reset();
        PeopleMail.flush(true);
        ChatHistory.awaitClose();
    }

    static void resetState() {
        MOTION.reset();
        level = null;
        if (previousCamera != null) {
            var options = Minecraft.getInstance().options;
            options.setCameraType(previousCamera);
            options.hideGui = previousHideGui;
            previousCamera = null;
        }
    }

    static void reset() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof TabletPrototypeScreen) mc.setScreen(null);
        else resetState();
    }
}
