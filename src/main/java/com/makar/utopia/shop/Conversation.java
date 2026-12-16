package com.makar.utopia.shop;

import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Server-generated answers are bound to the displayed revision and checked again before commit. */
public final class Conversation {
    public enum View { STAY, BUY, SELL, TALK, RADIO }
    public record Answer(String label,String lock,boolean document,QuestType type) {
        public Answer(String label,String lock,boolean document) { this(label,lock,document,null); }
    }
    public record Page(UUID session, int revision, String name, String role, String text,
                       List<Answer> answers, boolean root, View view) {}
    public record Selection(int menu, UUID session, int revision, int answer) {}
    public record Reading(UUID session, String id, StoryBook.Document document) {}

    private final StoryBook book = StoryService.current();
    private final Shop.Station station;
    private final StoryBook.Speaker speaker;
    private TrustStory.State topic;
    private int revision;
    private int lastTick=-1;
    private String prefix="";
    private List<Delivery.Option> offered=List.of();
    private View next=View.STAY;

    Conversation(Shop.Station station) {
        this.station=station;
        speaker=book.speakers().get(station.name());
    }

    void greet(ServerPlayer p) { prefix=Delivery.reaction(p,station); }

    void report(ServerPlayer player,UUID session,String reply) {
        topic=null;
        offered=List.of();
        ShopNetwork.sendStory(player,new Page(session,++revision,speaker.name(),speaker.role(),reply,
                List.of(),true,View.TALK));
    }

    void resume() { topic=null; next=View.TALK; prefix="Вот так тут и зарабатывают. Принёс, продал, снова вышел."; }

    private Delivery.Scene current(ServerPlayer p) {
        var journal=PlayerWallet.journal(p);
        if (station==Shop.Station.HILL) {
            var special=Pressure.scene(Pressure.run(journal));
            if (special!=null) { topic=null; return special; }
        }
        var story=TrustStory.state(journal);
        if (topic!=null && topic.equals(story) && story.at(station.name())) return TrustTasks.scene(story);
        topic=null;
        var dialogue=Delivery.options(journal,station);
        if (!story.at(station.name())) return dialogue;
        var options=new ArrayList<>(dialogue.options());
        var e=story.episode();
        options.add(new Delivery.Option(e.id(),switch(story.phase()) {
            case OFFER -> "Есть личное дело? • "+e.title();
            case READY -> "[Отчитаться] "+e.title();
            default -> "Напомни про «"+e.title()+"»";
        }));
        return new Delivery.Scene(dialogue.text(),options);
    }

    void show(ServerPlayer p,UUID session) {
        var scene=current(p);
        var answers=new ArrayList<Answer>();
        offered=scene.options();
        boolean special=offered.size()==1 && offered.get(0).id().startsWith("pressure_");
        if (special) { prefix=""; next=View.TALK; }
        for (var option:offered) {
            var type=topic!=null || TrustStory.belongs(option.id())?QuestType.TRUST:QuestType.TRAINING;
            answers.add(new Answer(option.label(),"",option.id().equals("read"),special?QuestType.RARE:type));
        }
        String speech=prefix.isEmpty()?scene.text():prefix+"\n"+scene.text();
        if (prefix.equals(Pressure.REPLY)) speech=prefix;
        prefix="";
        ShopNetwork.sendStory(p,new Page(session,++revision,speaker.name(),speaker.role(),speech,
                List.copyOf(answers),topic==null,next));
        next=View.STAY;
    }

    void choose(ServerPlayer p,ShopMenu menu,Selection request) {
        if (p.containerMenu!=menu || !menu.stillValid(p) || request.menu!=menu.containerId
                || !menu.session().equals(request.session) || request.revision!=revision || lastTick==p.tickCount) return;
        lastTick=p.tickCount;
        int n=request.answer;
        if (n==-3) {
            var story=TrustStory.state(PlayerWallet.journal(p));
            if (!story.at(station.name())) return;
            topic=story;
        } else if (n==-2) {
            topic=null;
            greet(p);
        } else if (n==-1) {
            topic=null;
        } else if (n<0) return;
        else {
            if (n>=offered.size() || !offered.equals(current(p).options())) return;
            String id=offered.get(n).id();
            if (id.startsWith("pressure_")) {
                prefix=id.equals("pressure_yes")?Pressure.REPLY:"";
                Contracts.answerPressure(p,id);
                return;
            }
            if (TrustStory.belongs(id)) topic=TrustStory.state(PlayerWallet.journal(p));
            else if (topic!=null) {
                var e=topic.episode();
                if (id.equals("read")) {
                    ShopNetwork.sendStory(p,new Reading(menu.session(),e.paper(),book.documents().get(e.paper())));
                    return;
                }
                prefix=switch(id) {
                    case "accept" -> "Договорились. Оставил метку в планшете.";
                    case "private" -> TrustTasks.PRIVATE;
                    case "cancel_trust" -> "";
                    default -> e.reply();
                };
                if (!TrustTasks.choose(p,e.id(),station.name(),id)) prefix="";
                return;
            }
            else if (id.equals("sell")) next=View.SELL;
            else {
                next=id.equals("start")?View.BUY:View.STAY;
                prefix=switch(id) {
                    case "pair" -> "Два бандажа. При кровотечении удерживай ПКМ. За работой к Богдану.";
                    case "ask_med" -> "Чаще из Порта. Держи пару бандажей. При кровотечении удерживай ПКМ. Богдан ждёт.";
                    case "past" -> "С эвакуации. Тогда я нашёл проход для двенадцати человек, а платить пришлось больнице.";
                    case "give_HILL" -> "Вот теперь есть чем торговать. Забери пару банок. В продаже появились наборы консервов.";
                    case "give_MEDICAL" -> "Спасибо. С Богданом я поговорю сам. Для тебя есть большие упаковки бандажей.";
                    case "give_MARKET" -> "С тобой приятно работать. Монтировки теперь можешь брать у меня.";
                    case "keep" -> "Тоже дело. За ходку заплатил. Завтра сам решай, что выгоднее.";
                    case "prepare" -> "Док за стеной. Загляни к нему до рынка, если хочешь.";
                    case "help" -> "Держи. За это ты мне ничего не должен.";
                    case "locate" -> "Отметил бочку. Внутри еда и лекарства.";
                    case "direct" -> "Если вытащишь, привози ко мне.";
                    default -> "";
                };
                // A successful save refreshes the menu, including this page.
                if (!Delivery.choose(p,station,id)) { prefix=""; next=View.STAY; }
                return;
            }
        }
        show(p,menu.session());
    }
}
