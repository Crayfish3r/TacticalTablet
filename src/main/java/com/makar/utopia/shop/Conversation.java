package com.makar.utopia.shop;

import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** One authorized conversation per open shop. A reload only affects new sessions. */
public final class Conversation {
    public record Answer(String label, String lock, boolean document) {}
    public record Page(UUID session, int revision, String name, String role, String text,
                       List<Answer> answers, boolean root) {}
    public record Selection(int menu, UUID session, int revision, int answer) {}
    public record Reading(UUID session, String id, StoryBook.Document document) {}

    private final StoryBook book = StoryService.current();
    private final Shop.Station station;
    private final StoryBook.Speaker speaker;
    private final ArrayDeque<String> history = new ArrayDeque<>();
    private String key = "start";
    private int revision;
    private int lastTick = -1;

    Conversation(Shop.Station station) {
        this.station = station;
        speaker = book.speakers().get(station.name());
    }

    private StoryBook.Context context(ServerPlayer p) {
        var data = PlayerWallet.journal(p);
        var active = data.getCompound("active");
        int chapter = 0;
        String event = "";
        for (var job : Contracts.book.jobs()) {
            if (!job.story()) continue;
            if (data.contains("done_" + job.id())) chapter = Math.max(chapter, job.chapter());
            if (active.contains(job.id())) event = job.id() + "." + active.getCompound(job.id()).getInt("step");
        }
        int rep = Contracts.reputation(p,station);
        return new StoryBook.Context(event,data.getString("origin"),rep >= 250,p.serverLevel().isNight(),chapter,rep);
    }

    void show(ServerPlayer p, UUID session) {
        var state = context(p);
        var node = speaker.nodes().get(key);
        var replies = node.choices().stream()
                .map(c -> new Answer(c.label(),c.lock(state),c.to().startsWith("@"))).toList();
        boolean root = key.equals("start");
        ShopNetwork.sendStory(p,new Page(session,++revision,speaker.name(),speaker.role(),
                root ? speaker.greeting(state) : node.text(), replies,root));
    }

    void choose(ServerPlayer p, ShopMenu menu, Selection request) {
        if (p.containerMenu != menu || !menu.stillValid(p) || request.menu != menu.containerId
                || !menu.session().equals(request.session) || request.revision != revision || lastTick == p.tickCount) return;
        lastTick = p.tickCount;
        int n = request.answer;
        if (n == -1) {
            key = history.isEmpty() ? "start" : history.pop();
        } else {
            var options = speaker.nodes().get(key).choices();
            if (n < 0 || n >= options.size()) return;
            var option = options.get(n);
            var state = context(p);
            if (!option.lock(state).isEmpty()) return;
            if (option.to().startsWith("@")) {
                String id = option.to().substring(1);
                ShopNetwork.sendStory(p,new Reading(menu.session(),id,book.documents().get(id)));
                return;
            }
            if (option.remember() != null && state.origin().isEmpty()) {
                var journal = PlayerWallet.journal(p).copy();
                journal.putString("origin",option.remember());
                if (!PlayerWallet.commit(p,Map.of(),PlayerWallet.balance(p),journal)) {
                    p.sendSystemMessage(net.minecraft.network.chat.Component.translatable(ShopMenu.Result.SAVE_FAILED.key()));
                    return;
                }
            }
            if (option.to().equals("start")) history.clear();
            else {
                if (history.size() >= 32) history.removeLast();
                history.push(key);
            }
            key = option.to();
        }
        show(p,menu.session());
    }
}
