package com.makar.utopia.client;

import com.makar.utopia.shop.People;
import com.makar.utopia.shop.Shop;
import com.makar.utopia.shop.SosNetwork;
import com.makar.utopia.shop.PinInvites;
import net.minecraft.network.Connection;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import java.util.*;

public final class PeoplePanel {
    private static List<People.Row> rows=List.of();
    private static final Map<UUID,People.Row> roster=new LinkedHashMap<>();
    private static UUID stream;
    private static long sequence,retryAt;
    private static boolean waiting;
    private static long mailVersion;
    private static People.Action submitted;
    private static UUID submittedPeer,submittedRef;
    private static long revision;
    private static People.Settings settings;
    private static long serial,pending,timeout,noticeUntil;
    private static String notice="";
    static final int PAPER=0xffe6ece4, MUTED=0xffabb9b3, MINT=0xff8fe2c4, SAND=0xffefcd8e,
            PANEL=0xff1d3033, FIELD=0xff263c3c, ACTIVE=0xff35554b, BG=0xff101c20;
    private static final int LIST_TOP=52, ROW=29, BLOCK_TOP=51, BLOCK_ROW=22;
    private static final String[] FILTERS={"all","friends","requests"};
    private UUID selected;
    private int scroll,filter,blockScroll,inboxScroll;
    private boolean blocks;
    private String query="";
    private boolean inbox;
    private PeopleChat chat;
    private SosPanel sos;
    private MoneyPanel money;
    private StatisticsPanel statistics;
    private static long listVersion;
    private long source=-1;
    private List<UUID> filtered=List.of();
    boolean shown;

    static List<People.Row> rows() { return rows; }
    static long revision() { return revision; }

    static int loads;
    public static void update(List<People.Row> list,int carried) {
        if (loads!=carried) { loads=carried; revision++; }
        if (!rows.equals(list)) {
            var previous=rows;
            rows=list;
            listVersion++;
            revision++;
            if (Minecraft.getInstance().screen instanceof TabletPrototypeScreen screen) {
                for (var old:previous) {
                    var next=roster.get(old.id());
                    if (old.visible() && (next==null || !next.visible()) || old.nearby() && (next==null || !next.nearby()))
                        screen.map().invalidatePlayer(old.id());
                }
            }
        }
    }
    static void openRoster() {
        closeRoster();
        stream=UUID.randomUUID();
        requestFull(People.Action.OPEN);
    }

    private static void requestFull(People.Action action) {
        waiting=true;
        retryAt=net.minecraft.Util.getMillis()+2500;
        People.send(action,stream,"");
    }

    private static void notice(String key) {
        notice=key;
        noticeUntil=net.minecraft.Util.getMillis()+3300;
        revision++;
    }

    static void retryRoster() {
        if (Minecraft.getInstance().screen instanceof TabletPrototypeScreen tablet && tablet.map().people.money!=null)
            MoneyPanel.tick();
        SosPanel.tick(Minecraft.getInstance().screen instanceof TabletPrototypeScreen screen && screen.map().people.sos!=null);
        long now=net.minecraft.Util.getMillis();
        if (!notice.isEmpty() && now>=noticeUntil) { notice=""; revision++; }
        if (stream==null) return;
        if (pending!=0 && now>=timeout) {
            pending=0;
            resync();
            notice(submitted==People.Action.MONEY_CONFIRM?"money.unknown":"timeout");
        }
        if (waiting && now>=retryAt) {
            openRoster();
            notice("retry");
        }
    }

