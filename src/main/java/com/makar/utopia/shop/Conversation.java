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
    private boolean ambulance;
    private UUID hillReport;
    private UUID supplyReport;
    private int revision;
    private int lastTick=-1;
    private String prefix="";
    private List<Delivery.Option> offered=List.of();
    private View next=View.STAY;
    // Presentation only. Advancing these pages cannot award a second payout.
    record Line(String speech,String answer) {
        Line {
            if (speech.length()>600 || answer.length()>64) throw new IllegalArgumentException("Dialogue line too long");
        }
    }
    private List<Line> ending=List.of();

    Conversation(Shop.Station station) {
        this.station=station;
        speaker=book.speakers().get(station.name());
    }

    void greet(ServerPlayer p) { prefix=Delivery.reaction(p,station); }

    void report(ServerPlayer player,UUID session,String reply) {
        hillReport=null; supplyReport=null;
        ambulance=false;
        ending=List.of();
        topic=null;
        offered=List.of();
        ShopNetwork.sendStory(player,new Page(session,++revision,speaker.name(),speaker.role(),reply,
                List.of(),true,View.TALK));
    }

    void resume() { hillReport=null; supplyReport=null; ending=List.of(); topic=null; next=View.TALK; prefix="Вот так тут и зарабатывают. Принёс, продал, снова вышел."; }

    private Delivery.Scene current(ServerPlayer p) {
        if (supplyReport!=null) {
            if (station==Shop.Station.HILL && SupplyContracts.reportReady(p,supplyReport)) return SupplyContracts.reportScene(p);
            supplyReport=null;
        }
        if (hillReport!=null) {
            if (station==Shop.Station.HILL && HillContracts.reportReady(p,hillReport)) return HillContracts.reportScene();
            hillReport=null;
        }
        var journal=PlayerWallet.journal(p);
        var option=station==Shop.Station.MEDICAL?AmbulanceQuest.option(p,journal):null;
        if (ambulance && option!=null) return AmbulanceQuest.scene(option);
        ambulance=false;
        if (station==Shop.Station.HILL) {
            var special=Pressure.scene(Pressure.run(journal));
            if (special!=null) { topic=null; return special; }
        }
        var story=TrustStory.state(journal);
        boolean trustAllowed=story.phase()!=TrustStory.Phase.OFFER || NewPlayerExperience.canStart(journal);
        if (trustAllowed && topic!=null && topic.equals(story) && story.at(station.name())) return TrustTasks.scene(story);
        topic=null;
        var dialogue=Delivery.options(p,journal,station);
        if (StoryRework.active(journal) && dialogue.options().size()>=4) return dialogue;
        if ((!trustAllowed || !story.at(station.name())) && option==null) return dialogue;
        var options=new ArrayList<>(dialogue.options());
        if (option!=null) options.add(option);
        if (!trustAllowed || !story.at(station.name())) return new Delivery.Scene(dialogue.text(),options);
        var e=story.episode();
        options.add(new Delivery.Option(e.id(),switch(story.phase()) {
            case OFFER -> "Есть личное дело? • "+e.title();
            case READY -> "[Отчитаться] "+e.title();
            default -> "Напомни про «"+e.title()+"»";
        }));
        return new Delivery.Scene(dialogue.text(),options);
    }

    void supplyReport(ServerPlayer player,UUID session,UUID attempt) {
        if (station!=Shop.Station.HILL || !SupplyContracts.reportReady(player,attempt)) return;
        supplyReport=attempt; hillReport=null; topic=null; ambulance=false; ending=List.of(); prefix=""; next=View.TALK;
        show(player,session);
    }

    void hillReport(ServerPlayer player,UUID session,UUID attempt) {
        supplyReport=null;
        if (station!=Shop.Station.HILL || !HillContracts.reportReady(player,attempt)) return;
        hillReport=attempt; topic=null; ambulance=false; ending=List.of(); prefix=""; next=View.TALK;
        show(player,session);
    }

    void ambulanceDelivery(ServerPlayer player,UUID session) {
        if (!AmbulanceQuest.returning(PlayerWallet.journal(player),System.currentTimeMillis())) return;
        topic=null;
        ending=List.of();
        ambulance=true;
        next=View.TALK;
        show(player,session);
    }

    void epilogue(ServerPlayer p,UUID session,List<Line> lines) {
        if (lines.isEmpty()) return;
        topic=null;
        offered=List.of();
        prefix="";
        next=View.STAY;
        ending=List.copyOf(lines);
        showEnding(p,session,View.TALK);
    }

    private void showEnding(ServerPlayer p,UUID session,View view) {
        var line=ending.get(0);
        ShopNetwork.sendStory(p,new Page(session,++revision,speaker.name(),speaker.role(),
                line.speech(),List.of(new Answer(line.answer(),"",false)),true,view));
    }

    void show(ServerPlayer p,UUID session) {
        if (!ending.isEmpty()) {
            showEnding(p,session,View.STAY);
            return;
        }
        var scene=current(p);
        var answers=new ArrayList<Answer>();
        offered=scene.options();
        boolean special=offered.size()==1 && offered.get(0).id().startsWith("pressure_");
        if (special) { prefix=""; next=View.TALK; }
        for (var option:offered) {
            var type=ambulance || option.id().equals(ContractBook.AMBULANCE) || option.id().equals(AmbulanceQuest.GIVE)
                    ?QuestType.HARD:topic!=null || TrustStory.belongs(option.id())?QuestType.TRUST:QuestType.TRAINING;
            answers.add(new Answer(option.label(),"",option.id().equals("read"),hillReport!=null?QuestType.EASY:special?QuestType.RARE:type));
        }
        String speech=prefix.isEmpty()?scene.text():prefix+"\n"+scene.text();
        if (prefix.equals(Pressure.REPLY)) speech=prefix;
        prefix="";
        ShopNetwork.sendStory(p,new Page(session,++revision,speaker.name(),speaker.role(),speech,
                List.copyOf(answers),topic==null && !ambulance,next));
        next=View.STAY;
    }

    void choose(ServerPlayer p,ShopMenu menu,Selection request) {
        if (p.containerMenu!=menu || !menu.stillValid(p) || request.menu!=menu.containerId
                || !menu.session().equals(request.session) || request.revision!=revision || lastTick==p.tickCount) return;
        lastTick=p.tickCount;
        int n=request.answer;
        // Existing menu/session/revision checks above also guard these replies.
        if (!ending.isEmpty()) {
            if (n==0) {
                ending=ending.subList(1,ending.size());
                if (ending.isEmpty()) p.closeContainer();
                else showEnding(p,menu.session(),View.TALK);
            } else if (n==-2) {
                showEnding(p,menu.session(),View.TALK);
            }
            return;
        }
        if (n<0) { ambulance=false; hillReport=null; supplyReport=null; }
        if (n==-3) {
            var journal=PlayerWallet.journal(p);
            var story=TrustStory.state(journal);
            if (!story.at(station.name()) || story.phase()==TrustStory.Phase.OFFER && !NewPlayerExperience.canStart(journal)) return;
            topic=story;
        } else if (n==-2) {
            topic=null;
            greet(p);
        } else if (n==-1) {
            topic=null;
        } else if (n<0) return;
        else {
            if (n>=offered.size() || !offered.equals(current(p).options())) { show(p,menu.session()); return; }
            String id=offered.get(n).id();
            if (id.startsWith("supply02_")) {
                UUID attempt=supplyReport; supplyReport=null;
                SupplyContracts.answer(p,menu,attempt,id); return;
            }
            if (id.startsWith("hill_first_")) {
                UUID attempt=hillReport; hillReport=null;
                HillContracts.answerReport(p,menu,attempt,id); return;
            }
            if (station==Shop.Station.MEDICAL && id.equals(ContractBook.AMBULANCE)) {
                ambulance=true;
                topic=null;
                show(p,menu.session());
                return;
            }
            if (station==Shop.Station.MEDICAL && (id.equals(AmbulanceQuest.GIVE)
                    || ambulance && (id.equals(AmbulanceQuest.ACCEPT) || id.equals(AmbulanceQuest.DECLINE)))) {
                AmbulanceQuest.choose(p,menu,id);
                return;
            }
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
                next=id.equals("start") || id.equals("story_port") || id.equals("story_tool")?View.BUY:View.STAY;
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
