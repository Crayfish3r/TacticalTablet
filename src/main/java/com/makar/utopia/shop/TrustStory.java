package com.makar.utopia.shop;

import net.minecraft.nbt.CompoundTag;

import java.util.List;

/** Personal, optional interludes. Only mutate a copy of the journal in the originating transaction. */
final class TrustStory {
    static final String KEY="Trust034";
    static final String UNTIL="until";
    enum Goal { OPEN, SEARCH, TRADE }
    enum Phase { WAITING, OFFER, ACTIVE, READY, DONE }
    record Episode(String id,String title,String from,String to,int gap,int rep,Goal goal,String target,
                   String task,String paper,String intro,String discovery,String answer,String reply) {
        int minutes() {
            if (!from.equals(to)) return 45;
            return goal==Goal.TRADE?15:30;
        }
    }
    record State(Episode episode,Phase phase) {
        boolean at(String trader) {
            return episode!=null && phase!=Phase.WAITING &&
                    (phase==Phase.READY?episode.to:episode.from).equals(trader);
        }
        boolean running() { return phase==Phase.ACTIVE || phase==Phase.READY; }
    }

    static final List<Episode> ALL=List.of(
        new Episode("trust_stamp","Сколотый зубец","HILL","HILL",3,35,Goal.OPEN,"PORT",
            "Вскрыть ящик в Порту и проверить клеймо","warehouse_invoice",
            "Смотри, на новой партии мой старый штамп. У крана слева зубец сколот. Будешь вскрывать ящик в Порту, глянь на пломбу. Хочу знать, откуда опять пошли эти коробки.",
            "На пломбе знакомый кран. Под ней остался обрывок накладной № 0471. Получатель — городская больница.",
            "На пломбе твой кран. Номер 0471.",
            "Эту партию я сам выдал Громову в день эвакуации. Док ждал её до утра. Я до сих пор думал, Лёша продал всё по дороге."),
        new Episode("trust_ward","Пустая койка","MEDICAL","MEDICAL",4,40,Goal.TRADE,"MEDICAL",
            "Провести сделку с Доком или сдать ему обычный заказ","patient_record",
            "У меня среди квитанций две карточки на одну койку. В следующий раз, когда будем сводить счёт, помоги разложить их по датам.",
            "Девочку увёз отец в 17:10. В 21:40 тем же именем отметили посадку в шестой автобус.",
            "Её место в автобусе занял кто-то другой.",
            "Я сам провожал её до машины. А к ночи у меня пропало двенадцать талонов. Хорошо, что ты спросил тихо. Семьи у этих людей до сих пор здесь."),
        new Episode("trust_driver","Чужая смена","MARKET","MARKET",3,45,Goal.SEARCH,"check2",
            "У въезда в «Тишину» обыскать пост • Shift + ПКМ пустой рукой","courier_note",
            "На рынке опять расплатились пропуском Громова. В старой будке у «Тишины» осталась сменная ведомость. Посмотри, кто в тот вечер предъявил пропуск. Бумагу оставь там.",
            "В ведомости фамилия Громова, а подпись дежурного автобюро. Между страницами записка курьера о том, как его высадили на мосту.",
            "За рулём уже был другой. Лёша шёл пешком.",
            "Значит, зря на него свалили пропажу. Утром он принёс мне кассету. Я дал ему сухие носки. Надо было дать ещё и денег на дорогу."),
        new Episode("trust_manifest","Две ведомости","MEDICAL","MEDICAL",5,45,Goal.OPEN,"TISHINA",
            "Вскрыть ящик в «Тишине» и сверить номера","classified_documents",
            "У поставщика из «Тишины» опять нумерация с нуля первого по двенадцатый. При следующей разгрузке посмотри, что стоит под новой этикеткой. Фамилии не переписывай.",
            "Под этикеткой — номера больничных талонов. Те же двенадцать строк переписаны в журнал заводской кухни.",
            "Талоны провели второй раз. Как ящики с едой.",
            "Вот куда ушла наша еда. А я тогда девятнадцать порций из одного мешка крупы отмерял. Теперь хоть смогу сказать Богдану, что его водитель сдержал слово."),
        new Episode("trust_film","После титров","MARKET","MARKET",4,50,Goal.SEARCH,"cache",
            "Проверить тайник киномеханика • Shift + ПКМ пустой рукой","archive_tape",
            "У Громова была привычка оставлять запись после титров. В «Тишине» есть тайник с копией. Послушай последние секунды. Если там имена, мне их не называй.",
            "Женщина на записи просит спрятать список детей. В стекле мелькнула белая полоса шестого автобуса.",
            "Слышно женщину. Она просила спрятать детей.",
            "Нина, сестра Богдана. Я провёл через депо двенадцать человек. За проход отдал талоны, а расплатилась больница. Если бы Витя спросил тогда, я бы ему соврал."),
        new Episode("trust_letter","Лично в руки","MARKET","HILL",5,55,Goal.TRADE,"MARKET",
            "Провести сделку со Спектром и забрать письмо","opened_envelope",
            "Со следующей накладной я передам письмо Нины. Вложу под квитанцию, чтобы никто не видел. Отдашь Богдану лично? Он до сих пор ждёт жену и сына с того рейса.",
            "Бодян ломает красную печать. Нина подписала оба путевых листа. Вместо обратного адреса она оставила брату номер старого дома.",
            "Письмо от Нины. Про детей можешь спросить меня.",
            "Я десять лет помню, как за Мишкой закрылась дверь автобуса. А тут у него, оказывается, был ещё целый вечер. Спасибо, что донёс.")
    );

