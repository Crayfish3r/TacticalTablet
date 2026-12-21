package com.makar.utopia.client;

import com.makar.utopia.shop.People;
import com.makar.utopia.shop.PinInvites.Offer;
import com.makar.utopia.shop.Waypoints;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

import static com.makar.utopia.client.PeoplePanel.*;

/** Views inside the existing players panel. All hit boxes use the tablet's logical pixels. */
final class PeopleChat {
    private enum Page { CHAT, SHARE, CARD }
    private record Line(FormattedCharSequence text,boolean mine,int width,boolean stamp) {}
    private static final DateTimeFormatter CLOCK=DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());
    private static final int TOP=57, STEP=11;
    private final UUID peer;
    private Page page=Page.CHAT;
    private int history,pinScroll,cursor;
    private String comment="";
    private UUID selectedPin,card;
    private final List<Line> lines=new ArrayList<>();
    private long wrapped=-1;
    private String language;

    PeopleChat(UUID id) {
        peer=id;
        cursor=PeopleMail.draft(id).length();
    }

    private static String dimension(String id) {
        return switch (id) {
            case "minecraft:overworld" -> tr("overworld");
            case "minecraft:the_nether" -> tr("nether");
            case "minecraft:the_end" -> tr("end");
            default -> Component.translatableWithFallback("dimension."+id.replace(':','.'),tr("other_dimension")).getString();
        };
    }

    private void page(Page next) {
        page=next;
        cursor=input().length();
        repaint();
    }
    void share() { if (writable()) page(Page.SHARE); }
    String backLabel(boolean inbox) { return page!=Page.CHAT?"chat":inbox?"chats":"my_short"; }
    boolean back() {
        if (page==Page.CHAT) return false;
        page(Page.CHAT);
        return true;
    }
    void confirmed(People.Action action,UUID reference) {
        if (action==People.Action.MESSAGE) {
            history=0;
            if (page==Page.CHAT) cursor=PeopleMail.draft(peer).length();
        } else if (action==People.Action.SHARE_PIN && Objects.equals(reference,selectedPin)) {
            comment="";
            selectedPin=null;
            if (page==Page.SHARE) page(Page.CHAT);
        } else if (page==Page.CARD && Objects.equals(reference,card)) page(Page.CHAT);
    }
    private boolean writable() { return online(peer) && !blocked(peer); }

    void draw(GuiGraphics g,int h) {
        g.fill(6,27,378,53,PANEL);
        face(g,peer,10,31,18);
        label(g,peerName(peer),34,31,138,PAPER);
        label(g,tr(!online(peer)?"offline":blocked(peer)?"blocked":"connected"),34,42,138,MUTED);
        if (page==Page.CHAT) {
            if (writable()) button(g,176,30,116,20,tr("share_pin"),false);
            int n=PeopleMail.cards(peer).size();
            if (n>0) button(g,296,30,79,20,tr("cards",n),true);
            drawMessages(g,h);
            if (writable()) drawInput(g,h);
            else label(g,tr(blocked(peer)?"blocked_chat":"offline_history"),11,h-19,362,MUTED);
            if (history==0) PeopleMail.read(peer);
        } else if (page==Page.SHARE) {
            label(g,tr("choose_pin"),178,36,195,SAND);
            drawPins(g,h);
        } else drawCard(g,h);
    }

    private void wrap() {
        var mc=Minecraft.getInstance();
        String lang=mc.getLanguageManager().getSelected();
        if (wrapped==mailVersion() && lang.equals(language)) return;
        wrapped=mailVersion();
        language=lang;
        lines.clear();
        for (var entry:PeopleMail.messages(peer)) {
            var body=mc.font.split(Component.literal(entry.text()),252);
            int width=48;
            for (var text:body) width=Math.max(width,mc.font.width(text)+12);
            String time=CLOCK.format(Instant.ofEpochMilli(entry.time()));
            lines.add(new Line(Component.literal(time).getVisualOrderText(),entry.mine(),width,true));
            for (var text:body) lines.add(new Line(text,entry.mine(),width,false));
        }
    }

    private void drawMessages(GuiGraphics g,int h) {
        wrap();
        int max=Math.max(1,(h-31-TOP)/STEP);
        history=Math.min(history,Math.max(0,lines.size()-max));
        int end=lines.size()-history,begin=Math.max(0,end-max);
        int y=h-31-(end-begin)*STEP;
        if (lines.isEmpty()) label(g,tr("start_chat"),12,68,355,MUTED);
        for (int i=begin;i<end;i++,y+=STEP) {
            var line=lines.get(i);
            int x=line.mine?374-line.width:7;
            g.fill(x,y+(line.stamp?1:0),x+line.width,y+STEP,line.mine?ACTIVE:PANEL);
            g.fill(x,y+1,x+2,y+STEP,line.mine?MINT:SAND);
            int color=line.stamp?(line.mine?MINT:SAND):PAPER;
            g.drawString(Minecraft.getInstance().font,line.text,x+6,y+2,color,false);
        }
        bar(g,TOP,lines.size(),max,begin,STEP);
    }

    private static UUID pinKey(Waypoints.Pin pin) {
        return Waypoints.shareKey(Minecraft.getInstance().level.dimension().location().toString(),pin);
    }
    private static String coordinates(Waypoints.Pin pin) { return pin.x()+" / "+pin.y()+" / "+pin.z(); }

    private void drawPins(GuiGraphics g,int h) {
        if (!writable()) { label(g,tr("error.denied"),12,65,353,MUTED); return; }
        var pins=MapMarkers.ownPins();
        int count=(h-52-TOP)/20;
        pinScroll=Math.min(pinScroll,Math.max(0,pins.size()-count));
        if (pins.isEmpty()) label(g,tr("no_pins"),12,66,355,MUTED);
        for (int i=0;i<count && i+pinScroll<pins.size();i++) {
            var pin=pins.get(i+pinScroll);
            int y=TOP+i*20;
            g.fill(6,y,375,y+18,pinKey(pin).equals(selectedPin)?ACTIVE:PANEL);
            g.fill(10,y+5,16,y+12,pin.color());
            label(g,pin.title(),22,y+5,185,PAPER);
            label(g,coordinates(pin),210,y+5,160,MUTED);
        }
        bar(g,TOP,pins.size(),count,pinScroll,20);
        var selected=pins.stream().filter(p->pinKey(p).equals(selectedPin)).findFirst();
        label(g,selected.map(p->tr("chosen",p.title())).orElse(tr("choose_pin")),10,h-45,362,SAND);
        if (selected.isPresent()) drawInput(g,h);
    }

    private void drawCard(GuiGraphics g,int h) {
        var cards=PeopleMail.cards(peer);
        var offer=cards.stream().filter(o->o.token().equals(card)).findFirst().orElse(null);
        if (offer==null) { label(g,tr("error.pin_expired"),12,68,356,SAND); return; }
        int index=cards.indexOf(offer);
        label(g,tr("card_page",index+1,cards.size()),178,36,129,SAND);
        if (cards.size()>1) {
            button(g,310,30,30,20,"<",false);
            button(g,344,30,30,20,">",false);
        }
        var pin=offer.pin();
        g.fill(7,59,377,h-36,PANEL);
        g.fill(7,59,10,h-36,pin.color());
        label(g,pin.title(),17,68,350,MINT);
        label(g,dimension(offer.dimension()),17,84,350,PAPER);
        label(g,"X / Y / Z    "+coordinates(pin),17,98,350,MUTED);
        var font=Minecraft.getInstance().font;
        int y=116;
        for (var text:font.split(Component.literal(offer.comment()),344)) {
            if (y>h-68) break;
            g.drawString(font,text,17,y,PAPER,false);
            y+=11;
        }
        label(g,tr("copy_hint"),17,h-54,347,SAND);
        button(g,7,h-30,221,24,tr("add_pin"),true);
        button(g,232,h-30,145,24,tr("decline"),false);
    }

    private String input() { return page==Page.SHARE?comment:PeopleMail.draft(peer); }
    private void edit(String text,int pos) {
        if (page==Page.SHARE) comment=text;
        else PeopleMail.draft(peer,text);
        cursor=pos;
        repaint();
    }
    private void drawInput(GuiGraphics g,int h) {
        String value=input();
        cursor=Math.min(cursor,value.length());
        var font=Minecraft.getInstance().font;
        String display=value.isEmpty()?tr(page==Page.SHARE?"comment":"message")
                :font.plainSubstrByWidth(value.substring(0,cursor),236,true)+"|"+value.substring(cursor);
        g.fill(6,h-26,270,h-5,PANEL);
        label(g,display,11,h-19,254,value.isEmpty()?MUTED:PAPER);
        button(g,273,h-26,22,21,"×",false);
        button(g,299,h-26,79,21,tr("send"),page==Page.CHAT?!value.isBlank():selectedPin!=null);
    }

    void click(PeoplePanel panel,int x,int y,int h) {
        if (page==Page.CARD) {
            var cards=PeopleMail.cards(peer);
            var offer=cards.stream().filter(o->o.token().equals(card)).findFirst().orElse(null);
            if (offer==null) return;
            if (x>=310 && x<374 && y>=30 && y<50) {
                int i=Math.floorMod(cards.indexOf(offer)+(x<342?-1:1),cards.size());
                card=cards.get(i).token();
                repaint();
            } else if (y>=h-30 && y<h-6 && x>=7 && x<377) {
                if (x<228) panel.request(People.Action.ACCEPT_PIN,peer,"",card);
                else if (x>=232) panel.request(People.Action.DECLINE_PIN,peer,"",card);
            }
            return;
        }
        if (page==Page.CHAT && y>=30 && y<50) {
            var cards=PeopleMail.cards(peer);
            if (x>=296 && x<375 && !cards.isEmpty()) {
                card=cards.get(0).token();
                page(Page.CARD);
            } else if (x>=176 && x<292 && writable()) page(Page.SHARE);
            return;
        }
        if (!writable()) return;
        if (page==Page.SHARE && x>=6 && x<375 && y>=TOP && y<TOP+20*((h-52-TOP)/20)) {
            int i=pinScroll+(y-TOP)/20;
            var pins=MapMarkers.ownPins();
            if (i<pins.size()) { selectedPin=pinKey(pins.get(i)); repaint(); }
        }
        if (page==Page.SHARE && selectedPin==null) return;
        if (y>=h-26 && y<h-5) {
            if (x>=299 && x<378) submit(panel);
            if (x>=273 && x<295) edit("",0);
        }
    }

    private void submit(PeoplePanel panel) {
        if (!writable()) return;
        if (page==Page.CHAT && !input().isBlank()) panel.request(People.Action.MESSAGE,peer,input(),null);
        if (page==Page.SHARE && selectedPin!=null && MapMarkers.ownPins().stream().anyMatch(p->pinKey(p).equals(selectedPin)))
            panel.request(People.Action.SHARE_PIN,peer,comment,selectedPin);
    }
    void scroll(int step) {
        if (page==Page.CHAT) history=Math.max(0,history+step*3);
        if (page==Page.SHARE) pinScroll=Math.max(0,pinScroll-step);
    }
    void key(PeoplePanel panel,int key) {
        if (page==Page.CARD || page==Page.SHARE && selectedPin==null || !writable()) return;
        String s=input();
        cursor=Math.min(cursor,s.length());
        switch (key) {
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> submit(panel);
            case GLFW.GLFW_KEY_HOME -> cursor=0;
            case GLFW.GLFW_KEY_END -> cursor=s.length();
            case GLFW.GLFW_KEY_LEFT -> { if (cursor>0) cursor=s.offsetByCodePoints(cursor,-1); }
            case GLFW.GLFW_KEY_RIGHT -> { if (cursor<s.length()) cursor=s.offsetByCodePoints(cursor,1); }
            case GLFW.GLFW_KEY_BACKSPACE -> {
                if (cursor>0) {
                    int prev=s.offsetByCodePoints(cursor,-1);
                    edit(s.substring(0,prev)+s.substring(cursor),prev);
                }
            }
            case GLFW.GLFW_KEY_DELETE -> {
                if (cursor<s.length()) edit(s.substring(0,cursor)+s.substring(s.offsetByCodePoints(cursor,1)),cursor);
            }
            default -> { return; }
        }
        repaint();
    }
    void type(char c) {
        if (page==Page.CARD || page==Page.SHARE && selectedPin==null || !writable() || Character.isISOControl(c)) return;
        String s=input();
        if (s.length()>=(page==Page.SHARE?80:180)) return;
        cursor=Math.min(cursor,s.length());
        edit(s.substring(0,cursor)+c+s.substring(cursor),cursor+1);
    }
}
