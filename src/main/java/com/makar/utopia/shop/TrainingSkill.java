package com.makar.utopia.shop;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/** The three stock ParCool 4.0.2 trees, with display and keybind names for Edik. */
public enum TrainingSkill {
    FAST_RUN(null, "Быстрый бег",
            "Ускоряет спринт и даёт разбег для других приёмов.", "Удерживай {key.parcool.fast_move} на бегу."),
    FAST_SWIM(FAST_RUN, "Быстрое плавание",
            "Ускоряет плавание.", "Удерживай {key.parcool.fast_move} при плавании."),
    VAULT(FAST_RUN, "Преодоление препятствий",
            "Позволяет перемахнуть через низкую преграду.", "Беги на преграду с зажатой {key.parcool.fast_move}."),
    BREAKFALL(VAULT, "Мягкое приземление",
            "Перекат уменьшает урон от падения.", "Нажми {key.parcool.breakfall} в момент приземления."),
    TRICK_JUMP(FAST_RUN, "Акробатический прыжок",
            "Позволяет делать сальто и другие трюки в прыжке.", "Нажми {key.jump} вместе с клавишей направления."),
    LONG_JUMP(TRICK_JUMP, "Прыжок в длину",
            "Увеличивает дальность прыжка после разбега.", "После разбега коротко нажми {key.sneak}."),
    DODGE(TRICK_JUMP, "Уклонение",
            "Перекат с коротким окном неуязвимости в начале.", "Нажми {key.parcool.dodge} и клавишу направления."),
    DIVE(FAST_RUN, "Нырок с высоты",
            "Позволяет нырнуть вперёд с высокого уступа.", "С разбега нажми {key.jump} у высокого края."),
    SKYDIVE(DIVE, "Управляемое падение",
            "Замедляет падение и добавляет горизонтальную скорость.", "Нажми {key.jump} во время нырка."),
    HORIZONTAL_WALL_RUN(FAST_RUN, "Бег вдоль стены",
            "Позволяет пробежать вдоль вертикальной стены.", "Прыгни к стене с разбега и нажми {key.parcool.horizontal_wall_run}."),
    WALL_JUMP(FAST_RUN, "Отталкивание от стены",
            "Помогает сменить направление или набрать высоту в воздухе.", "Нажми {key.jump} в воздухе рядом со стеной."),
    WALL_RUN(WALL_JUMP, "Подъём по стене",
            "Даёт короткий рывок вверх по стене.", "Посмотри вверх и нажми {key.jump} при прыжке на стену с разбега."),
    CASTAWAY(WALL_RUN, "Отскок с уступа",
            "Позволяет акробатически отскочить назад из положения хвата.", "Висишь на уступе → удерживай {key.back} и {key.jump}."),
    HANG_ON(null, "Хват за уступ",
            "Позволяет держаться за край и передвигаться вдоль него.", "Нажми {key.parcool.hang} рядом с уступом."),
    CLIMB_UP(HANG_ON, "Подъём на уступ",
            "Позволяет забраться наверх из положения хвата.", "Нажми {key.jump}, держась за уступ."),
    POLE_CLIMB(CLIMB_UP, "Лазание по столбам",
            "Позволяет взбираться по узким опорам.", "Нажми {key.parcool.hang} рядом с подходящей опорой."),
    SLIDE_DOWN(HANG_ON, "Спуск вдоль стены",
            "Тормозит падение трением о стену. Без перчаток возможен урон.", "При падении у стены нажми {key.parcool.slide_down}."),
    HANG_DOWN(HANG_ON, "Вис на перекладине",
            "Позволяет держаться снизу, раскачиваться и спрыгивать.", "Нажми {key.parcool.hang} под подходящей перекладиной."),
    CRAWL(null, "Ползание",
            "Позволяет проходить через проём высотой в один блок.", "Удерживай {key.parcool.crawl}."),
    SLIDE(CRAWL, "Подкат",
            "Позволяет на скорости проскользнуть в низкий проём.", "Во время быстрого бега нажми {key.parcool.crawl}."),
    HIDE_IN_BLOCK(CRAWL, "Укрытие в блоках",
            "Позволяет укрыться в подходящих блоках, например листве.", "Наведи прицел и нажми {key.sneak} + {key.parcool.hide_in_block}."),
    CHARGE_JUMP(CRAWL, "Усиленный прыжок",
            "После подготовки позволяет прыгнуть выше обычного.", "Удерживай {key.sneak}, затем нажми {key.jump}.");

    public final TrainingSkill parent;
    public final String title;
    public final String description;
    public final String controls;

    TrainingSkill(TrainingSkill parent,String title,String description,String controls) {
        this.parent=parent;
        this.title=title;
        this.description=description;
        this.controls=controls;
    }

    public String id() { return name().toLowerCase(Locale.ROOT); }

    public boolean learned(Predicate<TrainingSkill> saved) {
        return parent==null || saved.test(this);
    }

    public boolean canLearn(Predicate<TrainingSkill> saved,int tokens) {
        return !learned(saved) && parent.learned(saved) && tokens>0;
    }

    public List<TrainingSkill> children() {
        return Arrays.stream(values()).filter(skill->skill.parent==this).toList();
    }

    public static TrainingSkill find(String id) {
        for (var skill:values()) if (skill.id().equals(id)) return skill;
        return null;
    }
}
