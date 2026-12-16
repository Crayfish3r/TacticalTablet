package com.makar.utopia.shop.client;

import com.makar.utopia.shop.Conversation;
import com.makar.utopia.shop.StoryBook;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/** Used both on its own and inside the existing container so reading a copy never closes a deal. */
final class DocumentView {
    private static final int PAPER=0xffe6d9bb, INK=0xff302f29, FADED=0xff635945, RED=0xff913e32;
    private final StoryBook.Document doc;
    private static final ResourceLocation PHOTO=ResourceLocation.fromNamespaceAndPath("utopia","textures/gui/mother_photo.png");
    private final ResourceLocation icon;
    private final boolean photo;
    private final List<FormattedCharSequence> lines = new ArrayList<>();
    private int x,y,w,h,rows,page;

    DocumentView(Conversation.Reading reading) {
        doc = reading.document();
        photo = reading.id().equals("old_photo") && doc.equals(com.makar.utopia.shop.DocumentItem.MOTHER);
        icon = ResourceLocation.fromNamespaceAndPath("utopia","textures/item/quest/"+reading.id()+".png");
    }

    static void open(Conversation.Reading reading) {
        var reader = new DocumentView(reading);
        Minecraft.getInstance().setScreen(new Screen(Component.literal(reading.document().title())) {
            @Override public boolean isPauseScreen() { return false; }
            @Override public void render(GuiGraphics g,int mx,int my,float delta) {
                renderBackground(g);
                reader.draw(g,width,height,mx,my);
            }
            @Override public boolean keyPressed(int key,int scan,int mods) {
                if (reader.key(key)) onClose();
                return true;
            }
            @Override public boolean mouseClicked(double mx,double my,int button) {
                if (button==0 && reader.click(mx,my)) onClose();
                return true;
            }
            @Override public boolean mouseScrolled(double mx,double my,double delta) {
                reader.scroll(delta);
                return true;
            }
            @Override public void tick() {
                if (minecraft.player==null || !minecraft.player.isAlive()) onClose();
            }
        });
    }

    private int last() { return Math.max(0,lines.size()-1)/Math.max(1,rows); }

    private void layout(Font font,int width,int height) {
        int newWidth=Math.min(354,width-24), newHeight=Math.min(334,height-18);
        x=(width-newWidth)/2;
        y=(height-newHeight)/2;
        if (w==newWidth && h==newHeight) return;
        w=newWidth;
        h=newHeight;
        rows=Math.max(1,(h-113)/12);
        lines.clear();
        for (String line : doc.body().split("\\n",-1)) {
            if (line.isBlank()) lines.add(FormattedCharSequence.EMPTY);
            else lines.addAll(font.split(Component.literal(line),w-44));
        }
        page=Math.min(page,last());
    }

    void draw(GuiGraphics g,int width,int height,int mx,int my) {
        Font f=Minecraft.getInstance().font;
        if (photo) {
            int ph=Math.min(height-50,(width-32)*4/3), pw=ph*3/4;
            w=pw+16; h=ph+38; x=(width-w)/2; y=(height-h)/2;
            g.fill(x+4,y+4,x+w+4,y+h+4,0x99000000);
            g.fill(x,y,x+w,y+h,PAPER);
            g.blit(PHOTO,x+8,y+8,pw,ph,0f,0f,387,516,387,516);
            g.drawString(f,f.plainSubstrByWidth(doc.title(),w-28),x+9,y+h-19,INK,false);
            g.drawString(f,"×",x+w-16,y+h-19,RED,false);
            return;
        }
        layout(f,width,height);
        g.fill(x+4,y+4,x+w+5,y+h+4,0x99000000);
        g.fill(x,y,x+w,y+h,PAPER);
        g.renderOutline(x+4,y+4,w-8,h-8,0xffac9d80);
        g.fill(x+9,y+8,x+10,y+h-8,0x567d5036);
        g.blit(icon,x+16,y+13,32,32,0,0,32,32,32,32);
        g.drawString(f,f.plainSubstrByWidth(doc.title(),w-89),x+56,y+14,INK,false);
        g.drawString(f,f.plainSubstrByWidth(doc.source(),w-73),x+56,y+30,FADED,false);
        g.drawString(f,"×",x+w-21,y+12,RED,false);
        g.fill(x+17,y+51,x+w-15,y+52,0xffa49578);
        int start=page*rows;
        for (int i=0;i<rows && i+start<lines.size();i++)
            g.drawString(f,lines.get(i+start),x+22,y+61+i*12,INK,false);
        String stamp=f.plainSubstrByWidth(doc.stamp(),w/3);
        int sw=f.width(stamp)+12;
        g.renderOutline(x+17,y+h-47,sw,17,RED);
        g.drawString(f,stamp,x+23,y+h-43,RED,false);
        if (page==last()) {
            String sign=f.plainSubstrByWidth(doc.sign(),w-sw-46);
            g.drawString(f,sign,x+w-17-f.width(sign),y+h-43,FADED,false);
        }
        String count=(page+1)+" / "+(last()+1);
        g.drawString(f,count,x+(w-f.width(count))/2,y+h-21,FADED,false);
        if (page>0) g.drawString(f,"‹ Назад",x+18,y+h-21,INK,false);
        String right=page==last()?"Закрыть":"Далее ›";
        g.drawString(f,right,x+w-18-f.width(right),y+h-21,overRight(mx,my)?RED:INK,false);
    }

    private boolean overRight(double mx,double my) {
        return mx>=x+w-90 && mx<x+w && my>=y+h-29 && my<y+h;
    }

    boolean click(double mx,double my) {
        if (photo) return overRight(mx,my);
        if (mx>=x+w-31 && mx<x+w && my>=y && my<y+28) return true;
        if (overRight(mx,my)) {
            if (page==last()) return true;
            page++;
        } else if (mx>=x && mx<x+90 && my>=y+h-29 && my<y+h && page>0) page--;
        return false;
    }

    boolean key(int key) {
        switch (key) {
            case GLFW.GLFW_KEY_ESCAPE, GLFW.GLFW_KEY_E -> { return true; }
            case GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_PAGE_UP -> scroll(1);
            case GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_PAGE_DOWN, GLFW.GLFW_KEY_SPACE -> scroll(-1);
        }
        return false;
    }

    void scroll(double delta) {
        page=Mth.clamp(page-(int)Math.signum(delta),0,last());
    }
}
