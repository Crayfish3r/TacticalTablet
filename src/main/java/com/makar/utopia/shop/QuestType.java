package com.makar.utopia.shop;

/** A quest's identity stays the same on the board, in dialogue and on the map. */
public enum QuestType {
    TRAINING("Обучение",0xffc7eeb5),
    EASY("Простое",0xffbdc4ca),
    MEDIUM("Среднее",0xffffd35d),
    HARD("Сложное",0xffff7373),
    RARE("Редкое",0xffce96ff),
    EVENT("Событие",0xff45e989),
    TRUST("Репутация",0xff65aaff);

    public final String label;
    public final int color;

    QuestType(String label,int color) {
        this.label=label;
        this.color=color;
    }

    public static QuestType of(String id) {
        return switch(id) {
            case "trust_stamp","trust_ward","trust_driver","trust_manifest","trust_film","trust_letter" -> TRUST;
            case "welcome","beyond","missing","ties","training055","spectre055" -> TRAINING;
            case "first","snacks","tools","parcel","sterile_gauze","israeli_bandage",
                    "pfizer_ibuprofen","saline_iv_500ml","friend","relay_fuse","clinic_power","delivery_doc","patients" -> EASY;
            case "junk","stocks","patrol","quiet","pharmacy","debt","delivery_hill","delivery_market" -> MEDIUM;
            case "haul","express","valuable","tags","restricted","case","documents","road","night","cold_chain","med_box",
                    ContractBook.AMBULANCE -> HARD;
            case "pressure","personal_cache","special","collector","last","signal_hill","signal_market","doc_last_signal" -> RARE;
            case "broadcast","signal_event" -> EVENT;
            default -> MEDIUM;
        };
    }
}
