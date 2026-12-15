package com.makar.utopia.shop;

import java.util.List;

/** Stable save keys, also used to bind a dialogue answer to its current stage. */
final class DeliveryRules {
    static final List<String> IDS = List.of("welcome","beyond","missing","ties");
    enum Stage {
        INTRO, DOC, OFFER, PORT, RETURN, ROUTE, MARKET, PICKUP, CARRY, RECOVER, CACHE, CACHE_OFFER, END;
        int chapter() {
            return switch (this) {
                case INTRO, DOC -> 1;
                case OFFER, PORT, RETURN -> 2;
                case ROUTE, MARKET, PICKUP -> 3;
                default -> 4;
            };
        }
        String id() { return this == CACHE || this == CACHE_OFFER ? "personal_cache" : IDS.get(chapter()-1); }
        boolean offer() { return this == INTRO || this == OFFER || this == ROUTE || this == RECOVER || this == CACHE_OFFER; }
        boolean timed() { return !offer() && this!=END; }
        int minutes() {
            if (this==CACHE || this==CACHE_OFFER) return 30;
            return chapter()*15;
        }
        String owner() { return id().equals("ties")?"MARKET":"HILL"; }
        Stage restart() {
            return switch (this) {
                case DOC -> INTRO;
                case PORT, RETURN -> OFFER;
                case MARKET, PICKUP -> ROUTE;
                case CARRY -> RECOVER;
                case CACHE -> CACHE_OFFER;
                default -> throw new IllegalStateException(name());
            };
        }
    }

    static Stage migrate(int completed, int active, int step) {
        if (completed >= 3 || active == 4) return Stage.ROUTE;
        if (active == 3) return step > 0 ? Stage.PICKUP : Stage.MARKET;
        if (completed == 2) return Stage.ROUTE;
        if (active == 2) return step >= 3 ? Stage.RETURN : Stage.PORT;
        if (completed == 1) return Stage.OFFER;
        if (active == 1) return step >= 4 ? Stage.OFFER : Stage.DOC;
        return Stage.INTRO;
    }

    enum Side {
        HILL("Свои люди",32,22,-3,-2,"2 консервы, энергетик",
                "Вчера полку наконец заполнил. Посмотри, что есть.",
                "Богдан привёз ценник. Лекарства обещал завтра.",
                "Аванс он внёс. Теперь пусть остаток вернёт."),
        MEDICAL("Сначала люди",28,-4,24,-3,"4 бандажа и аптечка",
                "Мог бы предупредить. Я за этот груз деньги отдал.",
                "Сегодня впервые никого за бинтами на рынок не отправил.",
                "На добрых делах машина далеко не уедет."),
        MARKET("Дело есть дело",40,-5,-4,22,"энергетик",
                "Ну, работай с ним. Только не говори потом, что не знал.",
                "Лекарства на рынке появились. Цены тоже видел.",
                "Если будет ещё машина, узнаешь первым."),
        FREE("Общий запас",0,-2,4,-3,"личный тайник на Холме",
                "Кто первый пришёл, тот и забрал. Вот и вся справедливость.",
                "Ко мне с новыми бинтами пришли. Хоть кому-то досталось.",
                "За перевозку всё равно кому-то платить.");
        final String title, loot;
        final int cash;
        final List<Integer> rep;
        final List<String> replies;
        Side(String title,int cash,int hill,int doc,int market,String loot,String... replies) {
            this.title=title; this.cash=cash; this.loot=loot;
            rep=List.of(hill,doc,market);
            this.replies=List.of(replies);
        }
        String terms() {
            return "$%d • %s. Бодян %+d, Док %+d, Спектр %+d".formatted(cash,loot,rep.get(0),rep.get(1),rep.get(2));
        }
    }

    static int reputation(int current,int delta) {
        return (int)Math.min(Integer.MAX_VALUE,Math.max(0L,(long)current+delta));
    }

    static final int RUN_PAY=15;
    private DeliveryRules() {}
}
