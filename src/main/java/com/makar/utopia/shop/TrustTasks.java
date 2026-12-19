package com.makar.utopia.shop;

import com.makar.utopia.inventory.InventoryPlan;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;

import static com.makar.utopia.shop.ContractNetwork.*;
import static com.makar.utopia.shop.TrustStory.*;

final class TrustTasks {
    private static String name(String station) {
        return switch(station) { case "HILL" -> "Бодян"; case "MEDICAL" -> "Док"; default -> "Спектр"; };
    }

    static String notice(State state) {
        var e=state.episode();
        return "Репутация • "+e.title()+" • "+(state.phase()==Phase.OFFER?"Есть дело":"Поговори лично")
                +" • "+name(state.phase()==Phase.OFFER?e.from():e.to());
    }

    static boolean trackable(CompoundTag journal,String id) {
        var state=state(journal);
        return state.running() && state.episode().id().equals(id);
    }

    static ContractBook.Point location(Episode e) {
        var configured=Contracts.location(e.target());
        if (configured!=null) return configured;
        return switch(e.target()) {
            case "check2" -> new ContractBook.Point(30,-222,12);
            case "cache" -> new ContractBook.Point(-5,-326,7);
            case "PORT" -> new ContractBook.Point(95,149,18);
            case "TISHINA" -> new ContractBook.Point(43,-252,22);
            default -> Contracts.location(e.from());
        };
    }

    static void cards(CompoundTag journal,List<Card> out) {
        var data=journal.getCompound(KEY);
        var state=state(journal);
        for (var e:ALL) {
            var done=data.getBoolean(e.id());
            if (!done && (state.phase()==Phase.WAITING || !e.equals(state.episode())
                    || state.phase()==Phase.OFFER && !NewPlayerExperience.canStart(journal))) continue;
            var status=done?Status.DONE:switch(state.phase()) {
                case READY -> Status.READY;
                case ACTIVE -> Status.ACTIVE;
                default -> Status.OFFER;
            };
            var owner=done || status==Status.READY?e.to():e.from();
            var point=status==Status.ACTIVE?location(e):Contracts.location(owner);
            String summary=switch(status) {
                case DONE -> e.id().equals("trust_letter") && data.getBoolean("privateLetter")?PRIVATE:e.reply();
                case READY -> "Поговори лично. Документ можно посмотреть в разговоре.";
                default -> e.intro();
            };
            var steps=List.of(e.task(),"Личная встреча • "+name(e.to()));
            String reward="+"+e.rep()+" реп. • "+name(e.to());
            if (status==Status.OFFER) reward+=" • "+e.minutes()+" мин";
            out.add(new Card(e.id(),ContractBook.TRADERS.indexOf(owner),e.title(),summary,0,status,
                    done?2:status==Status.READY?1:0,steps,reward,status==Status.ACTIVE || status==Status.READY?data.getLong(UNTIL):0,
                    !done && e.id().equals(journal.getString("track")),point.x(),point.z(),point.radius()));
        }
    }

    static final String PRIVATE="Спасибо, что не стал расспрашивать. Я лет десять искал, кому верить. А теперь знаю, кому могу доверить ответ.";
    static Delivery.Scene scene(State state) {
        var e=state.episode();
        var cancel=new Delivery.Option("cancel_trust","[Отказ] Прервать поручение (−2 реп.)");
        if (state.phase()==Phase.OFFER) return new Delivery.Scene(e.intro()+"\n\n"+e.task()+". Награда — +"+e.rep()+" реп. • "+name(e.to()),
                List.of(new Delivery.Option("accept","[Взять] Договорились.")));
        if (state.phase()==Phase.ACTIVE) return new Delivery.Scene(e.task()+". Срок — "+e.minutes()+" мин.",List.of(cancel));
        var answers=new ArrayList<Delivery.Option>();
        answers.add(new Delivery.Option("finish",e.answer()));
        if (e.id().equals("trust_letter")) answers.add(new Delivery.Option("private","Я подожду за дверью. Это семейное."));
        answers.add(new Delivery.Option("read","Посмотреть документ"));
        answers.add(cancel);
        return new Delivery.Scene(e.discovery(),answers);
    }

    static boolean choose(ServerPlayer p,String id,String station,String action) {
        var journal=PlayerWallet.journal(p).copy();
        var current=state(journal);
        if (action.equals("cancel_trust")) {
            if (!current.running() || !current.at(station) || !current.episode().id().equals(id)
                    || expired(journal,System.currentTimeMillis())) return false;
            var episode=current.episode();
            restart(journal,episode);
            return Contracts.save(p,journal,new InventoryPlan(p.getInventory()),PlayerWallet.balance(p),"Поручение отменено"
                    +Contracts.penalty(journal,Shop.Station.valueOf(episode.from()),Contracts.CANCEL_REPUTATION));
        }
        boolean accepted=action.equals("accept");
        if (accepted && !NewPlayerExperience.canStart(journal)) {
            NewPlayerExperience.hint(p,NewPlayerExperience.LOCKED); return false;
        }
        boolean ok=switch(action) {
            case "accept" -> accept(journal,id,station);
            case "private","finish" -> finish(journal,id,station,action.equals("private"));
            default -> false;
        };
        if (!ok) return false;
        var e=current.episode();
        return Contracts.save(p,journal,new InventoryPlan(p.getInventory()),PlayerWallet.balance(p),
                "Репутация • "+e.title()+(accepted?" • принято":" • +"+e.rep()+" • "+name(e.to())));
    }
    private TrustTasks() {}
}
