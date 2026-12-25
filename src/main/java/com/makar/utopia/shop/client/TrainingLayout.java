package com.makar.utopia.shop.client;

import com.makar.utopia.shop.TrainingSkill;
import java.util.ArrayList;
import java.util.List;

import static com.makar.utopia.shop.TrainingSkill.*;

/** Coordinates are in design pixels. Drawing and hit testing use the same transform. */
final class TrainingLayout {
    static final int TOP = 100, BOARD = 198, GRAPH = BOARD + 42, BOTTOM = GRAPH + 490 + 38;
    static final List<TrainingSkill> ROOTS = List.of(FAST_RUN, HANG_ON, CRAWL);
    static final List<String> TABS = List.of("Бег и прыжки", "Хват и лазание", "Ползание");
    static final List<String> SUBTITLES = List.of("Мобильность", "Вертикальные маршруты", "Низкий профиль");
    static final List<String> TIERS = List.of("БАЗА", "УРОВЕНЬ I", "УРОВЕНЬ II", "УРОВЕНЬ III");

    record Box(int x, int y, int w, int h) {
        int right() { return x + w; }
        int bottom() { return y + h; }
        int cx() { return x + w / 2; }
        int cy() { return y + h / 2; }
        Box grow(int n) { return new Box(x-n, y-n, w+2*n, h+2*n); }
        boolean contains(double mx, double my) {
            return mx >= x && mx < right() && my >= y && my < bottom();
        }
    }

    record Node(TrainingSkill skill, Box box) {}

    final int width, height, footer, maxScroll, visible;
    final float scale, left, top;
    final Box board, detail, learn, exchange, drinks, back;
    final boolean stacked;
    final List<List<Node>> branches;

    TrainingLayout(int guiWidth, int guiHeight, double guiScale) {
        double physicalWidth = guiWidth * guiScale;
        double physicalHeight = guiHeight * guiScale;
        stacked = physicalWidth <= 950 || physicalWidth < physicalHeight * 1.15;
        int minimum = stacked ? 746 : 1036;
        int maximum = stacked ? 950 : 1280;
        footer = BOTTOM + 14 + (stacked ? 394 : 0);
        height = footer + 58;
        double target = Math.max(.8, Math.min(physicalWidth / maximum, physicalHeight / height));
        // Keep the expanded trade dialog entirely within the viewport.
        double pixels = Math.min(physicalHeight / 620, Math.min((physicalWidth - 12) / minimum, target * .968));
        width = Math.min(maximum, (int)((physicalWidth - 12) / pixels));
        scale = (float)(pixels / guiScale);
        left = (guiWidth - width * scale) / 2;
        visible = Math.min(height, (int)(guiHeight / scale));
        maxScroll = height - visible;
        top = Math.max(0, (guiHeight - height * scale) / 2);
        board = new Box(18, BOARD, width - 36 - (stacked ? 0 : 304), BOTTOM - BOARD);
        detail = stacked ? new Box(18, BOTTOM + 12, width - 36, 382)
                : new Box(width - 310, BOARD, 292, BOTTOM - BOARD);
        back = new Box(detail.right()-130,detail.y()+5,114,28);
        learn = new Box(detail.x + 16, detail.bottom() - 83, detail.w - 32, 42);
        drinks = new Box(width - 158, footer + 12, 140, 34);
        exchange = new Box(drinks.x - 202, drinks.y, 196, 34);
        var lists = new ArrayList<List<Node>>();
        for (var root : ROOTS) {
            var nodes = new ArrayList<Node>();
            for (var skill : TrainingSkill.values()) {
                var ancestor = skill;
                int depth = 0;
                while (ancestor.parent != null) {
                    ancestor = ancestor.parent;
                    depth++;
                }
                if (ancestor == root)
                    nodes.add(new Node(skill, new Box(column(depth), GRAPH + row(skill) - 27, board.w / 5, 54)));
            }
            lists.add(List.copyOf(nodes));
        }
        branches = List.copyOf(lists);
    }

    Box tab(int index) {
        int tab = (width - 52) / 3;
        return new Box(18 + (tab + 8) * index, TOP + 14, tab, 70);
    }

    int column(int depth) { return board.x + (int)Math.round(board.w * (.02 + .252 * depth)); }

    private static int row(TrainingSkill skill) {
        return switch (skill) {
            case FAST_RUN -> 240;
            case FAST_SWIM -> 65;
            case VAULT, BREAKFALL -> 137;
            case TRICK_JUMP -> 217;
            case LONG_JUMP -> 209;
            case DODGE -> 271;
            case DIVE -> 300;
            case SKYDIVE -> 335;
            case HORIZONTAL_WALL_RUN -> 374;
            case WALL_JUMP, WALL_RUN, CASTAWAY -> 448;
            case HANG_ON, SLIDE_DOWN, CRAWL, HIDE_IN_BLOCK -> 245;
            case CLIMB_UP, POLE_CLIMB, SLIDE -> 135;
            case HANG_DOWN, CHARGE_JUMP -> 355;
        };
    }

    Box modal(TrainingView.Modal type, int scroll) {
        int h = switch (type) {
            case LEARN -> 204;
            case EXCHANGE -> 268;
            case DRINKS -> 356+44*(com.makar.utopia.shop.TrainingSnapshot.DRINK_COUNT-4);
        };
        return new Box((width - 460) / 2, scroll + (visible - h) / 2, 460, h);
    }

    static Box confirm(Box modal) { return new Box(modal.right()-142, modal.bottom()-58, 122, 38); }
    static Box dismiss(Box modal, boolean confirm) {
        return new Box(modal.right() - (confirm ? 246 : 116), modal.bottom()-58, 96, 38);
    }
    static Box offer(Box modal, int i) { return new Box(modal.x+20, modal.y+71+i*44, modal.w-40, 38); }
}
