package com.makar.utopia.client;

import com.makar.utopia.shop.People;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.*;

import static com.makar.utopia.client.PeoplePanel.*;
import static com.makar.utopia.shop.SosNetwork.*;

/** Temporary, recipient-specific calls. No references into the marker or chat archives. */
final class SosPanel {
    private static final Map<UUID,Card> calls=new LinkedHashMap<>();
    private static State state;
    private static long serverTime,receivedAt,redraw;
    private static final int ALERT=0xffffab79, TOP=74, ROW=30;
    private List<UUID> displayed=List.of();
    private UUID selected;
    private boolean composing,everyone,confirm;
    private Reason reason=Reason.MEDICAL;
    private String comment="";
    private int scroll;

    static void clear() {
        calls.clear();
        state=null;
        serverTime=receivedAt=redraw=0;
        repaint();
    }

    static boolean accept(Update update,boolean full) {
        if (full) calls.clear();
        if (update==null) return !full;
        for (var token:update.removed()) calls.remove(token);
        for (var card:update.changes()) {
            if (!calls.containsKey(card.token()) && calls.size()>=People.LIMIT) return false;
            calls.put(card.token(),card);
        }
        state=update.state();
        serverTime=update.now();
        receivedAt=Util.getMillis();
        repaint();
        return true;
    }

    private static long now() { return serverTime+(Util.getMillis()-receivedAt); }
    static void tick(boolean shown) {
        if (state==null || Util.getMillis()<redraw) return;
        redraw=Util.getMillis()+500;
        long time=now();
        if (calls.values().removeIf(card->card.expires()<=time) || shown) repaint();
    }
    static Collection<Card> markers() { return calls.values(); }
    static boolean hasMarker(UUID token,boolean exact) {
        var card=calls.get(token);
        return card!=null && card.responding() && card.exact()==exact;
    }
    static int count() { return calls.size(); }
    static boolean active(UUID author) {
        for (var card:calls.values()) if (author.equals(card.owner())) return true;
        return false;
    }
    private static UUID me() { return Minecraft.getInstance().player.getUUID(); }
    private static String key(Enum<?> e) { return e.name().toLowerCase(Locale.ROOT); }
    private static String reason(Reason reason) { return tr("sos.reason."+key(reason)); }
    private static String time(long end) {
        long seconds=Math.max(0,Math.min(600_000L,end-now())+999)/1000;
        return (seconds/60)+":"+(seconds%60<10?"0":"")+(seconds%60);
    }

    boolean nested() { return composing || selected!=null; }
    boolean back() {
        if (!nested()) return false;
        selected=null;
        composing=everyone=confirm=false;
        comment="";
        repaint();
        return true;
    }
    void confirmed(People.Action action,UUID token) {
        if (action==People.Action.SOS_SEND) {
            back();
            for (var card:calls.values()) if (card.owner().equals(me())) selected=card.token();
        } else if ((action==People.Action.SOS_END || action==People.Action.SOS_DECLINE) && Objects.equals(selected,token))
            back();
    }

    void draw(GuiGraphics g,int h) {
        if (state==null) { label(g,tr("loading"),12,35,360,MUTED); return; }
        if (state.access()==Access.UNAVAILABLE) { label(g,tr("error.sos_zone"),10,37,364,SAND); return; }
        if (composing) { compose(g,h); return; }
        if (selected!=null) {
            var card=calls.get(selected);
            if (card==null) label(g,tr("error.sos_gone"),12,37,360,MUTED);
            else detail(g,h,card);
            return;
        }
        UUID self=me();
        String action=active(self)?tr("sos.mine"):state.readyAt()>now()?tr("sos.wait",time(state.readyAt())):tr("sos.new");
        button(g,6,27,145,21,action,active(self) || state.readyAt()<=now());
        button(g,155,27,223,21,tr("sos.incoming",tr(key(state.incoming())))+" >",false);
        label(g,tr("sos.calls")+"  /  "+count(),10,56,356,SAND);
        var ids=new ArrayList<>(calls.keySet());
        ids.sort(Comparator.comparingInt((UUID token)->{
            var c=calls.get(token);
            return c.owner().equals(self)?0:c.responding()?1:2;
        }).thenComparingLong(token->calls.get(token).expires()));
        int visible=(h-TOP)/ROW;
        scroll=Math.min(scroll,Math.max(0,ids.size()-visible));
        displayed=List.copyOf(ids.subList(scroll,Math.min(ids.size(),scroll+visible)));
        if (displayed.isEmpty()) label(g,tr("sos.empty"),12,TOP+9,354,MUTED);
        for (int i=0;i<displayed.size();i++) {
            var c=calls.get(displayed.get(i));
            int y=TOP+i*ROW;
            boolean own=self.equals(c.owner());
            g.fill(6,y,375,y+ROW-2,PANEL);
            g.fill(6,y,8,y+ROW-2,own?SAND:c.responding()?MINT:ALERT);
            face(g,c.owner(),13,y+5,18);
            label(g,own?tr("sos.mine"):c.name(),38,y+4,141,PAPER);
            label(g,reason(c.reason()),38,y+16,172,MUTED);
            label(g,tr(c.everyone()?"sos.public":"friends"),185,y+4,116,SAND);
            label(g,time(c.expires()),326,y+4,42,PAPER);
            String summary=own?tr("sos.helpers",c.helpers().size()):tr(c.responding()?"sos.responding":"sos.details");
            label(g,summary+" >",217,y+16,153,c.responding()?MINT:MUTED);
        }
        bar(g,TOP,ids.size(),visible,scroll,ROW);
    }