    public static void accept(People.Statistics packet) {
        if(!packet.stream().equals(stream)||packet.serial()!=pending||submitted!=People.Action.STATS_VIEW)return;
        if(Minecraft.getInstance().screen instanceof TabletPrototypeScreen screen){var panel=screen.map().people;if(panel.statistics!=null){panel.statistics.accept(packet);revision++;}}
    }
    public static void accept(People.Reply reply) {
        if (!reply.stream().equals(stream) || reply.serial()!=pending) return;
        pending=0;
        revision++;
        if (reply.revision()>sequence || reply.revision()==0 && sequence>0) resync();
        if (submitted==People.Action.MONEY_CONFIRM && Minecraft.getInstance().screen instanceof TabletPrototypeScreen screen
                && screen.map().people.money!=null) screen.map().people.money=MoneyPanel.history();
        if (reply.result()!=People.Result.OK) {
            if (reply.result()==People.Result.STALE || reply.result()==People.Result.DENIED && reply.serial()==0) resync();
            notice("error."+key(reply.result()));
        } else if (submitted!=null && Minecraft.getInstance().screen instanceof TabletPrototypeScreen screen) {
            var panel=screen.map().people;
            if (panel.chat!=null && submittedPeer.equals(panel.selected)) panel.chat.confirmed(submitted,submittedRef);
            if (panel.sos!=null) panel.sos.confirmed(submitted,submittedRef);
            if (panel.money!=null) panel.money.reply(submitted,reply.quote(),submittedPeer,submittedRef);
            switch (submitted) {
                case MONEY_CONFIRM -> notice("money.sent");
                case MONEY_ASK -> { panel.money=null;notice("money.asked"); }
                case MONEY_DECLINE -> notice("money.declined");
                case SOS_SEND -> notice("sos.sent");
                case SOS_END -> notice("sos.ended");
                case SOS_RESPOND -> notice("sos.responding");
                case SOS_DECLINE -> notice("sos.declined");
                case SHARE_PIN -> notice("pin_sent");
                case ACCEPT_PIN -> notice("pin_added");
                case DECLINE_PIN -> notice("pin_declined");
                default -> { }
            }
        }
        submitted=null;
    }

    private void request(People.Action action,UUID target) { request(action,target,"",null); }

    void sendSos(SosNetwork.Draft draft,String comment) {
        request(People.Action.SOS_SEND,Minecraft.getInstance().player.getUUID(),comment,null,draft);
    }

    void request(People.Action action,UUID target,String text,UUID reference) {
        request(action,target,text,reference,null);
    }

    private void request(People.Action action,UUID target,String text,UUID reference,SosNetwork.Draft draft) {
        request(action,target,text,reference,draft,0);
    }

    void moneyDraft(boolean ask,UUID target,long cents,String text) {
        request(ask?People.Action.MONEY_ASK:People.Action.MONEY_PREVIEW,target,text,null,null,cents);
    }

    private void request(People.Action action,UUID target,String text,UUID reference,SosNetwork.Draft draft,long cents) {
        if (waiting || stream==null || pending!=0 || Minecraft.getInstance().getConnection()==null) return;
        submitted=action;
        submittedPeer=target;
        submittedRef=reference;
        pending=++serial;
        timeout=net.minecraft.Util.getMillis()+4000;
        notice="";
        revision++;
        if (action==People.Action.MESSAGE) PeopleMail.submitting(target);
        People.send(action,target,text,stream,sequence,pending,reference,draft,cents);
    }

    private static void resync() {
        if (waiting) return;
        // Never keep showing old coordinates after a missing revocation or dimension change.
        roster.clear();
        settings=null;
        SosPanel.clear();
        MoneyPanel.clear();
        if(Minecraft.getInstance().screen instanceof TabletPrototypeScreen tablet)tablet.map().people.statistics=null;
        if (Minecraft.getInstance().screen instanceof TabletPrototypeScreen screen && screen.map().people.money!=null)
            screen.map().people.money=MoneyPanel.history();
        update(List.of(),0);
        notice("resync");
        requestFull(People.Action.RESYNC);
    }

    private static boolean delta(UUID session,long next) {
        if (waiting || !session.equals(stream) || next<=sequence) return false;
        if (next!=sequence+1) { resync(); return false; }
        return true;
    }

    public static void accept(People.Roster packet) {
        if (!packet.stream().equals(stream) || packet.revision()<=sequence) return;
        if (packet.full()) roster.clear();
        else if (!delta(packet.stream(),packet.revision())) return;
        for (var id:packet.removed()) roster.remove(id);
        for (var change:packet.changes()) {
            UUID id=change.row().id();
            var old=roster.get(id);
            var row=change.merge(old);
            if (row==null || old==null && roster.size()>=People.LIMIT) { resync(); return; }
            roster.put(id,row);
        }
        if (!SosPanel.accept(packet.calls().orElse(null),packet.full())) { resync(); return; }
        packet.payments().ifPresent(MoneyPanel::update);
        sequence=packet.revision();
        waiting=false;
        packet.settings().ifPresent(s->settings=s);
        revision++;
        update(List.copyOf(roster.values()),packet.loads()<0?loads:packet.loads());
    }

