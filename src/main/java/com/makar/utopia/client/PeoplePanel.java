package com.makar.utopia.client;

import com.makar.utopia.shop.People;
import com.makar.utopia.shop.Shop;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import java.util.*;

public final class PeoplePanel {
    private static List<People.Row> rows=List.of();
    private static final Map<UUID,People.Row> roster=new LinkedHashMap<>();
    private static UUID stream;
    private static long sequence,retryAt;
    private static boolean waiting;
    private static final Map<UUID,Deque<People.Message>> chats=new LinkedHashMap<>();
    private static final Set<UUID> unread=new HashSet<>();
    private static long revision;
    private static final int PAPER=0xffe6f4f3, MUTED=0xff9cb9bd, MINT=0xff79e6bf;
    private UUID selected;
    private int scroll,history;
    private String draft="";
    boolean shown;

    static List<People.Row> rows() { return rows; }
    static long revision() { return revision; }

    static int loads;
    public static void update(List<People.Row> list,int carried) {
        if (loads!=carried) { loads=carried; revision++; }
        if (!rows.equals(list)) { rows=list; revision++; }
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

    static void retryRoster() {
        if (stream!=null && waiting && net.minecraft.Util.getMillis()>=retryAt)
            openRoster();
    }

    private static void resync() {
        if (waiting) return;
        // Never keep showing old coordinates after a missing revocation or dimension change.
        roster.clear();
        update(List.of(),0);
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
        sequence=packet.revision();
        waiting=false;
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
        stream=null;
        sequence=0;
        waiting=false;
        roster.clear();
        update(List.of(),0);
    }
    static void clear() { closeRoster(); chats.clear(); unread.clear(); revision++; }

    public static void receive(People.Message message) {
        var mc=Minecraft.getInstance();
        if (mc.player==null) return;
        boolean mine=mc.player.getUUID().equals(message.from());
        UUID peer=mine?message.to():message.from();
        if (!chats.containsKey(peer) && chats.size()>=128) {
            UUID first=chats.keySet().iterator().next();
            chats.remove(first);
            unread.remove(first);
        }
        var messages=chats.computeIfAbsent(peer,k->new ArrayDeque<>());
        if (messages.size()>=60) messages.removeFirst();
        messages.addLast(message);
        if (!mine) {
            unread.add(peer);
            mc.player.displayClientMessage(Component.literal("Личное сообщение • "+message.name()+" • Tab → Игроки"),true);
        }
        revision++;
    }

    private People.Row profile() {
        for (var r:rows) if (r.id().equals(selected)) return r;
        return null;
    }
    private static boolean self(People.Row r) { return r.id().equals(Minecraft.getInstance().player.getUUID()); }
    private static void label(GuiGraphics g,String text,int x,int y,int color) {
        g.drawString(Minecraft.getInstance().font,text,x,y,color,false);
    }
    private void select(UUID id) {
        selected=id;
        history=0;
        draft="";
        revision++;
    }
    void toggle() { shown=!shown; select(null); }

    void render(GuiGraphics g,int h) {
        g.fill(0,0,384,h,0xff0d191e);
        g.fill(0,0,384,22,0xff21373f);
        label(g,selected==null?"ИГРОКИ  /  "+rows.size()+" в сети":"<  Все игроки",9,7,MINT);
        label(g,"Карта  >",327,7,PAPER);
        if (selected==null) {
            label(g,"Игрок",10,29,MUTED);
            label(g,"Квесты",150,29,MUTED);
            label(g,"Баланс",212,29,MUTED);
            label(g,"Пинг",319,29,MUTED);
            int visible=(h-43)/18;
            scroll=Math.min(scroll,Math.max(0,rows.size()-visible));
            for (int i=0;i<visible && scroll+i<rows.size();i++) {
                var r=rows.get(scroll+i);
                int y=42+i*18;
                g.fill(5,y,379,y+17,i%2==0?0xff172c33:0xff12242b);
                String badge=unread.contains(r.id())?"• ":r.received()&&!r.sent()?"+ ":"";
                label(g,badge+r.name()+(self(r)?" (вы)":""),10,y+4,r.received()?MINT:PAPER);
                label(g,""+r.completed(),157,y+4,PAPER);
                label(g,Shop.dollars(r.cents()),212,y+4,PAPER);
                label(g,r.ping()+" мс",319,y+4,MUTED);
            }
            return;
        }
        var r=profile();
        if (r==null) { label(g,"Игрок вышел из сети",10,35,MUTED); return; }
        unread.remove(selected);
        label(g,r.name(),10,30,MINT);
        label(g,"Квесты "+r.completed()+"    "+Shop.dollars(r.cents())+"    "+r.ping()+" мс",10,44,MUTED);
        if (self(r)) { label(g,"Ваш профиль",10,73,PAPER); return; }
        g.fill(219,25,379,53,0xff26474a);
        label(g,r.sent()?(r.received()?"Удалить из друзей":"Отменить заявку"):
                r.received()?"Принять заявку":"Добавить в друзья",228,35,MINT);
        var font=Minecraft.getInstance().font;
        var lines=new ArrayList<net.minecraft.util.FormattedCharSequence>();
        for (var msg:chats.getOrDefault(selected,new ArrayDeque<>()))
            lines.addAll(font.split(Component.literal(msg.name()+" > "+msg.text()),360));
        int max=(h-92)/11;
        history=Math.min(history,Math.max(0,lines.size()-max));
        int end=lines.size()-history;
        for (int i=Math.max(0,end-max),y=64;i<end;i++,y+=11)
            g.drawString(font,lines.get(i),10,y,PAPER,false);
        g.fill(5,h-25,305,h-4,0xff213740);
        g.fill(307,h-25,379,h-4,0xff276459);
        label(g,draft.isEmpty()?"Личное сообщение…":font.plainSubstrByWidth(draft,280,true)+"_",10,h-18,draft.isEmpty()?MUTED:PAPER);
        label(g,"Отправить",314,h-18,PAPER);
    }

    void click(int x,int y,int h) {
        if (y<22) {
            if (x>=300) toggle();
            else select(null);
            return;
        }
        if (selected==null) {
            int index=scroll+(y-42)/18;
            if (y>=42 && index<rows.size() && index-scroll<(h-43)/18) select(rows.get(index).id());
            return;
        }
        var r=profile();
        if (r==null || self(r)) return;
        if (x>=219 && y>=25 && y<=53)
            People.send(r.sent()?People.Action.REMOVE:People.Action.REQUEST,selected,"");
        if (x>=307 && y>=h-25) submit();
    }

    private void submit() {
        if (draft.isBlank() || profile()==null || self(profile())) return;
        People.send(People.Action.MESSAGE,selected,draft);
        draft="";
        history=0;
        revision++;
    }

    void scroll(double delta) {
        int step=delta>0?1:-1;
        if (selected==null) scroll=Math.max(0,scroll-step);
        else history=Math.max(0,history+step*3);
        revision++;
    }
    boolean key(int key) {
        if (key==GLFW.GLFW_KEY_ESCAPE) {
            if (selected==null) toggle(); else select(null);
        } else if (key==GLFW.GLFW_KEY_ENTER || key==GLFW.GLFW_KEY_KP_ENTER) submit();
        else if (key==GLFW.GLFW_KEY_BACKSPACE && !draft.isEmpty()) {
            draft=draft.substring(0,draft.offsetByCodePoints(draft.length(),-1));
            revision++;
        } else return false;
        return true;
    }
    void type(char c) {
        if (selected!=null && draft.length()<180 && net.minecraft.SharedConstants.isAllowedChatCharacter(c)) {
            draft+=c;
            revision++;
        }
    }
}
