package com.makar.utopia.client;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.TutorialNetwork;
import com.makar.utopia.tutorial.TutorialProgress;
import com.makar.utopia.tutorial.TutorialRules;
import com.makar.utopia.tutorial.TutorialRules.Step;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Observation, batching and display on the client thread. No game input is consumed. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID,value=Dist.CLIENT)
public final class TutorialClient {
    private static final TutorialProgress PROGRESS=new TutorialProgress();
    private static final long RETRY=10_000, BATCH=1_000;
    private static ClientLevel level;
    private static boolean playable;
    private static long nextSend, lastSend, suppressedUntil;
    private TutorialClient() {}

    public static void accept(TutorialNetwork.Snapshot snapshot) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || !mc.level.dimension().location().toString().equals(snapshot.dimension())) return;
        PROGRESS.accept(snapshot.available(),snapshot.enabled(),snapshot.done());
        if (PROGRESS.pending()==0) nextSend=0;
    }
    static void observe(Step step) {
        if (!PROGRESS.observe(step)) return;
        long now=Util.getMillis();
        // First observation may be sent immediately; later rapid UI actions are coalesced.
        if (nextSend==0 || nextSend>now+BATCH) nextSend=Math.max(now,lastSend+BATCH);
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase!=TickEvent.Phase.END) return;
        var mc=Minecraft.getInstance();
        boolean valid=mc.level!=null && mc.player!=null && mc.getConnection()!=null && mc.player.isAlive()
                && !mc.player.isCreative() && !mc.player.isSpectator();
        if (level!=mc.level || valid!=playable) {
            level=mc.level; playable=valid;
            PROGRESS.contextChanged(); nextSend=lastSend=0; suppressedUntil=0;
        }
        if (!valid || SpawnCurtain.active()) return;
        long now=Util.getMillis();
        if (mc.player.hurtTime>0) suppressedUntil=now+5_000;
        if (mc.screen instanceof TabletPrototypeScreen && TabletPrototypeClient.isOpen()) observe(Step.TABLET);
        if (!PROGRESS.known() || PROGRESS.active() && PROGRESS.pending()!=0) {
            if (now<nextSend || now<lastSend+BATCH) return;
            TutorialNetwork.request(PROGRESS.pending());
            lastSend=now; nextSend=now+RETRY;
        }
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        PROGRESS.reset(); level=null; playable=false; nextSend=lastSend=suppressedUntil=0;
    }
    @SubscribeEvent public static void worldHud(RenderGuiEvent.Post event) {
        var mc=Minecraft.getInstance();
        if (mc.screen==null && canRender(mc) && !mc.player.isUsingItem()) draw(event.getGuiGraphics(),false,true);
    }
    @SubscribeEvent public static void tabletHud(ScreenEvent.Render.Post event) {
        var mc=Minecraft.getInstance();
        if (event.getScreen() instanceof TabletPrototypeScreen screen && TabletPrototypeClient.isOpen() && canRender(mc))
            draw(event.getGuiGraphics(),true,screen.map().panel.isMap());
    }
    private static boolean canRender(Minecraft mc) {
        return playable && PROGRESS.active() && mc.player!=null && mc.player.isAlive() && !mc.options.hideGui
                && !SpawnCurtain.active() && mc.isWindowActive() && Util.getMillis()>=suppressedUntil;
    }
    private static void draw(GuiGraphics g,boolean tablet,boolean map) {
        var step=PROGRESS.next(tablet);
        if (step==null) return;
        int width=Math.min(196,g.guiWidth()-16);
        if (width<110 || g.guiHeight()<100) return;
        var font=Minecraft.getInstance().font;
        String message=tablet && step.map() && !map?"Откройте вкладку «Карта». "+step.text:step.text;
        var lines=font.split(Component.literal(message),width-16);
        int x=8,y=8, height=28+lines.size()*10;
        // A non-interactive HUD, separate from the tablet's physical render target.
        g.fill(x,y,x+width,y+height,0xec101c20);
        g.fill(x,y,x+2,y+height,0xffa6c58e);
        String counter=(TutorialRules.completed(PROGRESS.effective())+1)+"/"+TutorialRules.COUNT;
        g.drawString(font,"ОБУЧЕНИЕ",x+8,y+5,0xffa6c58e,false);
        g.drawString(font,counter,x+width-8-font.width(counter),y+5,0xffa4bbb8,false);
        g.drawString(font,font.plainSubstrByWidth(step.title,width-16),x+8,y+16,0xffe6f0ed,false);
        for (int i=0;i<lines.size();i++) g.drawString(font,lines.get(i),x+8,y+28+i*10,0xffe6f0ed,false);
    }
}