    public static void accept(People.Positions packet) {
        if (!delta(packet.stream(),packet.revision())) return;
        for (var pos:packet.changes()) {
            var old=roster.get(pos.id());
            if (old==null || pos.visible() && !(old.sent() && old.received())) { resync(); return; }
            roster.put(pos.id(),old.move(pos));
        }
        sequence=packet.revision();
        update(List.copyOf(roster.values()),loads);
    }

    static void unsubscribe() {
        if (stream!=null) People.send(People.Action.CLOSE,stream,"");
    }
    static void closeRoster() {
        PeopleMail.flush(true);
        submitted=null;
        submittedPeer=submittedRef=null;
        stream=null;
        pending=serial=0;
        settings=null;
        SosPanel.clear();
        MoneyPanel.clear();
        if(Minecraft.getInstance().screen instanceof TabletPrototypeScreen tablet)tablet.map().people.statistics=null;
        notice="";
        sequence=0;
        waiting=false;
        roster.clear();
        update(List.of(),0);
    }
    static void clear() { closeRoster(); PeopleMail.clear(); revision++; }
    static void mailChanged() { mailVersion++; revision++; }
    static void repaint() { revision++; }
    static long mailVersion() { return mailVersion; }
    static boolean online(UUID id) { return roster.containsKey(id); }
    static String peerName(UUID id) {
        var row=roster.get(id);
        if (row!=null) return row.name();
        String saved=PeopleMail.name(id);
        return saved.isEmpty()?tr("player"):saved;
    }
    public static void receive(People.Message message,Connection source) { PeopleMail.receive(message,source); }
    public static void offer(PinInvites.Offer offer,Connection source) { PeopleMail.offer(offer,source); }
    public static void removeOffer(UUID token,UUID to,Connection source) { PeopleMail.remove(token,to,source); }

    private static boolean self(People.Row r) { return r.id().equals(Minecraft.getInstance().player.getUUID()); }
    static boolean nearby(UUID id) {
        var row=roster.get(id);
        return row!=null && row.nearby();
    }
    static boolean blocked(UUID id) {
        return settings!=null && settings.blocks().stream().anyMatch(entry->entry.id().equals(id));
    }
    private static String key(Enum<?> value) { return value.name().toLowerCase(Locale.ROOT); }
    static String tr(String key,Object... args) {
        return Component.translatable("people.utopia."+key,args).getString();
    }
    private static String fit(String text,int width) {
        var font=Minecraft.getInstance().font;
        return font.width(text)<=width?text:font.plainSubstrByWidth(text,Math.max(0,width-font.width("…")))+"…";
    }
    static void label(GuiGraphics g,String text,int x,int y,int width,int color) {
        g.drawString(Minecraft.getInstance().font,fit(text,width),x,y,color,false);
    }
    static void button(GuiGraphics g,int x,int y,int w,int h,String text,boolean active) {
        g.fill(x,y,x+w,y+h,active?ACTIVE:FIELD);
        if (active) g.fill(x,y+h-1,x+w,y+h,MINT);
        var font=Minecraft.getInstance().font;
        String line=fit(text,w-6);
        g.drawString(font,line,x+(w-font.width(line))/2,y+(h-8)/2,active?MINT:PAPER,false);
    }
    private static void face(GuiGraphics g,People.Row row,int x,int y,int size) {
        face(g,row.id(),x,y,size);
    }
    static void face(GuiGraphics g,UUID id,int x,int y,int size) {
        var client=Minecraft.getInstance().getConnection();
        var info=client==null?null:client.getPlayerInfo(id);
        var texture=info!=null?info.getSkinLocation():DefaultPlayerSkin.getDefaultSkin(id);
        PlayerFaceRenderer.draw(g,texture,x,y,size);
    }
    static void bar(GuiGraphics g,int y,int total,int visible,int offset,int pitch) {
        if (total<=visible) return;
        int height=visible*pitch-2,thumb=Math.max(6,height*visible/total);
        int start=y+(height-thumb)*offset/(total-visible);
        g.fill(378,y,380,y+height,FIELD);
        g.fill(378,start,380,start+thumb,SAND);
    }
    private static String relation(People.Row row) {
        String link=self(row)?"you":row.friend()?"friend":row.sent()?"sent":row.received()?"received":"player";
        return tr(link)+(blocked(row.id())?" / "+tr("blocked"):"");
    }
    private static String status(People.Row row) {
        if (SosPanel.active(row.id())) return tr("sos.help");
        var presence=row.presence();
        return tr("status."+key(presence.status()))+(presence.goal()==People.Goal.ANY?"":" / "+tr("goal."+key(presence.goal())));
    }
    private void select(UUID id) {
        selected=id;
        sos=null;
        money=null;
        statistics=null;
        chat=null;
        blocks=false;
        revision++;
    }
    void toggle() { shown=!shown; inbox=false; select(null); }

