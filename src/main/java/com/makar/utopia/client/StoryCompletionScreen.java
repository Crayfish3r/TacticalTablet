package com.makar.utopia.client;

import com.makar.utopia.client.handbook.HandbookClient;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Optional non-pausing epilogue. Only the player's button/Esc sends the cosmetic ACK. */
final class StoryCompletionScreen extends Screen {
    private final UUID token;
    private final long opened=Util.getMillis();
    private final List<FormattedCharSequence> lines=new ArrayList<>();
    private int left,top,panelWidth,panelHeight,bodyTop,bodyBottom,scroll;
    private static final int PAPER=0xffecece0,OLIVE=0xffb6c6a0,GOLD=0xffd4be86;
    private final boolean capital;
    StoryCompletionScreen(UUID token,boolean capital) { super(Component.literal("Обучение завершено")); this.token=token; this.capital=capital; }
    @Override public boolean isPauseScreen() { return false; }
    @Override protected void init() {
        panelWidth=Math.max(1,Math.min(330,width-16));
        panelHeight=Math.max(1,Math.min(230,height-16));
        left=(width-panelWidth)/2; top=(height-panelHeight)/2;
        bodyTop=top+43; bodyBottom=top+panelHeight-39;
        lines.clear();
        paragraph("Ты познакомился с городом, его людьми и правилами выживания.",PAPER);
        blank();
        if (capital) paragraph("Стартовый капитал: +$200.00. Деньги уже зачислены на баланс.",GOLD);
        paragraph("Что будет дальше — зависит от тебя. Репутация у торговцев открывает новые поручения и скидки.",PAPER);
        blank();
        paragraph("Справочник выжившего",OLIVE);
        paragraph("Открой инвентарь и нажми на значок книги рядом с крафтом. Там собраны правила города, экономика, медицина, паркур, контракты и другие механики.",PAPER);
        blank();
        paragraph("Защита новичка снята. Контракты и серверные события теперь доступны.",GOLD);
        scroll=Math.min(scroll,maxScroll());
        int bw=Math.min(250,Math.max(1,panelWidth-16));
        addRenderableWidget(Button.builder(Component.literal("Начать самостоятельную жизнь"),button->onClose())
                .bounds((width-bw)/2,top+panelHeight-30,bw,20).build());
    }
    private void paragraph(String text,int color) {
        lines.addAll(font.split(Component.literal(text).withStyle(s->s.withColor(color&0xffffff)),Math.max(1,panelWidth-30)));
    }
    private void blank() { lines.add(Component.literal("").getVisualOrderText()); }
    private int visible() { return Math.max(0,(bodyBottom-bodyTop)/10); }
    private int maxScroll() { return Math.max(0,lines.size()-visible()); }
    @Override public void tick() {
        if (!StoryClient.completionValid(token) || minecraft.player.hurtTime>0) minecraft.setScreen(null);
    }
    @Override public void onClose() {
        StoryClient.confirmCompletion(token);
        super.onClose();
    }
    @Override public boolean mouseScrolled(double x,double y,double delta) {
        if (x>=left && x<left+panelWidth && y>=bodyTop && y<bodyBottom && delta!=0) {
            scroll=Math.max(0,Math.min(maxScroll(),scroll+(delta>0?-2:2))); return true;
        }
        return super.mouseScrolled(x,y,delta);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float delta) {
        // Keep the world running and visible. No new texture or WebView.
        renderBackground(g);
        int slide=Math.max(0,4-(int)((Util.getMillis()-opened)/50));
        g.pose().pushPose(); g.pose().translate(0,slide,0);
        g.fill(left,top,left+panelWidth,top+panelHeight,0xf2151d19);
        g.renderOutline(left,top,panelWidth,panelHeight,0xff40504a);
        g.drawCenteredString(font,"U T O P I A",width/2,top+9,OLIVE);
        g.drawCenteredString(font,font.plainSubstrByWidth(getTitle().getString(),Math.max(1,panelWidth-20)),width/2,top+23,PAPER);
        g.fill(left+12,top+36,left+panelWidth-12,top+37,0xff40504a);
        if (bodyBottom>bodyTop && panelWidth>30) {
            g.enableScissor(left+8,bodyTop,left+panelWidth-8,bodyBottom);
            for (int i=0;i<visible() && i+scroll<lines.size();i++)
                g.drawString(font,lines.get(i+scroll),left+14,bodyTop+i*10,PAPER,false);
            g.disableScissor();
            if (maxScroll()>0) {
                int track=Math.max(1,bodyBottom-bodyTop),thumb=Math.max(5,track*Math.max(1,visible())/lines.size());
                int y=bodyTop+(track-thumb)*scroll/Math.max(1,maxScroll());
                g.fill(left+panelWidth-6,y,left+panelWidth-4,y+thumb,OLIVE);
            }
        }
        if (panelWidth>120) HandbookClient.notebook(g,left+10,top+9);
        g.pose().popPose();
        super.render(g,mx,my,delta);
    }
}
