package com.makar.utopia.client;

import com.makar.utopia.persistence.player.PaymentHistory;
import com.makar.utopia.shop.People;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

import static com.makar.utopia.client.PeoplePanel.*;
import static com.makar.utopia.shop.MoneyNetwork.*;

/** Owned by one People panel. A payment preview is always a server reply, never a draft. */
final class MoneyPanel {
    private static final DateTimeFormatter UTC=DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm 'UTC'",Locale.ROOT)
            .withZone(ZoneOffset.UTC);
    private static final int TOP=96, ROW=30;
    private static View view;
    private static long now,received,redraw;
    private final UUID peer;
    private final boolean ask;
    private boolean requests,editingComment;
    private String amount="",comment="";
    private Offer preview,request;
    private Receipt receipt;
    private long confirmAfter;
    private int scroll;
    private List<UUID> displayed=List.of();

    MoneyPanel(UUID peer,boolean ask) {
        this.peer=peer;
        this.ask=ask;
        requests=count()>0;
    }
    static MoneyPanel history() {
        var panel=new MoneyPanel(null,false);
        panel.requests=false;
        return panel;
    }
    static void clear() { view=null; now=received=redraw=0; }
    static void update(Update packet) {
        view=packet.view();
        now=packet.now();
        received=Util.getMillis();
    }
    static void tick() {
        if(Util.getMillis()>=redraw) {
            redraw=Util.getMillis()+500;
            repaint();
        }
    }
    private static long clock() { return now+(Util.getMillis()-received); }
    static int count() { return view==null?0:view.requests().size(); }
    private static String dollars(long cents) { return String.format(Locale.ROOT,"$%d.%02d",cents/100,cents%100); }
    private static String remaining(Offer offer) {
        long seconds=Math.max(0,offer.expires()-clock()+999)/1000;
        return String.format(Locale.ROOT,"%d:%02d",seconds/60,seconds%60);
    }
    private static String balance() {
        var self=Minecraft.getInstance().player.getUUID();
        for(var r:rows())if(r.id().equals(self) && r.cents().isPresent())return dollars(r.cents().getAsLong());
        return "—";
    }
    private static String mode() { return tr("money."+view.mode().name().toLowerCase(Locale.ROOT)); }
    private static void lines(GuiGraphics g,String text,int y,int max,int color) {
        var font=Minecraft.getInstance().font;
        for(var line:font.split(Component.literal(text),350)) {
            if(max--<=0)break;
            g.drawString(font,line,13,y,color,false);
            y+=11;
        }
    }

    private long cents() {
        if(!amount.matches("[0-9]{1,6}(\\.[0-9]{1,2})?"))return 0;
        return new java.math.BigDecimal(amount).movePointRight(2).longValueExact();
    }
    boolean back() {
        if(preview!=null)preview=null;
        else if(request!=null || receipt!=null) { request=null;receipt=null; }
        else return false;
        repaint();
        return true;
    }
    void reply(People.Action action,Offer quote,UUID target,UUID token) {
        if(quote!=null && target.equals(quote.peer()) &&
                (action==People.Action.MONEY_PREVIEW && target.equals(peer) && !ask
                        && quote.cents()==cents() && quote.comment().equals(comment.strip())
                || action==People.Action.MONEY_ACCEPT && request!=null && token.equals(request.token()))) {
            preview=quote;
            confirmAfter=Util.getMillis()+500;
        }
        if(action==People.Action.MONEY_DECLINE && request!=null && request.token().equals(token))request=null;
    }

    void draw(GuiGraphics g,int h) {
        if(view==null) { label(g,tr("loading"),12,37,360,MUTED);return; }
        if(peer!=null && view.mode()!=Mode.ENABLED) { lines(g,mode(),42,5,SAND);return; }
        if(preview!=null || request!=null || receipt!=null) { detail(g,h);return; }
        if(peer!=null) { compose(g,h);return; }
        button(g,6,27,178,21,tr("money.requests",count()),requests);
        button(g,188,27,190,21,tr("money.history"),!requests);
        if(view.mode()==Mode.ENABLED) {
            button(g,6,52,372,20,tr("money.incoming",tr(view.incoming().name().toLowerCase(Locale.ROOT)))+" >",false);
        } else lines(g,mode(),52,2,SAND);
        label(g,tr("money.balance",balance()),11,79,360,MINT);
        int size=requests?view.requests().size():view.history().size();
        int visible=Math.max(1,(h-TOP)/ROW);
        scroll=Math.min(scroll,Math.max(0,size-visible));
        var ids=new ArrayList<UUID>();
        if(size==0)label(g,tr(requests?"money.empty":"money.no_history"),12,TOP+8,355,MUTED);
        for(int i=0;i<visible && scroll+i<size;i++) {
            int y=TOP+i*ROW;
            g.fill(6,y,375,y+ROW-2,PANEL);
            if(requests) {
                var o=view.requests().get(scroll+i);
                ids.add(o.token());
                label(g,o.name(),12,y+4,156,PAPER);
                label(g,dollars(o.cents()),175,y+4,130,SAND);
                label(g,remaining(o),316,y+4,50,MUTED);
                label(g,o.comment().isEmpty()?tr("money.open"):o.comment(),12,y+16,350,MUTED);
            } else {
                var r=view.history().get(scroll+i);
                ids.add(r.id());
                label(g,r.name(),12,y+4,160,PAPER);
                label(g,(r.incoming()?"+ ":"− ")+dollars(r.cents()),175,y+4,185,r.incoming()?MINT:SAND);
                label(g,UTC.format(Instant.ofEpochMilli(r.time()))+"   "+r.comment(),12,y+16,350,MUTED);
            }
        }
        displayed=List.copyOf(ids);
        bar(g,TOP,size,visible,scroll,ROW);
    }