    private void compose(GuiGraphics g,int h) {
        label(g,tr("sos.new"),10,30,360,ALERT);
        button(g,6,45,214,21,reason(reason)+" >",false);
        button(g,224,45,154,21,tr(everyone?"sos.public":"friends")+" >",everyone);
        g.fill(6,70,378,113,PANEL);
        if (comment.isEmpty()) label(g,tr("comment"),12,77,312,MUTED);
        else wrapped(g,comment+"_",12,75,305,3,PAPER);
        label(g,comment.length()+"/80",325,100,47,MUTED);
        label(g,tr("sos.timing"),11,120,360,SAND);
        String hint=everyone?"sos.warning":state.access()==Access.FRIENDS?"sos.training":"sos.privacy";
        wrapped(g,tr(hint),11,138,359,4,everyone?ALERT:MUTED);
        button(g,6,h-31,120,24,tr("sos.cancel"),false);
        button(g,130,h-31,248,24,tr(everyone && confirm?"sos.confirm":"sos.send"),true);
    }

    private static void wrapped(GuiGraphics g,String value,int x,int y,int width,int max,int color) {
        var font=Minecraft.getInstance().font;
        for (var line:font.split(Component.literal(value),width)) {
            if (max--<=0) break;
            g.drawString(font,line,x,y,color,false);
            y+=11;
        }
    }

    private void detail(GuiGraphics g,int h,Card card) {
        boolean own=card.owner().equals(me());
        g.fill(6,27,378,66,PANEL);
        face(g,card.owner(),12,34,24);
        label(g,card.name(),43,32,160,PAPER);
        label(g,reason(card.reason()),43,47,194,ALERT);
        label(g,tr(card.everyone()?"sos.public":"friends"),209,32,102,MUTED);
        label(g,time(card.expires()),324,32,47,SAND);
        String place=card.exact()?tr("sos.point",card.x(),card.y().getAsInt(),card.z()):tr("sos.area",card.x(),card.z());
        label(g,place,10,72,365,MINT);
        wrapped(g,card.comment(),10,88,361,3,PAPER);
        if (own) {
            label(g,tr("sos.helpers",card.helpers().size()),10,125,364,SAND);
            for (int i=0;i<card.helpers().size();i++)
                label(g,card.helpers().get(i),12+i%2*182,140+(i/2)*13,177,PAPER);
            button(g,6,h-31,372,24,tr("sos.end"),false);
        } else {
            wrapped(g,tr(card.responding()?"sos.marked":"sos.voluntary"),11,131,359,4,MUTED);
            button(g,6,h-31,153,24,tr("sos.decline"),false);
            button(g,163,h-31,215,24,tr(card.responding()?"sos.show":"sos.respond"),true);
        }
    }

    void click(PeoplePanel panel,int x,int y,int h) {
        if (state==null || state.access()==Access.UNAVAILABLE || x<6 || x>=378) return;
        if (composing) {
            if (y>=45 && y<66) {
                if (x<220) reason=Reason.values()[(reason.ordinal()+1)%Reason.values().length];
                else if (x>=224 && state.access()==Access.PUBLIC) everyone=!everyone;
                confirm=false;
            } else if (y>=h-31 && y<h-7) {
                if (x<126) back();
                else if (x>=130) {
                    if (everyone && !confirm) confirm=true;
                    else panel.sendSos(new Draft(reason,everyone),comment);
                }
            }
        } else if (selected!=null) {
            var card=calls.get(selected);
            if (card==null || y<h-31 || y>=h-7) return;
            if (card.owner().equals(me())) panel.request(People.Action.SOS_END,me(),"",selected);
            else if (x<159) panel.request(People.Action.SOS_DECLINE,card.owner(),"",selected);
            else if (x>=163) {
                if (!card.responding()) panel.request(People.Action.SOS_RESPOND,card.owner(),"",selected);
                else if (Minecraft.getInstance().screen instanceof TabletPrototypeScreen screen) {
                    screen.map().focusSos(card);
                    panel.toggle();
                }
            }
        } else if (y>=27 && y<48) {
            if (x>=155) panel.request(People.Action.SOS_INCOMING,me(),"",null);
            else if (x<151) {
                if (active(me())) {
                    for (var card:calls.values()) if (card.owner().equals(me())) selected=card.token();
                } else if (state.readyAt()<=now()) {
                    reason=Reason.MEDICAL;
                    composing=true;
                    everyone=confirm=false;
                    comment="";
                }
            }
        } else if (y>=TOP && (y-TOP)/ROW<displayed.size() && (y-TOP)%ROW<ROW-2) {
            selected=displayed.get((y-TOP)/ROW);
        }
        repaint();
    }

    void scroll(int step) { if (!nested()) scroll=Math.max(0,scroll-step); }
    void key(int key) {
        if (composing && key==GLFW.GLFW_KEY_BACKSPACE && !comment.isEmpty()) {
            comment=comment.substring(0,comment.offsetByCodePoints(comment.length(),-1));
            confirm=false;
            repaint();
        }
    }
    void type(char c) {
        if (composing && comment.length()<80 && !Character.isISOControl(c)) {
            comment+=c;
            confirm=false;
            repaint();
        }
    }
}
