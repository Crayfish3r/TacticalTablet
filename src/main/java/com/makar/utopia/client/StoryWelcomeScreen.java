package com.makar.utopia.client;

import com.makar.utopia.shop.StoryNetwork;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Server ACK closes this modal; Escape cannot acknowledge it. */
final class StoryWelcomeScreen extends Screen {
    private final UUID token;
    private final List<FormattedCharSequence> lines=new ArrayList<>();
    private int left,top,panelWidth,panelHeight,scroll;
    private long nextSubmit;
    private Button start;
    private static final int PAPER=0xffecece0,OLIVE=0xffb6c6a0,GOLD=0xffd4be86;
    StoryWelcomeScreen(UUID token) { super(Component.literal("Добро пожаловать в Лесецк")); this.token=token; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean shouldCloseOnEsc() { return false; }
    @Override protected void init() {
        panelWidth=Math.max(1,Math.min(350,width-12)); panelHeight=Math.max(1,Math.min(220,height-12));
        left=(width-panelWidth)/2; top=(height-panelHeight)/2;
        lines.clear();
        paragraph("Привет! Первый раз на сервере?",GOLD); blank();
        paragraph("Ты оказался в городе, где каждый сам решает, как выживать.",PAPER); blank();
        paragraph("Исследуй заброшенные районы, добывай ресурсы, выполняй поручения и знакомься с другими выжившими.",PAPER); blank();
        paragraph("Пройди обучение, чтобы освоиться и подготовиться к самостоятельной жизни в Лесецке.",OLIVE);
        scroll=Math.min(scroll,maxScroll());
        int bw=Math.min(250,Math.max(1,panelWidth-16));
        start=addRenderableWidget(Button.builder(Component.literal("Приступить к обучению"),button->{
            if (!StoryClient.welcomeValid(token)) return;
            nextSubmit=Util.getMillis()+3000; button.active=false;
            button.setMessage(Component.literal("Подтверждение…")); StoryNetwork.confirmWelcome(token);
        }).bounds((width-bw)/2,top+panelHeight-29,bw,20).build());
    }
    private void paragraph(String text,int color) {
        lines.addAll(font.split(Component.literal(text).withStyle(s->s.withColor(color&0xffffff)),Math.max(1,panelWidth-28)));
    }
    private void blank() { lines.add(Component.literal("").getVisualOrderText()); }
    private int visible() { return Math.max(0,(panelHeight-82)/10); }
    private int maxScroll() { return Math.max(0,lines.size()-visible()); }
    @Override public void tick() {
        if (!StoryClient.welcomeValid(token) || minecraft.player.hurtTime>0) { minecraft.setScreen(null); return; }
        if (start!=null && !start.active && Util.getMillis()>=nextSubmit) {
            start.active=true; start.setMessage(Component.literal("Приступить к обучению"));
        }
    }
    @Override public void onClose() { /* Only a committed server ACK or changed context can close it. */ }
    @Override public boolean mouseScrolled(double x,double y,double delta) {
        if (x>=left && x<left+panelWidth && y>=top+42 && y<top+panelHeight-36 && delta!=0) {
            scroll=Math.max(0,Math.min(maxScroll(),scroll+(delta>0?-2:2))); return true;
        }
        return super.mouseScrolled(x,y,delta);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float delta) {
        renderBackground(g);
        g.fill(left,top,left+panelWidth,top+panelHeight,0xf2151d19);
        g.renderOutline(left,top,panelWidth,panelHeight,0xff40504a);
        g.drawCenteredString(font,"U T O P I A",width/2,top+9,OLIVE);
        g.drawCenteredString(font,font.plainSubstrByWidth(getTitle().getString(),Math.max(1,panelWidth-20)),width/2,top+23,PAPER);
        g.fill(left+12,top+36,left+panelWidth-12,top+37,0xff40504a);
        if (visible()>0 && panelWidth>30) {
            g.enableScissor(left+8,top+42,left+panelWidth-8,top+panelHeight-36);
            for (int i=0;i<visible() && i+scroll<lines.size();i++) g.drawString(font,lines.get(i+scroll),left+14,top+42+i*10,PAPER,false);
            g.disableScissor();
            if (maxScroll()>0) {
                int track=visible()*10,thumb=Math.max(5,track*visible()/lines.size());
                int y=top+42+(track-thumb)*scroll/maxScroll(); g.fill(left+panelWidth-6,y,left+panelWidth-4,y+thumb,OLIVE);
            }
        }
        super.render(g,mx,my,delta);
    }
}
