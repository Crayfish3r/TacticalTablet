package com.makar.utopia.client;

import com.makar.utopia.darkness.DarknessClient;
import com.makar.utopia.environment.WorldClock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;

import java.util.Locale;

final class TabletTimePanel {
    private static final int PAPER = 0xffe1eeea, MINT = 0xff9cf3dd, SAND = 0xffffce7e, MUTED = 0xff98b4b6;
    private static final int LEFT = 244, RIGHT = 312, TOP = 28;
    private static final int[] PRESETS = {5, 10, 15, 30};
    private static final int[] DISC = {2, 3, 4, 5, 5, 5, 5, 5, 4, 3, 2};

    // Only visible, whole display units participate in TabletDisplayTarget frame equality.
    record View(int minute, Details details, TabletTimer.Display timer) {}
    private record Details(long day, int dawn, int sunset, int phase, int percent,
                           String weather, String visibility) {}

    private boolean open;
    private View cached;

    void invalidate() { cached = null; }

    View view(ClientLevel level) {
        if (cached != null) return cached;
        int minute = -1;
        Details details = null;
        if (DarknessClient.hasSettings() && Minecraft.getInstance().getConnection() != null) {
            var reading = WorldClock.read(level);
            minute = reading.hour() * 60 + reading.minute();
            if (open) {
                boolean sky = DarknessClient.supportsSky(level);
                String weather = !sky ? "unavailable" : level.isThundering() ? "thunder"
                        : level.isRaining() ? "rain" : "clear";
                double light = sky ? DarknessClient.nightLight(level, 1) : 0;
                String visibility = !sky ? "unavailable" : light < 0.10 ? "low" : light < 0.225 ? "medium" : "high";
                details = new Details(reading.day(), seconds(reading.secondsToDawn()), seconds(reading.secondsToSunset()),
                        reading.moonPhase(), Math.round(level.getMoonBrightness() * 100), weather, visibility);
            }
        }
        return cached = new View(minute, details, open ? TabletTimer.display() : null);
    }

    private static int seconds(double value) {
        return Double.isFinite(value) ? (int) Math.ceil(value) : -1;
    }

    static boolean overlapsWidget(int left, int top, int right, int bottom, int height) {
        return left < RIGHT && right > LEFT && top < height - 23 && bottom > height - 41;
    }

    private static boolean widget(TabletDisplayProjection.Point p, int height) {
        return p != null && p.x() >= LEFT && p.x() < RIGHT && p.y() >= height - 41 && p.y() < height - 23;
    }

    boolean captures(TabletDisplayProjection.Point p, int height) {
        return open || widget(p, height);
    }

    boolean close() {
        if (!open) return false;
        open = false;
        invalidate();
        return true;
    }

    void click(TabletDisplayProjection.Point p, int height) {
        invalidate();
        if (widget(p, height)) {
            open = !open;
            return;
        }
        if (!open) return;
        int x = (int) p.x(), y = (int) p.y() - TOP;
        var timer = TabletTimer.display();
        if (inside(x, y, 345, 4, 20, 17)) close();
        else if (inside(x, y, 225, 108, 80, 20)) TabletTimer.toggle();
        else if (inside(x, y, 309, 108, 56, 20)) TabletTimer.reset();
        else if (timer.adjustable()) {
            if (inside(x, y, 225, 29, 24, 20)) TabletTimer.setMinutes(timer.minutes() - 1);
            if (inside(x, y, 341, 29, 24, 20)) TabletTimer.setMinutes(timer.minutes() + 1);
            for (int i = 0; i < PRESETS.length; i++)
                if (inside(x, y, 225 + 36 * i, 60, 32, 18)) TabletTimer.setMinutes(PRESETS[i]);
        }
    }

    private static boolean inside(int x, int y, int left, int top, int width, int height) {
        return x >= left && x < left + width && y >= top && y < top + height;
    }

    private static String tr(String key, Object... args) {
        return Component.translatable("tablet.utopia.time." + key, args).getString();
    }

    private static String digits(int units) {
        return String.format(Locale.ROOT, "%02d:%02d", units / 60, units % 60);
    }

    static void draw(GuiGraphics g, int height, View view) {
        boolean expanded = view.timer != null;
        String time = view.minute < 0 ? "--:--" : digits(view.minute);
        g.fill(LEFT, height - 41, RIGHT, height - 23, expanded ? 0xff30605e : 0xff1b424a);
        if (view.minute >= 0) {
            if (view.minute >= 360 && view.minute < 1080) sun(g, 254, height - 32);
            else moon(g, 254, height - 32, 6);
        }
        centered(g, time, 280, height - 36, MINT, 1);
        int y = height - 32;
        for (int i = -2; i <= 2; i++) {
            int dy = (expanded ? 1 : -1) * (Math.abs(i) - 1);
            g.fill(304 + i, y + dy, 305 + i, y + dy + 1, MINT);
        }
        if (!expanded) return;

        g.pose().pushPose();
        g.pose().translate(0, TOP, 0);
        g.fill(12, 0, 372, 138, 0xff101b20);
        g.renderOutline(12, 0, 360, 138, 0xff436668);
        g.fill(215, 6, 216, 132, 0xff31484b);
        if (view.details == null) centered(g, tr("waiting"), 114, 65, MUTED, 1);
        else drawWorld(g, time, view.minute, view.details);
        drawTimer(g, view.timer);
        g.pose().popPose();
    }