    private void refresh(int h) {
        if (source!=listVersion) {
            String search=query.toLowerCase(Locale.ROOT);
            source=listVersion;
            filtered=rows.stream().filter(r->r.name().toLowerCase(Locale.ROOT).contains(search))
                    .filter(r->filter==0 || (filter==1?r.friend():r.sent()!=r.received()))
                    .sorted(Comparator.comparingInt((People.Row r)->r.friend()?0:r.sent() || r.received()?1:2)
                            .thenComparing(People.Row::name,String.CASE_INSENSITIVE_ORDER).thenComparing(People.Row::id))
                    .map(People.Row::id).toList();
        }
        scroll=Math.min(scroll,Math.max(0,filtered.size()-(h-LIST_TOP)/ROW));
        if (settings!=null) blockScroll=Math.min(blockScroll,Math.max(0,settings.blocks().size()-(h-BLOCK_TOP)/BLOCK_ROW));
    }

    void render(GuiGraphics g,int h) {
        g.fill(0,0,384,h,BG);
        g.fill(0,0,384,23,PANEL);
        g.fill(6,7,8,16,SAND);
        String back=money!=null||statistics!=null?"profile":sos!=null && sos.nested()?"sos.calls":blocks?"profile":chat!=null?chat.backLabel(inbox):"title";
        label(g,selected==null && !inbox && sos==null?tr("title"):"< "+tr(back),13,7,79,MINT);
        button(g,313,3,65,17,tr("map")+" >",false);
        if (!notice.isEmpty() || pending!=0) {
            label(g,tr(notice.isEmpty()?"pending":notice),101,7,206,SAND);
        } else {
            label(g,tr("online",rows.size()),94,7,64,MUTED);
            button(g,160,3,76,17,tr("chats")+" "+PeopleMail.total(),inbox || PeopleMail.total()>0);
            button(g,239,3,70,17,tr("my_short"),selected!=null && selected.equals(Minecraft.getInstance().player.getUUID()));
        }
        if (Minecraft.getInstance().getConnection()==null || waiting || settings==null) {
            label(g,tr(Minecraft.getInstance().getConnection()==null?"disconnected":"loading"),13,42,356,MUTED);
            return;
        }
        refresh(h);
        if (statistics!=null) { statistics.draw(g,h);return; }
        if (money!=null) { money.draw(g,h); return; }
        if (sos!=null) { sos.draw(g,h); return; }
        if (chat!=null) { chat.draw(g,h); return; }
        if (inbox) { drawInbox(g,h); return; }
        if (blocks) { drawBlocks(g,h); return; }
        if (selected==null) { drawList(g,h); return; }
        var row=roster.get(selected);
        if (row==null) {
            label(g,tr("error.offline"),13,42,356,MUTED);
            button(g,6,109,372,23,tr("open_chat",PeopleMail.unread(selected)),true);
            return;
        }
        drawProfile(g,row);
        if (self(row)) drawSettings(g,row);
        else drawActions(g,row);
    }

