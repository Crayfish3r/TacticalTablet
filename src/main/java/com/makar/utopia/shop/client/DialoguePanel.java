package com.makar.utopia.shop.client;

import com.makar.utopia.client.ContractPanel;
import com.makar.utopia.shop.Conversation;
import com.makar.utopia.shop.ShopMenu;
import com.makar.utopia.shop.ShopNetwork;
import com.makar.utopia.shop.ShopTrader;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.function.Supplier;
import java.util.function.Consumer;

final class DialoguePanel {
    enum Action { NONE, TRADE, JOBS, CLOSE }
    private static final int PANEL=0xff171f1e, TILE=0xff26312d, HOVER=0xff384739;
    private static final int PAPER=0xfff0f3e8, MUTED=0xffa4b9b1, GOLD=0xffe6c27c, DISABLED=0xff8a9592;
    private static final int ROW=19;
    private final Supplier<Conversation.Page> source;
    private final Consumer<Conversation.Selection> send;
    private final int container, entity;
    private final int trader;
    private Conversation.Page page;
    private int x,y,w,h,top,footer,offset,maxOffset;
    private long started;
    private boolean revealed;

    DialoguePanel(ShopMenu menu,int trader) {
        this(menu::page,menu.containerId,menu.entityId(),trader,ShopNetwork::choose);
    }

    DialoguePanel(Supplier<Conversation.Page> source,int container,int entity,int trader,Consumer<Conversation.Selection> send) {
        this.source=source;
        this.container=container;
        this.entity=entity;
        this.trader=trader;
        this.send=send;
    }

    private void update() {
        if (source.get()==page) return;
        page=source.get();
        started=Util.getMillis();
        revealed=false;
        offset=0;
    }

    private void portrait(GuiGraphics g, int left,int top,int width,int height,int mx,int my) {
        g.fill(left,top,left+width,top+height,0xff29332d);
        for (int i=3;i<height;i+=5) g.fill(left,top+i,left+width,top+i+1,0x22000000);
        var level=Minecraft.getInstance().level;
        if (page.view()==Conversation.View.RADIO) {
            String portrait = "Док".equals(page.name()) ? "medic" : "dark_trader";
            var skin=net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("utopia","textures/entity/"+portrait+".png");
            int size=Math.min(width,height)-12, px=left+(width-size)/2, py=top+(height-size)/2;
            g.blit(skin,px,py,size,size,8f,8f,8,8,64,64);
            g.blit(skin,px,py,size,size,40f,8f,8,8,64,64);
        } else if (level!=null && level.getEntity(entity) instanceof ShopTrader npc) {
            int mid=left+width/2;
            int scale=Math.min(width,Math.round(height*0.86f));
            g.enableScissor(left,top,left+width,top+height);
            try {
                InventoryScreen.renderEntityInInventoryFollowsMouse(g,mid,top+Math.round(scale*1.94f),
                        scale,(mid-mx)*0.22f,(top+height/3f-my)*0.20f,npc);
            } finally {
                g.disableScissor();
            }
        }
        g.renderOutline(left,top,width,height,0xff566053);
        g.fill(left,top,left+12,top+2,GOLD);
        g.fill(left+width-12,top+height-2,left+width,top+height,GOLD);
    }

    void draw(GuiGraphics g,int width,int height,int mx,int my) {
        update();
        var font=Minecraft.getInstance().font;
        w=Math.min(408,width-12);
        h=Math.min(278,height-12);
        x=(width-w)/2;
        y=(height-h)/2;
        g.fill(x,y,x+w,y+h,PANEL);
        g.renderOutline(x,y,w,h,0xff566053);
        g.fill(x+1,y+1,x+w-1,y+3,GOLD);
        if (page==null) {
            g.drawCenteredString(font,"…",width/2,height/2,GOLD);
            return;
        }
        footer=y+h-29;
        top=footer-6-Math.max(3,page.answers().size())*ROW;
        int portraitWidth=Math.min(105,w/4);
        portrait(g,x+10,y+11,portraitWidth,top-y-18,mx,my);
        int left=x+portraitWidth+20, right=x+w-12;
        g.drawString(font,page.name(),left,y+13,GOLD,false);
        String rank=trader<0?"":ContractPanel.rank(trader);
        g.drawString(font,rank,right-font.width(rank),y+13,MUTED,false);
        g.drawString(font,font.plainSubstrByWidth(page.role(),right-left),left,y+26,MUTED,false);
        g.fill(left,y+39,right,y+40,0xff435048);
        speech(g,font,left,y+47,right-left,top-y-51);
        String tooltip=null;
        for (int i=0;i<page.answers().size();i++) {
            var answer=page.answers().get(i);
            boolean locked=!answer.lock().isEmpty();
            int row=top+i*ROW;
            boolean hover=mx>=x+10 && mx<x+w-10 && my>=row && my<row+ROW-1;
            int ink=locked?DISABLED:answer.type()!=null?answer.type().color:answer.document()?GOLD:PAPER;
            g.fill(x+10,row,x+w-10,row+ROW-2,hover && !locked?HOVER:TILE);
            g.fill(x+10,row,x+12,row+ROW-2,hover && !locked?GOLD:ink);
            g.drawString(font,Integer.toString(i+1),x+17,row+5,locked?DISABLED:GOLD,false);
            String suffix=locked?answer.lock():answer.document()?"Читать":"›";
            int sx=right-font.width(suffix)-4;
            g.drawString(font,suffix,sx,row+5,locked?DISABLED:MUTED,false);
            int room=sx-x-40;
            String label=answer.label();
            if (font.width(label)>room) {
                if (hover) tooltip=label;
                label=font.plainSubstrByWidth(label,room-8)+"…";
            }
            g.drawString(font,label,x+31,row+5,ink,false);
        }
        var buttons=trader<0?(page.revision()==ShopNetwork.STORY_RADIO_REVISION?List.<String>of():List.of(page.view()==Conversation.View.RADIO?"Ответить позже":"Уйти"))
                :List.of("Торговля","Контракты",page.root()?"Уйти":"‹ Назад");
        for (int i=0;i<buttons.size();i++) {
            int l=x+10+i*(w-20)/buttons.size(), r=x+8+(i+1)*(w-20)/buttons.size();
            boolean hover=mx>=l && mx<r && my>=footer && my<footer+19;
            g.fill(l,footer,r,footer+19,hover?HOVER:TILE);
            g.renderOutline(l,footer,r-l,19,hover?GOLD:0xff506053);
            g.drawCenteredString(font,buttons.get(i),(l+r)/2,footer+6,i==2?MUTED:GOLD);
        }
        if (tooltip!=null) g.renderTooltip(font,Component.literal(tooltip),mx,my);
    }