    private void compose(GuiGraphics g,int h) {
        label(g,tr(ask?"money.ask":"money.send")+"  /  "+peerName(peer),11,32,360,PAPER);
        label(g,tr("money.balance",balance()),11,49,360,MINT);
        g.fill(6,66,378,88,editingComment?PANEL:ACTIVE);
        label(g,tr("money.amount"),12,73,186,MUTED);
        label(g,"$"+(amount.isEmpty()?"0.00":amount)+(editingComment?"":"_"),207,73,162,PAPER);
        g.fill(6,92,378,139,editingComment?ACTIVE:PANEL);
        lines(g,comment.isEmpty()?tr("comment"):comment+(editingComment?"_":""),99,3,comment.isEmpty()?MUTED:PAPER);
        label(g,comment.length()+"/80",325,128,45,MUTED);
        lines(g,tr(ask?"money.ask_hint":"money.hint"),148,4,SAND);
        boolean valid=PaymentHistory.valid(cents(),comment);
        button(g,6,h-31,372,24,tr(!valid?"money.enter":ask?"money.ask_send":"money.preview"),valid);
    }

    private boolean current(Offer offer) {
        return view.mode()==Mode.ENABLED && offer.expires()>clock()
                && (request==null || view.requests().contains(request));
    }
    private void detail(GuiGraphics g,int h) {
        if(receipt!=null) {
            label(g,tr(receipt.incoming()?"money.from":"money.to",receipt.name()),11,34,360,PAPER);
            label(g,dollars(receipt.cents())+"   /   "+UTC.format(Instant.ofEpochMilli(receipt.time())),11,56,361,MINT);
            lines(g,receipt.comment(),79,3,PAPER);
            label(g,tr("money.receipt"),11,134,355,MUTED);
            lines(g,receipt.id().toString(),150,2,MUTED);
            return;
        }
        var o=preview!=null?preview:request;
        if(!current(o)) { lines(g,tr("error.money_gone"),42,3,SAND);return; }
        label(g,tr(preview==null?"money.request_from":"money.to",o.name()),11,33,280,PAPER);
        label(g,remaining(o),324,33,47,SAND);
        label(g,tr("money.balance",balance()),11,52,360,MUTED);
        label(g,tr("money.total",dollars(o.cents())),11,72,360,SAND);
        lines(g,o.comment(),93,3,PAPER);
        lines(g,tr(preview==null?"money.review":"money.warning"),141,4,SAND);
        button(g,6,h-31,136,24,tr(preview==null?"decline":"money.back"),false);
        boolean ready=preview==null || Util.getMillis()>=confirmAfter;
        button(g,146,h-31,232,24,tr(preview==null?"money.accept":ready?"money.confirm":"money.check"),ready);
    }

    void click(PeoplePanel panel,int x,int y,int h) {
        if(view==null || x<6 || x>=378 || receipt!=null)return;
        boolean bottom=y>=h-31 && y<h-7;
        if(preview!=null || request!=null) {
            var o=preview!=null?preview:request;
            if(!bottom || !current(o))return;
            if(preview!=null) {
                if(x<142)back();
                else if(x>=146 && Util.getMillis()>=confirmAfter)panel.request(People.Action.MONEY_CONFIRM,o.peer(),"",o.token());
            } else if(x<142 || x>=146)panel.request(x<142?People.Action.MONEY_DECLINE:People.Action.MONEY_ACCEPT,
                    o.peer(),"",o.token());
        } else if(peer!=null) {
            if(view.mode()!=Mode.ENABLED)return;
            if(y>=66 && y<139)editingComment=y>=92;
            else if(bottom && PaymentHistory.valid(cents(),comment))panel.moneyDraft(ask,peer,cents(),comment);
        } else if(y>=27 && y<48) {
            requests=x<186;
            scroll=0;
            displayed=List.of();
        } else if(y>=52 && y<72 && view.mode()==Mode.ENABLED) {
            panel.request(People.Action.MONEY_INCOMING,Minecraft.getInstance().player.getUUID(),"",null);
        } else if(y>=TOP && (y-TOP)/ROW<displayed.size()) {
            UUID id=displayed.get((y-TOP)/ROW);
            if(requests)request=view.requests().stream().filter(o->o.token().equals(id)).findFirst().orElse(null);
            else receipt=view.history().stream().filter(r->r.id().equals(id)).findFirst().orElse(null);
        }
        repaint();
    }

    void scroll(int step) { if(peer==null && request==null && receipt==null)scroll=Math.max(0,scroll-step); }
    void key(int key) {
        if(peer==null || preview!=null || key!=GLFW.GLFW_KEY_BACKSPACE)return;
        if(editingComment && !comment.isEmpty())comment=comment.substring(0,comment.offsetByCodePoints(comment.length(),-1));
        if(!editingComment && !amount.isEmpty())amount=amount.substring(0,amount.length()-1);
        repaint();
    }
    void type(char c) {
        if(peer==null || preview!=null)return;
        if(editingComment) {
            if(comment.length()<80)comment+=c;
        } else {
            if(c==',')c='.';
            String next=amount+c;
            if(next.matches("[0-9]{1,6}(\\.[0-9]{0,2})?"))amount=next;
        }
        repaint();
    }
}
