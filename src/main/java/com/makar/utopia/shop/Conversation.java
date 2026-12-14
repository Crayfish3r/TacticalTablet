package com.makar.utopia.shop;

import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Server-generated answers are bound to the displayed revision and checked again before commit. */
public final class Conversation {
    public enum View { STAY, BUY, SELL, TALK }
    public record Answer(String label, String lock, boolean document) {}
    public record Page(UUID session, int revision, String name, String role, String text,
                       List<Answer> answers, boolean root, View view) {}
    public record Selection(int menu, UUID session, int revision, int answer) {}
    public record Reading(UUID session, String id, StoryBook.Document document) {}

    private final StoryBook book = StoryService.current();
    private final Shop.Station station;
    private final StoryBook.Speaker speaker;
    private final List<String> papers=book.documents().keySet().stream().sorted().toList();
    private int archive=-1;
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

    void resume() { archive=-1; next=View.TALK; prefix="Вот так тут и зарабатывают. Принёс, продал, снова вышел."; }

    void show(ServerPlayer p,UUID session) {
        var scene=Delivery.options(PlayerWallet.journal(p),station);
        var answers=new ArrayList<Answer>();
        String speech;
        if (archive<0) {
            offered=scene.options();
            for (var option:offered) answers.add(new Answer(option.label(),"",false));
            speech=prefix.isEmpty()?scene.text():prefix+"\n"+scene.text();
            prefix="";
        } else {
            speech="Архив Лесецка • "+(archive/4+1)+" / "+((papers.size()+3)/4)+"\nКопии из старых дел. Для работы читать их не требуется.";
            for (int i=archive;i<Math.min(archive+4,papers.size());i++)
                answers.add(new Answer(book.documents().get(papers.get(i)).title(),"",true));
            if (archive+4<papers.size()) answers.add(new Answer("Дальше","",false));
        }
        ShopNetwork.sendStory(p,new Page(session,++revision,speaker.name(),speaker.role(),speech,
                List.copyOf(answers),archive<0,next));
        next=View.STAY;
    }

    void choose(ServerPlayer p,ShopMenu menu,Selection request) {
        if (p.containerMenu!=menu || !menu.stillValid(p) || request.menu!=menu.containerId
                || !menu.session().equals(request.session) || request.revision!=revision || lastTick==p.tickCount) return;
        lastTick=p.tickCount;
        int n=request.answer;
        if (n==-2) {
            archive=-1;
            greet(p);
        } else if (n==-1) {
            archive=archive<=0?-1:archive-4;
        } else if (n<0) return;
        else if (archive>=0) {
            if (n==4 && archive+4<papers.size()) archive+=4;
            else if (n<4 && archive+n<papers.size()) {
                String id=papers.get(archive+n);
                ShopNetwork.sendStory(p,new Reading(menu.session(),id,book.documents().get(id)));
                return;
            } else return;
        } else {
            if (n>=offered.size() || !offered.equals(Delivery.options(PlayerWallet.journal(p),station).options())) return;
            String id=offered.get(n).id();
            if (id.equals("archive")) archive=0;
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