    private void speech(GuiGraphics g,Font font,int left,int top,int width,int height) {
        Component speech=trader<0?TrainingScreen.withKeys(page.text()):Component.literal(page.text());
        String text=speech.getString();
        int n=revealed?text.length():Math.min(text.length(),(int)((Util.getMillis()-started)/17));
        if (n>=text.length()) revealed=true;
        var lines=font.split(speech,width-8);
        int rows=Math.max(1,height/11);
        maxOffset=Math.max(0,lines.size()-rows);
        offset=Math.min(maxOffset,offset);
        int[] remaining={n};
        for (int i=0;i<lines.size() && i<offset+rows;i++) {
            var line=lines.get(i);
            if (i<offset) continue;
            if (!revealed) {
                var builder=new StringBuilder();
                line.accept((index,style,code) -> {
                    if (remaining[0]<=0) return false;
                    builder.appendCodePoint(code);
                    remaining[0]-=Character.charCount(code);
                    return true;
                });
                g.drawString(font,builder.toString(),left,top+11*(i-offset),PAPER,false);
                if (remaining[0]<=0) break;
            } else {
                g.drawString(font,line,left,top+11*(i-offset),PAPER,false);
            }
        }
        if (maxOffset>0) {
            int bar=Math.max(3,height*rows/lines.size());
            int at=top+(height-bar)*offset/maxOffset;
            g.fill(left+width-3,top,left+width-1,top+height,TILE);
            g.fill(left+width-3,at,left+width-1,at+bar,GOLD);
        }
    }

    private void choose(int index) {
        if (page==null || index>=page.answers().size() || index>=0 && !page.answers().get(index).lock().isEmpty()) return;
        send.accept(new Conversation.Selection(container,page.session(),page.revision(),index));
    }

    private Action back() {
        if (page==null || page.root()) return Action.CLOSE;
        choose(-1);
        return Action.NONE;
    }

    Action click(double mx,double my) {
        if (page==null || mx<x+10 || mx>=x+w-10 || my<y || my>=y+h) return Action.NONE;
        if (my>=footer && my<footer+19) {
            if (trader<0) return page.revision()==ShopNetwork.STORY_RADIO_REVISION?Action.NONE:Action.CLOSE;
            int i=(int)((mx-x-10)*3/(w-20));
            return i==0?Action.TRADE:i==1?Action.JOBS:back();
        }
        if (my>=top && my<top+ROW*page.answers().size()) choose((int)(my-top)/ROW);
        else revealed=true;
        return Action.NONE;
    }

    Action key(int key) {
        if (key==GLFW.GLFW_KEY_ESCAPE) return Action.CLOSE;
        if (key==GLFW.GLFW_KEY_BACKSPACE) return back();
        if (key>=GLFW.GLFW_KEY_1 && key<=GLFW.GLFW_KEY_5) choose(key-GLFW.GLFW_KEY_1);
        if (key==GLFW.GLFW_KEY_SPACE || key==GLFW.GLFW_KEY_ENTER) revealed=true;
        if (key==GLFW.GLFW_KEY_DOWN) scroll(-1);
        if (key==GLFW.GLFW_KEY_UP) scroll(1);
        return Action.NONE;
    }

    void scroll(double delta) {
        revealed=true;
        offset=Mth.clamp(offset-(int)Math.signum(delta),0,maxOffset);
    }
}