    private void drawList(GuiGraphics g,int h) {
        g.fill(6,27,120,47,FIELD);
        g.fill(6,46,120,47,MINT);
        var font=Minecraft.getInstance().font;
        label(g,query.isEmpty()?tr("search"):font.plainSubstrByWidth(query,77,true)+"_",12,33,90,query.isEmpty()?MUTED:PAPER);
        if (!query.isEmpty()) label(g,"×",106,33,12,SAND);
        for (int i=0;i<FILTERS.length;i++) button(g,124+i*60,27,57,20,tr(FILTERS[i]),filter==i);
        g.fill(304,27,378,47,0xff65392d);
        label(g,tr("sos.short")+"  /  "+SosPanel.count(),314,33,61,0xffffcea6);
        if (filtered.isEmpty()) label(g,tr(rows.isEmpty()?"empty":"no_matches"),12,64,355,MUTED);
        int count=(h-LIST_TOP)/ROW;
        for (int i=0;i<count && scroll+i<filtered.size();i++) {
            var r=roster.get(filtered.get(scroll+i));
            int y=LIST_TOP+i*ROW;
            boolean incoming=r.received() && !r.sent();
            int accent=r.friend()?MINT:incoming?SAND:MUTED;
            g.fill(6,y,375,y+ROW-2,PANEL);
            g.fill(6,y,8,y+ROW-2,accent);
            face(g,r,13,y+4,18);
            label(g,r.name(),38,y+4,155,PAPER);
            label(g,relation(r),38,y+15,155,accent);
            g.fill(197,y+5,198,y+22,FIELD);
            label(g,status(r),205,y+4,165,PAPER);
            if (PeopleMail.unread(r.id())>0) label(g,"• "+tr("unread")+" "+PeopleMail.unread(r.id()),205,y+15,165,SAND);
            else if (incoming) label(g,tr("respond")+" >",205,y+15,165,SAND);
        }
        bar(g,LIST_TOP,filtered.size(),count,scroll,ROW);
    }

    private void drawProfile(GuiGraphics g,People.Row r) {
        g.fill(6,27,378,79,PANEL);
        face(g,r,12,33,24);
        label(g,r.name(),43,32,158,PAPER);
        label(g,relation(r),43,45,158,MINT);
        label(g,status(r),206,32,167,SAND);
        label(g,tr("ping",r.ping()),206,45,167,MUTED);
        g.fill(12,59,372,60,FIELD);
        if(self(r))button(g,277,61,95,16,"Статистика >",false);
        label(g,tr("completed",r.completed()),12,65,188,MUTED);
        if (r.cents().isPresent()) label(g,Shop.dollars(r.cents().getAsLong()),206,65,self(r)?68:166,PAPER);
        else label(g,tr("hidden"),206,65,166,MUTED);
    }

    private void drawSettings(GuiGraphics g,People.Row row) {
        boolean looking=row.presence().status()==People.Status.LOOKING;
        button(g,6,83,looking?198:372,20,tr("status")+" / "+tr("status."+key(row.presence().status()))+" >",true);
        if (looking) button(g,208,83,170,20,tr("goal")+" / "+tr("goal."+key(row.presence().goal()))+" >",false);
        String[] labels={"balance","coordinates","messages","invites"};
        String[] values={settings.balance()?"friends":"only_self",settings.coordinates()?"friends":"none",
                key(settings.messages()),settings.requests()?"all":"none"};
        for (int i=0;i<4;i++) {
            int y=107+i*23;
            g.fill(6,y,378,y+21,PANEL);
            label(g,tr(labels[i]),12,y+6,194,PAPER);
            button(g,213,y,165,21,tr(values[i])+" >",false);
        }
        button(g,6,200,181,22,tr("blocks",settings.blocks().size())+" >",false);
        button(g,191,200,187,22,tr("money.title",MoneyPanel.count())+" >",MoneyPanel.count()>0);
    }

    private void drawBlocks(GuiGraphics g,int h) {
        var entries=settings.blocks();
        label(g,tr("blocks",entries.size()),11,32,360,SAND);
        int count=(h-BLOCK_TOP)/BLOCK_ROW;
        if (entries.isEmpty()) label(g,tr("no_blocks"),11,58,360,MUTED);
        for (int i=0;i<count && blockScroll+i<entries.size();i++) {
            int y=BLOCK_TOP+i*BLOCK_ROW;
            g.fill(6,y,375,y+20,PANEL);
            label(g,entries.get(blockScroll+i).name(),12,y+6,210,PAPER);
            button(g,230,y,145,20,tr("unblock"),false);
        }
        bar(g,BLOCK_TOP,entries.size(),count,blockScroll,BLOCK_ROW);
    }

