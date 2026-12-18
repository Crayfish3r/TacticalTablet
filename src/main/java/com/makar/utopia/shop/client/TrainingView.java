package com.makar.utopia.shop.client;

import com.makar.utopia.shop.TrainingSkill;
import com.makar.utopia.shop.TrainingSnapshot;

import java.util.HashMap;
import java.util.Map;

import static com.makar.utopia.shop.client.TrainingLayout.*;

final class TrainingView {
    enum Modal { LEARN, EXCHANGE, DRINKS }
    enum Status {
        LEARNED("✓ ИЗУЧЕНО", "✓ Изучено", "ИЗУЧЕНО", "Навык уже разблокирован.", 0x2a3427,0x718959,0xc8d6b3,0xa4bc78),
        READY("◆ 1 · ДОСТУПНО", "◆ Доступно для обучения", "ИЗУЧИТЬ ЗА 1 ЖЕТОН", "После изучения приём станет доступен.", 0x382e20,0xb89555,0xf0dfb8,0xe0b76c),
        LOCKED("◇ ЗАКРЫТО", "◇ Требуется предыдущий навык", "НУЖЕН ПРЕДЫДУЩИЙ НАВЫК", "Сначала изучите выделенное требование.", 0x202728,0x515d5e,0xb1bbba,0x82908f),
        POOR("◆ 1 · НЕТ ЖЕТОНА", "◆ Недостаточно жетонов", "НУЖЕН ЖЕТОН", "Жетон можно получить у Эдика.", 0x202728,0x8e7956,0xdcccae,0xdcccae),
        UNAVAILABLE("◇ НЕДОСТУПНО", "◇ ParCool недоступен", "НЕДОСТУПНО", "Проверьте доступность ParCool на сервере.", 0x202728,0x515d5e,0xb1bbba,0x82908f);

        final String label, title, action, hint;
        final int bg, edge, ink, accent;

        Status(String label, String title, String action, String hint, int bg, int edge, int ink, int accent) {
            this.label=label;
            this.title=title;
            this.action=action;
            this.hint=hint;
            this.bg=bg;
            this.edge=edge;
            this.ink=ink;
            this.accent=accent;
        }
    }

    TrainingSnapshot data;
    int branch, scroll;
    TrainingSkill selected;
    Modal modal;
    Box hover, focus;
    long pendingSince, lastFrame, selectionTime;
    boolean pending;
    String warning = "";
    private final Map<Box,Float> hoverLevels = new HashMap<>();
    private final float[] progress = new float[3];

    Status status(TrainingSkill skill) {
        if (skill.parent==null || data.knows(skill)) return Status.LEARNED;
        if (!data.supports(skill)) return Status.UNAVAILABLE;
        if (!data.knows(skill.parent)) return Status.LOCKED;
        return data.tokens() > 0 ? Status.READY : Status.POOR;
    }

    void update(TrainingSnapshot next, TrainingLayout layout, long now) {
        if (next != null && next != data) {
            boolean opening = data == null;
            data = next;
            pending = false;
            warning = "";
            if (opening) selectBranch(layout, 0, now);
            if (modal == Modal.LEARN) closeModal();
        }
        if (pending && now - pendingSince > 4000) {
            pending = false;
            warning = "Ответ сервера задерживается. Проверьте баланс перед повтором.";
        }
        if (data == null) return;
        float delta = Math.min(1, Math.max(0, now-lastFrame) / 120f);
        lastFrame = now;
        hoverLevels.replaceAll((box, level) -> box.equals(hover)?level:Math.max(0, level-delta));
        hoverLevels.values().removeIf(level -> level <= 0);
        if (hover != null) hoverLevels.put(hover, Math.min(1, hoverLevels.getOrDefault(hover,0f)+delta));
        for (int i=0;i<3;i++) {
            float goal = (float)count(layout,i) / layout.branches.get(i).size();
            progress[i] += (goal-progress[i])*Math.min(1, delta*.85f);
        }
    }

    int count(TrainingLayout layout, int index) {
        int count = 0;
        for (Node node : layout.branches.get(index)) if (data.knows(node.skill())) count++;
        return count;
    }

    float bar(int index) { return progress[index]; }
    float light(Box box) { return hoverLevels.getOrDefault(box, 0f); }

    void selectBranch(TrainingLayout layout, int index, long now) {
        branch = index;
        selected = ROOTS.get(index);
        for (Node node : layout.branches.get(index)) {
            if (status(node.skill()) == Status.READY) {
                selected = node.skill();
                break;
            }
        }
        selectionTime = now;
        scroll = 0;
    }

    static boolean ancestor(TrainingSkill candidate, TrainingSkill child) {
        for (var skill=child;skill!=null;skill=skill.parent) if (skill==candidate) return true;
        return false;
    }

    void closeModal() {
        modal = null;
        hover = focus = null;
    }
}
