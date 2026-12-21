package com.makar.utopia.client;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.People;
import com.makar.utopia.shop.PinInvites.Offer;
import com.makar.utopia.shop.client.ShopClient;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;

import java.util.*;

/** Main-thread state for one connection, independent of tablet subscriptions. */
final class PeopleMail {
    private static ChatHistory log;
    private static UUID owner;
    private static Connection connection;
    private record Draft(String name,String text) {}
    private static final Map<UUID,Draft> drafts=new LinkedHashMap<>();
    private static final Map<UUID,Draft> sent=new HashMap<>();
    private static final Map<UUID,Offer> offers=new LinkedHashMap<>();
    private static final Set<UUID> unseen=new HashSet<>();
    private static final Map<UUID,Integer> counts=new HashMap<>();
    private static long nextNotice;
    private static int total;
    private PeopleMail() {}

    static void login(LocalPlayer player) {
        clear();
        var mc=Minecraft.getInstance();
        var profile=player.connection.getLocalGameProfile();
        owner=player.getUUID();
        connection=player.connection.getConnection();
        var server=mc.getCurrentServer();
        String address=mc.isLocalServer()?ShopClient.LocalWorld.scope()
                :server==null || server.ip.isBlank()?null:"remote:"+server.ip.strip().toLowerCase(Locale.ROOT);
        String scope=null;
        if (address!=null && owner.equals(profile.getId()) && profile.getName().equals(player.getGameProfile().getName())
                && mc.getUser().getProfileId()!=null)
            scope=address+"\0"+owner+"\0"+profile.getName()+"\0"+mc.getUser().getProfileId();
        log=new ChatHistory(mc.gameDirectory.toPath().resolve("config/utopia/messages"),scope);
        recount();
    }

    static void flush(boolean closing) { if (log!=null) log.flush(Util.getMillis(),closing); }
    static void clear() {
        flush(true);
        log=null;
        owner=null;
        connection=null;
        drafts.clear();
        sent.clear();
        offers.clear();
        unseen.clear();
        counts.clear();
        total=0;
        nextNotice=0;
    }
    private static boolean current(Connection source) {
        var mc=Minecraft.getInstance();
        return source==connection && log!=null && mc.player!=null && owner.equals(mc.player.getUUID())
                && mc.getConnection()!=null && source==mc.getConnection().getConnection();
    }
    static String draft(UUID id) {
        var saved=drafts.get(id);
        return saved==null?"":saved.text;
    }
    static void draft(UUID id,String value) {
        drafts.remove(id);
        sent.remove(id);
        if (!value.isEmpty()) {
            if (drafts.size()>=ChatHistory.CONTACTS) {
                var oldest=drafts.keySet().iterator().next();
                drafts.remove(oldest);
                sent.remove(oldest);
            }
            drafts.put(id,new Draft(PeoplePanel.peerName(id),value));
        }
    }
    static void submitting(UUID id) {
        // The echo can arrive after the player changes conversation or closes the tablet.
        if (drafts.containsKey(id)) sent.put(id,drafts.get(id));
    }

    static void receive(People.Message message,Connection source) {
        if (!current(source)) return;
        boolean mine=owner.equals(message.from());
        if (mine==owner.equals(message.to())) return;
        UUID peer=mine?message.to():message.from();
        var entry=new ChatHistory.Entry(peer,message.name(),message.id(),message.time(),mine,!mine,message.text());
        if (!log.add(entry)) return;
        if (mine && sent.containsKey(peer) && sent.get(peer)==drafts.get(peer)
                && draft(peer).strip().equals(message.text())) draft(peer,"");
        recount();
        if (!mine && message.notifyRecipient()) alert("notification",message.name());
    }

    static void offer(Offer offer,Connection source) {
        if (!current(source) || !owner.equals(offer.to()) || offers.size()>=16
                || offers.putIfAbsent(offer.token(),offer)!=null) return;
        unseen.add(offer.token());
        recount();
        if (offer.notifyRecipient()) alert("pin_notice",offer.name());
    }
    static void remove(UUID token,UUID to,Connection source) {
        if (!current(source) || !owner.equals(to) || offers.remove(token)==null) return;
        unseen.remove(token);
        recount();
    }
    private static void alert(String key,String name) {
        long now=Util.getMillis();
        if (now<nextNotice) return;
        nextNotice=now+1200;
        var player=Minecraft.getInstance().player;
        player.displayClientMessage(Component.translatable("people.utopia."+key,name),true);
        player.playSound(Utopia.BEEP.get(),0.24f,1);
    }
    static List<Offer> cards(UUID peer) {
        return offers.values().stream().filter(card->card.from().equals(peer)).toList();
    }
    static void read(UUID peer) {
        if (log==null || unread(peer)==0) return;
        log.read(peer);
        for (var card:cards(peer)) unseen.remove(card.token());
        recount();
    }
    private static void recount() {
        counts.clear();
        total=0;
        for (var id:log.peers()) {
            int n=(int)log.entries(id).stream().filter(ChatHistory.Entry::unread).count();
            if (n>0) counts.put(id,n);
            total+=n;
        }
        for (var token:unseen) {
            counts.merge(offers.get(token).from(),1,Integer::sum);
            total++;
        }
        PeoplePanel.mailChanged();
    }
    static int unread(UUID peer) { return counts.getOrDefault(peer,0); }
    static int total() { return total; }
    static boolean temporary() { return log==null || log.temporary(); }
    static Collection<ChatHistory.Entry> messages(UUID id) { return log==null?List.of():log.entries(id); }
    static String name(UUID id) {
        for (var card:offers.values()) if (card.from().equals(id)) return card.name();
        if (drafts.containsKey(id)) return drafts.get(id).name;
        return log==null?"":log.name(id);
    }
    static List<UUID> peers() {
        var ids=new LinkedHashSet<UUID>();
        for (var card:offers.values()) ids.add(card.from());
        if (log!=null) {
            var recent=new ArrayList<>(log.peers());
            Collections.reverse(recent);
            ids.addAll(recent);
        }
        ids.addAll(drafts.keySet());
        return ids.stream().sorted(Comparator.comparing(id->unread(id)==0)).toList();
    }
}