    private void drawActions(GuiGraphics g,People.Row row) {
        boolean stopped=blocked(selected);
        boolean incoming=row.received() && !row.sent();
        if (!stopped || row.sent()) {
            String action=row.friend()?"remove":row.sent()?"cancel":incoming?"accept":"invite";
            button(g,6,83,incoming?111:231,20,tr(action),incoming);
        }
        if (incoming) button(g,121,83,116,20,tr("decline"),false);
        button(g,241,83,137,20,tr(stopped?"unblock":"block"),false);
        button(g,6,109,372,23,tr("open_chat",PeopleMail.unread(selected)),true);
        if (!stopped) button(g,6,137,372,21,tr("share_pin"),false);
        if (!PeopleMail.cards(selected).isEmpty()) label(g,tr("pin_waiting"),12,168,355,SAND);
        if (!stopped) {
            button(g,6,188,183,25,tr("money.send"),true);
            button(g,193,188,185,25,tr("money.ask"),false);
        }
    }

    private void drawInbox(GuiGraphics g,int h) {
        var ids=PeopleMail.peers();
        int count=(h-LIST_TOP)/ROW;
        inboxScroll=Math.min(inboxScroll,Math.max(0,ids.size()-count));
        label(g,tr(PeopleMail.temporary()?"ram_only":"local_history"),11,33,364,SAND);
        if (ids.isEmpty()) label(g,tr("no_chats"),11,61,360,MUTED);
        for (int i=0;i<count && i+inboxScroll<ids.size();i++) {
            var id=ids.get(i+inboxScroll);
            int y=LIST_TOP+i*ROW;
            g.fill(6,y,375,y+ROW-2,PANEL);
            face(g,id,12,y+4,18);
            label(g,peerName(id),38,y+4,155,PAPER);
            label(g,tr(online(id)?"connected":"offline"),38,y+15,155,MUTED);
            if (PeopleMail.unread(id)>0) label(g,tr("unread")+" "+PeopleMail.unread(id),197,y+4,168,SAND);
            if (!PeopleMail.cards(id).isEmpty()) label(g,tr("cards",PeopleMail.cards(id).size()),197,y+15,168,MINT);
            else if (!PeopleMail.draft(id).isEmpty()) label(g,tr("draft"),197,y+15,168,MUTED);
        }
        bar(g,LIST_TOP,ids.size(),count,inboxScroll,ROW);
    }

    void click(int x,int y,int h) {
        if (y<23) {
            if (x>=313) toggle();
            else if (x<94 && (selected!=null || inbox || sos!=null)) back();
            else if (notice.isEmpty() && pending==0 && !waiting) {
                if (x>=160 && x<236) { inbox=true; select(null); }
                else if (x>=239 && x<309) { inbox=false; select(Minecraft.getInstance().player.getUUID()); }
            }
            return;
        }
        if (waiting || settings==null) return;
        refresh(h);
        if (statistics!=null) { if(pending==0&&statistics.click(x,y,h))request(People.Action.STATS_VIEW,Minecraft.getInstance().player.getUUID());return; }
        if (money!=null) { if (pending==0) money.click(this,x,y,h); return; }
        if (sos!=null) { sos.click(this,x,y,h); return; }
        if (chat!=null) { chat.click(this,x,y,h); return; }
        if (inbox) {
            var ids=PeopleMail.peers();
            int i=(y-LIST_TOP)/ROW;
            if (x>=6 && x<375 && y>=LIST_TOP && i<(h-LIST_TOP)/ROW && i+inboxScroll<ids.size()) {
                select(ids.get(i+inboxScroll));
                chat=new PeopleChat(selected);
            }
            return;
        }
        if (blocks) {
            int i=(y-BLOCK_TOP)/BLOCK_ROW;
            if (x>=230 && x<375 && y>=BLOCK_TOP && (y-BLOCK_TOP)%BLOCK_ROW<20 && i<(h-BLOCK_TOP)/BLOCK_ROW
                    && blockScroll+i<settings.blocks().size())
                request(People.Action.UNBLOCK,settings.blocks().get(blockScroll+i).id());
            return;
        }
        if (selected==null) {
            if (y>=27 && y<47) {
                if (x>=304 && x<378) {
                    sos=new SosPanel();
                    request(People.Action.SOS_LIST,Minecraft.getInstance().player.getUUID());
                    revision++;
                    return;
                }
                if (x>=101 && x<120) query="";
                else if (x>=124 && x<301) filter=(x-124)/60;
                else return;
                refilter();
            }
            int i=(y-LIST_TOP)/ROW;
            if (x>=6 && x<375 && y>=LIST_TOP && (y-LIST_TOP)%ROW<ROW-2 && i<(h-LIST_TOP)/ROW && scroll+i<filtered.size())
                select(filtered.get(scroll+i));
            return;
        }
        var r=roster.get(selected);
        if (x<6 || x>=378) return;
        if (r==null || !self(r)) {
            if (r!=null && !blocked(selected) && y>=188 && y<213 && pending==0) {
                money=new MoneyPanel(selected,x>=193);
                request(People.Action.MONEY_VIEW,Minecraft.getInstance().player.getUUID());
                revision++;
                return;
            }
            boolean share=r!=null && !blocked(selected) && y>=137 && y<158;
            if (share || y>=109 && y<132) {
                chat=new PeopleChat(selected);
                if (share) chat.share();
                revision++;
                return;
            }
        }
        if (r==null) return;
        if (self(r)) {
            if (x>=277&&x<372&&y>=61&&y<77&&pending==0){statistics=new StatisticsPanel();request(People.Action.STATS_VIEW,selected);revision++;}
            else if (y>=83 && y<103) {
                boolean goal=r.presence().status()==People.Status.LOOKING;
                if (!goal || x<204) request(People.Action.STATUS,selected);
                else if (x>=208) request(People.Action.GOAL,selected);
            } else if (y>=107 && y<199 && (y-107)%23<21) {
                request(switch ((y-107)/23) {
                    case 0 -> People.Action.BALANCE;
                    case 1 -> People.Action.COORDINATES;
                    case 2 -> People.Action.MESSAGES;
                    default -> People.Action.INVITES;
                },selected);
            } else if (y>=200 && y<222) {
                if (x>=191) {
                    money=new MoneyPanel(null,false);
                    request(People.Action.MONEY_VIEW,selected);
                } else {
                    blocks=true;
                    blockScroll=0;
                }
                revision++;
            }
        } else if (y>=83 && y<103) {
            boolean incoming=r.received() && !r.sent();
            if (x>=241) request(blocked(selected)?People.Action.UNBLOCK:People.Action.BLOCK,selected);
            else if (incoming && x>=121 && x<237) request(People.Action.DECLINE,selected);
            else if (x<(incoming?117:237) && (!blocked(selected) || r.sent()))
                request(r.sent()?People.Action.REMOVE:People.Action.REQUEST,selected);
        }
    }