    static boolean belongs(String id) { return ALL.stream().anyMatch(e->e.id.equals(id)); }

    static State state(CompoundTag journal) {
        var data=journal.getCompound(KEY);
        for (var e:ALL) {
            if (data.getBoolean(e.id)) continue;
            if (data.getString("accepted").equals(e.id))
                return new State(e,data.getBoolean("found")?Phase.READY:Phase.ACTIVE);
            return new State(e,data.getInt("work")>=e.gap?Phase.OFFER:Phase.WAITING);
        }
        return new State(null,Phase.DONE);
    }

    static boolean eligible(CompoundTag j) {
        return switch(Delivery.stage(j)) {
            case ROUTE,MARKET,PICKUP,CARRY,RECOVER,CACHE,CACHE_OFFER,END -> true;
            default -> false;
        };
    }

    static void work(CompoundTag j,boolean order,long now) {
        if (!eligible(j) || state(j).phase!=Phase.WAITING) return;
        var data=j.getCompound(KEY);
        if (!order) {
            if (now<data.getLong("nextDeal")) return;
            data.putLong("nextDeal",now+90_000L);
        }
        data.putInt("work",data.getInt("work")+(order?2:1));
        j.put(KEY,data);
    }

    static boolean accept(CompoundTag j,String id,String station) {
        return accept(j,id,station,System.currentTimeMillis());
    }

    static boolean accept(CompoundTag j,String id,String station,long now) {
        var current=state(j);
        if (current.phase!=Phase.OFFER || !current.at(station) || !current.episode.id.equals(id)) return false;
        var data=j.getCompound(KEY);
        data.putString("accepted",id);
        data.putLong(UNTIL,now+current.episode.minutes()*ContractBook.MINUTE);
        data.remove("found");
        data.remove("work");
        j.putString("track",id);
        return true;
    }

    static boolean progress(CompoundTag j,Goal goal,String target) {
        return progress(j,goal,target,System.currentTimeMillis());
    }

    private static boolean progress(CompoundTag j,Goal goal,String target,long now) {
        var current=state(j);
        if (current.phase!=Phase.ACTIVE || expired(j,now) || current.episode.goal!=goal
                || !current.episode.target.equals(target)) return false;
        j.getCompound(KEY).putBoolean("found",true);
        return true;
    }

    static void order(CompoundTag j,String trader,long now) {
        if ("MEDICAL".equals(trader) && progress(j,Goal.TRADE,trader,now)) return;
        work(j,true,now);
    }

    static boolean finish(CompoundTag j,String id,String station,boolean discreet) {
        var current=state(j);
        if (current.phase!=Phase.READY || expired(j,System.currentTimeMillis())
                || !current.at(station) || !current.episode.id.equals(id)
                || discreet && !id.equals("trust_letter")) return false;
        var data=j.getCompound(KEY);
        data.putBoolean(id,true);
        data.remove("accepted");
        data.remove(UNTIL);
        data.remove("found");
        data.remove("work");
        if (discreet) data.putBoolean("privateLetter",true);
        if (j.getString("track").equals(id)) j.remove("track");
        var key="rep_"+station;
        j.putInt(key,DeliveryRules.reputation(j.getInt(key),current.episode.rep));
        return true;
    }

    static boolean expired(CompoundTag j,long now) {
        return ContractBook.deadlinePassed(j.getCompound(KEY).getLong(UNTIL),now);
    }

    static void restart(CompoundTag j,Episode episode) {
        var data=j.getCompound(KEY);
        data.remove("accepted");
        data.remove("found");
        data.remove(UNTIL);
        data.putInt("work",episode.gap);
        if (j.getString("track").equals(episode.id)) j.remove("track");
    }

    private TrustStory() {}
}
