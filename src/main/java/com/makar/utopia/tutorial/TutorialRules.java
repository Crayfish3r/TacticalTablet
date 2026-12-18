package com.makar.utopia.tutorial;

/** Stable persisted bits. Retired bits remain valid; never reuse an ID. */
public final class TutorialRules {
    public enum Step {
        TABLET(1,true,"Планшет","Нажмите TAB, чтобы открыть планшет."),
        PAN(2,true,"Перемещение карты","Зажмите ЛКМ на карте и перетащите её."),
        ZOOM(4,true,"Масштаб карты","Прокрутите колесо мыши над картой."),
        RECENTER(8,true,"Вернуться к себе",""),
        MARKER(16,false,"Личная отметка","ПКМ по свободному месту карты, затем сохраните метку."),
        CONTRACTS(32,true,"Контракты","Откройте вкладку «Контракты». Здесь находятся поручения."),
        REPUTATION(64,true,"Репутация","Откройте вкладку «Репутация». Доверие торговцев даёт преимущества."),
        MARKET(128,true,"Рынок (01)",""),
        HILL_SHOP(256,true,"Магазин Бодяна","Идите к Бодяну по метке. Shift + ПКМ — магазин, ПКМ — разговор."),
        MARKET_DATA(512,true,"Живая экономика","Откройте TAB → Рынок. Выберите товар: сравните запас с нормой. Дефицит обычно повышает цену."),
        MARKET_HISTORY(1024,true,"Приёмка и поставки","Приёмка — товар уже куплен, поставка — ожидается. «С рук» — предмет с сохранённым состоянием. TAB → Рынок → История: цены во времени."),
        DOC(2048,false,"Медицина","Идите к Доку по метке. Поговорите с ним и получите инструкции и припасы."),
        CROWBAR(4096,false,"Монтировка","Монтировка вскрывает промышленные ящики: держите её в руке и нажмите ПКМ по закрытому ящику. Дождитесь открытия."),
        BUY(8192,false,"Покупка","Выберите доступный товар, проверьте цену и нажмите «Купить». Покупайте только нужное."),
        SELL(16384,false,"Продажа","Вкладка «Продажа»: выберите находку и количество, проверьте итог, подтвердите продажу."),
        EDIK(32768,false,"Тренер Эдик","Идите к Эдику по метке. ПКМ — тренировка. Новые приёмы открываются за жетоны."),
        TOKEN(65536,false,"Жетон тренера","Обменяйте у Эдика 2 предохранителя или 1 аккумулятор на жетон. Уже имеющийся жетон тоже подходит."),
        SKILL(131072,false,"Прокачка паркура","Выберите доступный приём в дереве Эдика. Изучение стоит один жетон; сначала нужен предыдущий приём."),
        MED_USE(262144,false,"Лечение","При кровотечении возьмите израильский бандаж и удерживайте ПКМ. Не тратьте его без необходимости.");
        public final int bit;
        public final boolean client;
        public final String title,text;
        Step(int bit,boolean client,String title,String text) { this.bit=bit;this.client=client;this.title=title;this.text=text; }
        public boolean map() { return this==PAN || this==ZOOM || this==MARKER; }
        public boolean retired() { return this==RECENTER || this==MARKET; }
    }
    public static final int ALL=(1<<19)-1;
    public static final int CLIENT=Step.TABLET.bit|Step.PAN.bit|Step.ZOOM.bit|Step.RECENTER.bit|Step.CONTRACTS.bit
            |Step.REPUTATION.bit|Step.MARKET.bit|Step.HILL_SHOP.bit|Step.MARKET_DATA.bit|Step.MARKET_HISTORY.bit;
    public static final int INTRO=Step.TABLET.bit|Step.PAN.bit|Step.ZOOM.bit|Step.MARKER.bit|Step.CONTRACTS.bit|Step.REPUTATION.bit;
    public static final int ACTIVE=ALL & ~(Step.RECENTER.bit|Step.MARKET.bit);
    public static final int COUNT=Integer.bitCount(ACTIVE);
    private static final Step[] FIRST={Step.PAN,Step.ZOOM,Step.MARKER,Step.CONTRACTS,Step.REPUTATION};
    private TutorialRules() {}
    public static boolean validClient(int mask) { return (mask & ~CLIENT)==0; }
    public static boolean validSnapshot(int mask) { return (mask & ~ALL)==0; }
    public static int mergeClient(int before,int observed) {
        if (!validClient(observed)) throw new IllegalArgumentException("Invalid tutorial observations");
        return before|observed;
    }
    public static boolean done(int mask,Step step) { return (mask & step.bit)!=0; }
    public static boolean introDone(int mask) { return (mask&INTRO)==INTRO; }
    public static int completed(int mask) { return Integer.bitCount(mask&ACTIVE); }
    /** Strict intro; advanced lessons are selected by actual context, not a blocking linear chain. */
    public static Step next(int mask,boolean tablet) {
        if (!introDone(mask)) {
            if (!tablet) return Step.TABLET;
            if (!done(mask,Step.TABLET)) return Step.TABLET;
            for (var s:FIRST) if (!done(mask,s)) return s;
        }
        if (tablet) {
            if (!done(mask,Step.HILL_SHOP)) return Step.HILL_SHOP;
            if (!done(mask,Step.MARKET_DATA)) return Step.MARKET_DATA;
            if (!done(mask,Step.MARKET_HISTORY)) return Step.MARKET_HISTORY;
        }
        return null;
    }
    public static Step world(int mask,boolean docChapter,boolean portChapter,boolean holdingCrowbar,
                             boolean holdingBandage,boolean trainerAvailable,boolean trainerResources,boolean saleChapter) {
        if (!introDone(mask)) return Step.TABLET;
        if (!done(mask,Step.HILL_SHOP)) return Step.HILL_SHOP;
        if (docChapter && !done(mask,Step.DOC)) return Step.DOC;
        if (holdingBandage && !done(mask,Step.MED_USE)) return Step.MED_USE;
        if (portChapter && !done(mask,Step.CROWBAR)) return Step.CROWBAR;
        if (saleChapter && !done(mask,Step.SELL)) return Step.SELL;
        if (holdingCrowbar && !done(mask,Step.CROWBAR)) return Step.CROWBAR;
        if (!done(mask,Step.MARKET_DATA)) return Step.MARKET_DATA;
        if (!done(mask,Step.MARKET_HISTORY)) return Step.MARKET_HISTORY;
        if (trainerAvailable && !done(mask,Step.SKILL) && (trainerResources || done(mask,Step.SELL))) {
            if (!done(mask,Step.EDIK) || trainerResources) return Step.EDIK;
        }
        return null;
    }
    public static boolean near(double px,double py,double pz,int x,int y,int z) {
        double dx=px-(x+0.5),dy=py-(y+0.5),dz=pz-(z+0.5);
        return dx*dx+dy*dy+dz*dz<=25.0;
    }
}
