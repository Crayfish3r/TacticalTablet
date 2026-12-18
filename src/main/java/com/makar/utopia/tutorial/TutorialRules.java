package com.makar.utopia.tutorial;

/** Stable persisted bits. Never use enum ordinals as storage or network IDs. */
public final class TutorialRules {
    public enum Step {
        TABLET(1, true, "Планшет", "Нажмите TAB, чтобы открыть планшет."),
        PAN(2, true, "Перемещение карты", "Зажмите ЛКМ на карте и перетащите её."),
        ZOOM(4, true, "Масштаб карты", "Прокрутите колесо мыши над картой."),
        RECENTER(8, true, "Вернуться к себе", "Нажмите кнопку центрирования карты (вверху справа)."),
        MARKER(16, false, "Личная отметка", "ПКМ по свободному месту карты, затем сохраните метку."),
        CONTRACTS(32, true, "Контракты", "Откройте вкладку «Контракты». Здесь находятся поручения."),
        REPUTATION(64, true, "Репутация", "Откройте вкладку «Репутация». Доверие торговцев даёт преимущества."),
        MARKET(128, true, "Рынок", "Откройте вкладку «Рынок». Здесь видны цены и запасы торговцев.");

        public final int bit;
        public final boolean client;
        public final String title, text;
        Step(int bit, boolean client, String title, String text) {
            this.bit=bit; this.client=client; this.title=title; this.text=text;
        }
        public boolean map() { return this==PAN || this==ZOOM || this==RECENTER || this==MARKER; }
    }
    public static final int ALL=255, CLIENT=ALL & ~Step.MARKER.bit;
    private static final Step[] ORDER=Step.values();
    public static final int COUNT=ORDER.length;
    private TutorialRules() {}
    public static boolean validClient(int mask) { return (mask & ~CLIENT)==0; }
    public static boolean validSnapshot(int mask) { return (mask & ~ALL)==0; }
    public static int mergeClient(int before,int observed) {
        if (!validClient(observed)) throw new IllegalArgumentException("Invalid tutorial observations");
        return before | observed;
    }
    public static boolean done(int mask,Step step) { return (mask & step.bit)!=0; }
    /** World shows only the first entry; the other hints belong to the tablet. */
    public static Step next(int mask,boolean tablet) {
        if (!tablet) return done(mask,Step.TABLET)?null:Step.TABLET;
        for (Step s:ORDER) if (s!=Step.TABLET && !done(mask,s)) return s;
        return null;
    }
    public static int completed(int mask) { return Integer.bitCount(mask & ALL); }
}