    private static void drawWorld(GuiGraphics g, String time, int minute, Details d) {
        centered(g, time, 50, 8, PAPER, 1.8f);
        PeoplePanel.label(g, tr("day", d.day), 92, 12, 114, MINT);
        // Midnight to midnight. The central half is daylight (06:00–18:00).
        g.fill(24, 30, 204, 35, 0xff405d7b);
        g.fill(69, 30, 159, 35, 0xffcc9c58);
        for (int i = 0; i <= 4; i++) {
            int x = 24 + 45 * i;
            centered(g, Integer.toString(i * 6), x, 39, MUTED, 1);
        }
        int cursor = 24 + minute * 180 / 1440;
        g.fill(cursor - 1, 27, cursor + 1, 37, PAPER);
        if (d.dawn < 0 || d.sunset < 0) centered(g, tr("stopped"), 114, 60, SAND, 1);
        else {
            centered(g, tr("dawn"), 65, 52, MUTED, 1);
            centered(g, tr("sunset"), 161, 52, MUTED, 1);
            centered(g, digits(d.dawn), 65, 64, SAND, 1.25f);
            centered(g, digits(d.sunset), 161, 64, PAPER, 1.25f);
        }
        g.fill(22, 79, 205, 80, 0xff31484b);
        moon(g, 28, 91, d.phase);
        PeoplePanel.label(g, tr("phase." + d.phase), 40, 87, 130, PAPER);
        centered(g, d.percent + "%", 188, 87, MINT, 1);
        weather(g, 28, 107, d.weather);
        PeoplePanel.label(g, tr(d.weather), 40, 103, 166, PAPER);
        PeoplePanel.label(g, tr("visibility", tr(d.visibility)), 22, 120, 185, SAND);
    }

    private static void drawTimer(GuiGraphics g, TabletTimer.Display timer) {
        PeoplePanel.label(g, tr("timer"), 225, 9, 118, MINT);
        PeoplePanel.button(g, 345, 4, 20, 17, "X", false);
        centered(g, digits(timer.seconds()), 295, 31, PAPER, 1.8f);
        if (timer.adjustable()) {
            PeoplePanel.button(g, 225, 29, 24, 20, "-", false);
            PeoplePanel.button(g, 341, 29, 24, 20, "+", false);
            for (int i = 0; i < PRESETS.length; i++) {
                PeoplePanel.button(g, 225 + 36 * i, 60, 32, 18, Integer.toString(PRESETS[i]),
                        timer.minutes() == PRESETS[i]);
            }
        } else {
            int width = timer.seconds() * 140 / (timer.minutes() * 60);
            g.fill(225, 62, 365, 66, 0xff31484b);
            g.fill(225, 62, 225 + width, 66, MINT);
            centered(g, tr(timer.state() == TabletTimer.State.RUNNING ? "running" : "paused"), 295, 72, SAND, 1);
        }
        centered(g, tr(timer.state() == TabletTimer.State.DONE ? "done" : "duration", timer.minutes()),
                295, 90, MUTED, 1);
        String action = switch (timer.state()) {
            case RUNNING -> "pause";
            case PAUSED -> "resume";
            default -> "start";
        };
        PeoplePanel.button(g, 225, 108, 80, 20, tr(action), true);
        PeoplePanel.button(g, 309, 108, 56, 20, tr("reset"), false);
    }

    private static void centered(GuiGraphics g, String text, int x, int y, int color, float scale) {
        var font = Minecraft.getInstance().font;
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1);
        g.drawString(font, text, -font.width(text) / 2, 0, color, false);
        g.pose().popPose();
    }

    private static void sun(GuiGraphics g, int x, int y) {
        g.fill(x - 2, y - 2, x + 3, y + 3, SAND);
        for (int i = -1; i <= 1; i++) {
            for (int j = -1; j <= 1; j++) {
                if (i == 0 && j == 0) continue;
                int distance = i * j == 0 ? 5 : 4;
                int u = x + i * distance, v = y + j * distance;
                g.fill(u, v, u + 1, v + 1, SAND);
            }
        }
    }

    private static void moon(GuiGraphics g, int x, int y, int phase) {
        // Phase 0 is full. Waning phases light the left edge, waxing phases the right.
        for (int i = 0; i < DISC.length; i++) {
            int r = DISC[i], row = y + i - 5;
            int width = Math.round((2 * r + 1) * Math.abs(phase - 4) / 4f);
            g.fill(x - r, row, x + r + 1, row + 1, 0xff456173);
            int start = phase <= 4 ? x - r : x + r + 1 - width;
            if (width > 0) g.fill(start, row, start + width, row + 1, PAPER);
        }
    }

    private static void weather(GuiGraphics g, int x, int y, String weather) {
        if (weather.equals("clear")) {
            sun(g, x, y);
            return;
        }
        if (weather.equals("unavailable")) return;
        g.fill(x - 5, y - 2, x + 6, y + 1, MUTED);
        g.fill(x - 3, y - 4, x + 3, y - 2, MUTED);
        if (weather.equals("thunder")) {
            g.fill(x, y + 1, x + 2, y + 4, SAND);
            g.fill(x - 2, y + 3, x + 1, y + 6, SAND);
        } else {
            for (int i = -4; i <= 4; i += 4) g.fill(x + i, y + 2, x + i + 1, y + 5, 0xff91cdfa);
        }
    }
}