    private void refilter() { source=-1; scroll=0; revision++; }
    private void back() {
        if (statistics!=null) {statistics=null;revision++;}
        else if (money!=null) {
            if (!money.back()) money=null;
            revision++;
        } else if (sos!=null) {
            if (!sos.back()) sos=null;
            revision++;
        } else if (chat!=null) {
            if (!chat.back()) {
                chat=null;
                if (inbox) selected=null;
                revision++;
            }
        } else if (inbox) { inbox=false; revision++; }
        else if (blocks) { blocks=false; revision++; }
        else if (selected==null) toggle();
        else select(null);
    }
    void scroll(double delta) {
        int step=delta>0?1:-1;
        if (statistics!=null) statistics.scroll(step);
        else if (money!=null) money.scroll(step);
        else if (sos!=null) sos.scroll(step);
        else if (chat!=null) chat.scroll(step);
        else if (inbox) inboxScroll=Math.max(0,inboxScroll-step);
        else if (blocks) blockScroll=Math.max(0,blockScroll-step);
        else if (selected==null) scroll=Math.max(0,scroll-step);

        revision++;
    }
    boolean key(int key) {
        if (key==GLFW.GLFW_KEY_ESCAPE) back();
        else if (key==GLFW.GLFW_KEY_TAB) return false;
        else if (money!=null) { if (pending==0) money.key(key); }
        else if (sos!=null) sos.key(key);
        else if (chat!=null) chat.key(this,key);
        else if (key==GLFW.GLFW_KEY_BACKSPACE && selected==null && !inbox && !query.isEmpty()) {
            query=query.substring(0,query.offsetByCodePoints(query.length(),-1));
            refilter();
        } else return false;
        return true;
    }
    void type(char c) {
        if (!net.minecraft.SharedConstants.isAllowedChatCharacter(c)) return;
        if (money!=null) { if (pending==0) money.type(c); }
        else if (sos!=null) sos.type(c);
        else if (chat!=null) chat.type(c);
        else if (selected==null && !inbox && query.length()<32) {
            query+=c;
            refilter();
        }
    }
}
