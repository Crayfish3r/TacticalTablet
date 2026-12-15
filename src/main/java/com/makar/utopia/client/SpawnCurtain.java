package com.makar.utopia.client;

import com.makar.utopia.Utopia;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=Utopia.MOD_ID,value=Dist.CLIENT)
public final class SpawnCurtain {
    private static String reason="";
    private static boolean waiting,arrived;
    private static long earliest,confirmed,fade;
    private static int stable;
    private SpawnCurtain() {}

    static boolean active() { return waiting || fade!=0; }

    @SubscribeEvent public static void login(ClientPlayerNetworkEvent.LoggingIn e) {
        begin("");
    }

    private static void begin(String cause) {
        waiting=true;
        arrived=false;
        stable=0;
        fade=0;
        earliest=Util.getMillis()+(cause.isEmpty()?0:2300);
        reason=cause;
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
        waiting=arrived=false;
        fade=0;
        reason="";
    }

    public static void receive(boolean ready,String cause) {
        if (!ready) {
            begin(cause);
            return;
        }
        // This packet follows the final server position on the same connection.
        arrived=true;
        confirmed=Util.getMillis();
        stable=0;
    }

    @SubscribeEvent public static void opening(ScreenEvent.Opening e) {
        Minecraft mc=Minecraft.getInstance();
        if (!(e.getNewScreen() instanceof DeathScreen) || mc.level==null || mc.level.getLevelData().isHardcore()) return;
        if (!waiting || reason.isEmpty()) begin("Смертельное ранение");
        e.setNewScreen(new DeathScreen(Component.empty(),false) {
            private int ticks;
            @Override protected void init() {}
            @Override public boolean mouseClicked(double x,double y,int button) { return true; }
            @Override public void tick() {
                if (++ticks==18 && minecraft.player!=null) minecraft.player.respawn();
            }
            @Override public void render(GuiGraphics g,int mx,int my,float delta) { paint(g); }
        });
    }

    // Keep movement and interaction blocked even with F1 enabled while the new level meshes load.
    private static final class WaitingScreen extends net.minecraft.client.gui.screens.Screen {
        WaitingScreen() { super(Component.empty()); }
        @Override public boolean isPauseScreen() { return false; }
        @Override public void render(GuiGraphics g,int mx,int my,float delta) { paint(g); }
        @Override public void onClose() { minecraft.setScreen(new net.minecraft.client.gui.screens.PauseScreen(true)); }
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) {
        if (e.phase!=TickEvent.Phase.END || !active()) return;
        Minecraft mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null) return;
        long now=Util.getMillis();
        if (fade!=0) {
            if (now-fade>=350) {
                fade=0;
                reason="";
                if (mc.screen instanceof WaitingScreen) mc.setScreen(null);
            }
            return;
        }
        if (mc.screen==null && mc.player.isAlive() && (arrived || reason.isEmpty())) mc.setScreen(new WaitingScreen());
        if (!arrived || !mc.player.isAlive() || mc.screen instanceof DeathScreen || mc.screen instanceof ReceivingLevelScreen) return;
        var pos=mc.player.blockPosition();
        boolean loaded=mc.level.hasChunkAt(pos);
        // Modded renderers may never report vanilla section compilation.
        boolean ready=loaded && (now-confirmed>5000 || (mc.level.hasChunksAt(pos.offset(-16,0,-16),pos.offset(16,0,16))
                && mc.levelRenderer.isChunkCompiled(pos.below())));
        stable=ready?stable+1:0;
        if (stable>=4 && now>=earliest) {
            waiting=false;
            fade=now;
            if (mc.screen instanceof WaitingScreen) mc.setScreen(null);
        }
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void hud(RenderGuiEvent.Pre e) {
        if (!active()) return;
        e.setCanceled(true);
        paint(e.getGuiGraphics());
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void loading(ScreenEvent.Render.Pre e) {
        if (waiting && e.getScreen() instanceof ReceivingLevelScreen) {
            e.setCanceled(true);
            paint(e.getGuiGraphics());
        }
    }

    private static void paint(GuiGraphics g) {
        var font=Minecraft.getInstance().font;
        int w=g.guiWidth(),h=g.guiHeight();
        int a=waiting?255:(int)Math.max(0,255-(Util.getMillis()-fade)*255/350);
        if (a<5) return;
        g.fill(0,0,w,h,a<<24);
        if (reason.isEmpty()) g.drawCenteredString(font,"Появление…",w/2,h/2-5,(a<<24)|0xd1d8da);
        else {
            g.drawCenteredString(font,"Ты умер.",w/2,h/2-15,(a<<24)|0xf1edeb);
            g.drawCenteredString(font,"Причина смерти: "+reason,w/2,h/2+5,(a<<24)|0xd2c6bd);
        }
    }
}
