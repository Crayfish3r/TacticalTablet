package com.makar.utopia.client;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** A single fading panel per existing surface, not a second tutorial state machine. */
final class NewPlayerHud {
    enum Surface { WORLD, TABLET, TRAINER }
    record Hint(String category,String title,String message,String counter,int accent) {}
    static final int OLIVE=0xb6c6a0, GOLD=0xd4be86, WARNING=0xe0a47d;
    private static final Transition[] STATES=new Transition[Surface.values().length];
    static { for (int i=0;i<STATES.length;i++) STATES[i]=new Transition(); }
    private NewPlayerHud() {}
    private static final class Transition {
        Hint shown;
        long changed,lastDraw;
        float initial;
        boolean exiting;
        float opacity(long now) {
            float t=Math.max(0,Math.min(1,(now-changed)/(exiting?150f:200f)));
            return exiting?initial*(1-t):initial+(1-initial)*t;
        }
        void clear() { shown=null; changed=lastDraw=0; initial=0; exiting=false; }
        float update(Hint requested,long now) {
            if (lastDraw!=0 && now-lastDraw>500) clear();
            lastDraw=now;
            if (shown==null) {
                if (requested==null) return 0;
                shown=requested; changed=now; initial=0; exiting=false;
            } else if (shown.equals(requested)) {
                if (exiting) { initial=opacity(now); changed=now; exiting=false; }
            } else {
                if (!exiting) { initial=opacity(now); changed=now; exiting=true; }
                if (now-changed>=150) {
                    shown=requested; changed=now; initial=0; exiting=false;
                    if (shown==null) return 0;
                }
            }
            return opacity(now);
        }
    }
    static void clear(Surface surface) { STATES[surface.ordinal()].clear(); }
    static void clear() { for (var state:STATES) state.clear(); }
    private static int rgba(int rgb,int alpha,float opacity) {
        return (Math.max(0,Math.min(255,Math.round(alpha*opacity)))<<24)|(rgb&0xffffff);
    }
    static void render(GuiGraphics g,Surface surface,Hint hint,int x,int y,int maxWidth,int maxHeight) {
        var state=STATES[surface.ordinal()];
        float opacity=state.update(hint,Util.getMillis());
        var shown=state.shown;
        // Font treats near-zero alpha as an opaque legacy RGB color, so skip it entirely.
        if (shown==null || opacity<0.025f) return;
        int width=Math.min(maxWidth,g.guiWidth()-x-8);
        if (width<108 || g.guiHeight()<100) return;
        var font=Minecraft.getInstance().font;
        var lines=font.split(Component.literal(shown.message()),width-16);
        int height=30+lines.size()*10;
        if (height>maxHeight || y+height>g.guiHeight()-8) return;
        g.fill(x,y,x+width,y+height,rgba(0x151d19,235,opacity));
        g.renderOutline(x,y,width,height,rgba(0x40504a,220,opacity));
        g.fill(x,y,x+2,y+height,rgba(shown.accent(),255,opacity));
        int counterWidth=shown.counter().isEmpty()?0:font.width(shown.counter())+8;
        g.drawString(font,font.plainSubstrByWidth(shown.category(),Math.max(1,width-16-counterWidth)),x+8,y+5,
                rgba(shown.accent(),255,opacity),false);
        if (counterWidth!=0) g.drawString(font,shown.counter(),x+width-8-font.width(shown.counter()),y+5,
                rgba(0xa4b5a9,255,opacity),false);
        g.drawString(font,font.plainSubstrByWidth(shown.title(),width-16),x+8,y+16,rgba(0xecece0,255,opacity),false);
        for (int i=0;i<lines.size();i++) g.drawString(font,lines.get(i),x+8,y+28+i*10,rgba(0xe0e5da,255,opacity),false);
    }
    static void protection(GuiGraphics g) {
        var font=Minecraft.getInstance().font;
        String label="Защита новичка";
        int x=8,y=8,w=font.width(label)+23;
        if (g.guiWidth()<x+w+8 || g.guiHeight()<40) return;
        g.fill(x,y,x+w,y+15,0xe8151d19);
        g.renderOutline(x,y,w,15,0xff40504a);
        // A small pixel-art shield, no dependency on a glyph supplied by a resource pack.
        g.fill(x+5,y+3,x+13,y+8,0xffb6c6a0);
        g.fill(x+6,y+8,x+12,y+10,0xffb6c6a0);
        g.fill(x+8,y+10,x+10,y+12,0xffb6c6a0);
        g.drawString(font,label,x+17,y+4,0xffb6c6a0,false);
    }
}
