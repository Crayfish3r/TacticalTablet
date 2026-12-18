package com.makar.utopia.client.handbook;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import static com.makar.utopia.client.handbook.Handbook.Article;
import static com.makar.utopia.client.handbook.Handbook.Category;

final class HandbookScreen extends Screen {
    private static final int PAPER = 0xffecece0, OLIVE = 0xffb6c6a0, MUTED = 0xffa4b5a9,
            GOLD = 0xffd4be86, LINE = 0xff40504a;
    private final InventoryScreen parent;
    private final LocalPlayer player;
    private final ClientLevel level;
    private final ArrayDeque<String> history = new ArrayDeque<>();
    private Handbook book = HandbookResources.current;
    private Article current = book.article("first_steps");
    private List<Article> results;
    private String query = "";
    private EditBox search;
    private int x, y, w, h, header, focus = -1;
    private boolean compact, reading = true;
    private final Pane frame = new Pane(), categories = new Pane(), articles = new Pane(), page = new Pane();
    private final List<Control> controls = new ArrayList<>();
    private final List<Line> lines = new ArrayList<>();

    private HandbookScreen(InventoryScreen parent, LocalPlayer player, ClientLevel level) {
        super(Component.literal("Справочник выжившего"));
        this.parent = parent;
        this.player = player;
        this.level = level;
    }

    static void open(InventoryScreen parent) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != parent || mc.player == null || mc.level == null || !parent.getMenu().getCarried().isEmpty()) return;
        var screen = new HandbookScreen(parent, mc.player, mc.level);
        // setScreen would call InventoryMenu.removed and clear the client crafting result.
        if (screen.valid(mc)) mc.pushGuiLayer(screen);
    }

    private boolean valid(Minecraft mc) {
        return mc.player == player && mc.level == level && mc.getConnection() != null
                && player.isAlive() && !player.isRemoved() && !player.isSpectator() && !player.isCreative()
                && player.containerMenu == player.inventoryMenu && player.inventoryMenu == parent.getMenu();
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void onClose() {
        if (minecraft.screen != this) return;
        if (!valid(minecraft)) minecraft.setScreen(null);
        else {
            parent.setDragging(false);
            minecraft.popGuiLayer();
        }
    }

    @Override public void tick() {
        if (!valid(minecraft)) {
            onClose();
            return;
        }
        search.tick();
        if (book != HandbookResources.current) {
            book = HandbookResources.current;
            history.clear();
            current = book.article("first_steps");
            query = "";
            reading = true;
            rebuildWidgets();
        }
    }

    @Override protected void init() {
        w = Math.min(850, width - 12);
        h = Math.min(498, height - 12);
        x = (width - w) / 2;
        y = (height - h) / 2;
        compact = w < 558 || h < 256;
        header = w < 370 ? 46 : 32;
        int sw = header == 46 ? w - 35 : Math.min(210, w - 254);
        int sx = header == 46 ? x + 12 : x + w - sw - 110;
        search = addRenderableWidget(new EditBox(font, sx, y + header - 20, sw, 12, Component.literal("Поиск")));
        search.setBordered(false);
        search.setTextColor(PAPER);
        search.setMaxLength(80);
        search.setHint(Component.literal(sw >= 140 ? "Поиск по справочнику" : "Поиск"));
        search.setValue(query);
        search.setResponder(value -> {
            query = value;
            reading = false;
            page.scroll = articles.scroll = 0;
            layout();
        });
        layout();
    }

    private void select(Article next, boolean remember, boolean clear) {
        if (remember && !next.equals(current)) {
            if (history.size() >= 64) history.removeLast();
            history.push(current.id());
        }
        if (clear && !query.isEmpty()) search.setValue("");
        if (clear || !current.category().equals(next.category())) articles.scroll = 0;
        current = next;
        reading = true;
        page.scroll = 0;
        setFocused(null);
        layout();
    }

    private void chooseCategory(Category c) {
        select(book.search(c.id(), "").get(0), true, true);
        reading = false;
        articles.scroll = 0;
        layout();
    }

    private void layout() {
        focus = -1;
        controls.clear();
        lines.clear();
        frame.bounds(x, y, w, h);
        int top = y + header, body = h - header - 26;
        int cw = Math.min(175, Math.max(108, compact ? w * 39 / 100 : w / 4));
        int aw = compact ? w - cw : Math.min(215, w * 29 / 100);
        boolean showList = !compact || !reading;
        boolean showPage = !compact || reading;
        categories.bounds(x, top, showList ? cw : 0, body);
        articles.bounds(x + cw, top, showList ? aw : 0, body);
        page.bounds(compact ? x : x + cw + aw, top, showPage ? compact ? w : w - cw - aw : 0, body);
        results = book.search(current.category(), query);
        boolean filtering = !Handbook.normalize(query).isEmpty();
        Article preview = results.contains(current) ? current : results.isEmpty() ? null : results.get(0);

        control(frame, search.getX() - x + search.getWidth() + 2, header - 25, 16, 18, "×", () -> {
            search.setValue("");
            setFocused(search);
        });
        control(frame, w - 81, header == 46 ? 3 : 7, 74, 18, "← Назад", this::onClose);
        if (showList) {
            int cy = label(categories, "РАЗДЕЛЫ", 9, MUTED) + 4;
            for (var c : book.categories) {
                int count = book.search(c.id(), "").size();
                var title = wrap(c.title(), cw - 51);
                int ch = Math.max(24, 9 + 10 * title.size());
                Control row = new Control(categories, 4, cy, cw - 9, ch, title, "", icon(c.icon()), count,
                        !filtering && current.category().equals(c.id()), () -> chooseCategory(c));
                controls.add(row);
                cy += ch + 2;
            }
            categories.finish(cy + 4);
            var category = book.categories.stream().filter(c -> c.id().equals(current.category())).findFirst().orElseThrow();
            int ay = label(articles, filtering ? "Найдено · " + results.size() : category.title(), 9, OLIVE) + 5;
            if (results.isEmpty()) ay = label(articles, "Ничего не найдено. Измени запрос или очисти поиск.", ay, MUTED);
            for (var a : results) {
                var title = wrap(a.title(), aw - 26);
                int ah = 23 + title.size() * 10;
                String summary = font.width(a.summary()) <= aw - 25 ? a.summary()
                        : font.plainSubstrByWidth(a.summary(), aw - 33) + "…";
                controls.add(new Control(articles, 5, ay, aw - 11, ah, title, summary, null, 0,
                        a == preview, () -> select(a, true, false)));
                ay += ah + 4;
            }
            articles.finish(ay + 2);
        }
        if (showPage && preview != null) buildPage(preview);
        else page.finish(0);
        if (compact && reading) {
            control(frame, 7, h - 22, 85, 18, "← К статьям", () -> {
                reading = false;
                layout();
            });
        }
        if (!history.isEmpty()) control(frame, w - 126, h - 22, 119, 18, "← Назад по статьям",
                () -> select(book.article(history.pop()), false, true));
    }

    private void buildPage(Article article) {
        var category = book.categories.stream().filter(c -> c.id().equals(article.category())).findFirst().orElseThrow();
        int py = label(page, category.title(), 11, GOLD) + 4;
        py = label(page, article.title(), py, PAPER, true) + 4;
        py = label(page, article.summary(), py, OLIVE) + 6;
        lines.add(new Line(page, py, null, LINE));
        py += 10;
        for (String paragraph : article.paragraphs()) py = label(page, paragraph, py, 0xffdce3d6) + 8;
        if (!article.related().isEmpty()) {
            lines.add(new Line(page, py, null, LINE));
            py = label(page, "СВЯЗАННЫЕ СТАТЬИ", py + 9, MUTED) + 4;
            for (String id : article.related()) {
                var next = book.article(id);
                var title = wrap("› " + next.title(), page.w - 35);
                int rh = 9 + 10 * title.size();
                controls.add(new Control(page, 10, py, page.w - 20, rh, title, "", null, 0, false,
                        () -> select(next, true, true)));
                py += rh + 3;
            }
        }
        page.finish(py + 10);
    }

    private int label(Pane pane, String text, int top, int color) {
        return label(pane, text, top, color, false);
    }

    private int label(Pane pane, String text, int top, int color, boolean bold) {
        Component value = Component.literal(text).withStyle(style -> style.withBold(bold));
        for (var line : font.split(value, pane.w - 24)) {
            lines.add(new Line(pane, top, line, color));
            top += 12;
        }
        return top;
    }

    private List<FormattedCharSequence> wrap(String title, int width) {
        return font.split(Component.literal(title), width);
    }

    private void control(Pane pane, int left, int top, int width, int height, String title, Runnable action) {
        controls.add(new Control(pane, left, top, width, height, wrap(title, width - 7), "", null, 0, false, action));
    }

    private static ItemStack icon(String id) {
        return new ItemStack(switch (id) {
            case "coins" -> Items.GOLD_NUGGET;
            case "box" -> Items.CHEST;
            case "medical" -> Items.POTION;
            case "run" -> Items.LEATHER_BOOTS;
            case "clipboard" -> Items.WRITABLE_BOOK;
            case "lock" -> Items.IRON_DOOR;
            case "radio" -> Items.LIGHTNING_ROD;
            default -> Items.COMPASS;
        });
    }

    @Override public void render(GuiGraphics g, int mx, int my, float partialTick) {
        g.fill(0, 0, width, height, 0xc108100e);
        g.fill(x - 2, y - 2, x + w + 2, y + h + 2, 0xaa060a09);
        g.fill(x, y, x + w, y + h, 0xf0222c29);
        g.renderOutline(x, y, w, h, 0xff697c69);
        HandbookClient.notebook(g, x + 10, y + (header == 46 ? 6 : 10));
        int titleY = y + (header == 46 ? 8 : 12);
        if (w >= 520) {
            g.drawString(font, "UTOPIA  /  ПОЛЕВОЙ АРХИВ", x + 28, y + 5, OLIVE, false);
            titleY = y + 17;
        }
        g.drawString(font, title, x + 28, titleY, PAPER, false);
        int sx = search.getX() - 4, sy = search.getY() - 5;
        g.fill(sx, sy, sx + search.getWidth() + 6, sy + 18, 0xff101918);
        g.renderOutline(sx, sy, search.getWidth() + 6, 18, search.isFocused() ? OLIVE : LINE);
        drawPane(g, categories, 0xff1b2823, mx, my);
        drawPane(g, articles, 0xff16211e, mx, my);
        drawPane(g, page, 0xff1b2622, mx, my);
        if (results.isEmpty() && page.w > 0) g.drawCenteredString(font, "Попробуй другое слово", page.x + page.w / 2,
                page.y + page.h / 2, MUTED);
        g.fill(x + 1, y + header - 1, x + w - 1, y + header, LINE);
        g.fill(x + 1, y + h - 26, x + w - 1, y + h - 25, LINE);
        if (!compact || !reading) g.drawString(font, w >= 400 ? "Esc  Инвентарь    Ctrl+F  Поиск" : "Ctrl+F  Поиск",
                x + 10, y + h - 17, MUTED, false);
        if (w >= 535) g.drawCenteredString(font, book.categories.size() + " разделов  /  " + book.articles.size()
                + " статей", x + w / 2 + 20, y + h - 17, OLIVE);
        drawControls(g, frame, mx, my);
        super.render(g, mx, my, partialTick);
    }

    private void drawPane(GuiGraphics g, Pane pane, int background, int mx, int my) {
        if (pane.w == 0) return;
        g.fill(pane.x + 1, pane.y, pane.x + pane.w - 1, pane.y + pane.h, background);
        g.enableScissor(pane.x, pane.y, pane.x + pane.w, pane.y + pane.h);
        for (Line l : lines) {
            int top = pane.y + l.top - pane.scroll;
            if (l.pane != pane || top + 10 < pane.y || top >= pane.y + pane.h) continue;
            if (l.text == null) g.fill(pane.x + 11, top, pane.x + pane.w - 11, top + 1, l.color);
            else g.drawString(font, l.text, pane.x + 11, top, l.color, false);
        }
        drawControls(g, pane, mx, my);
        if (pane.max > 0) {
            int size = Math.max(10, pane.h * pane.h / (pane.max + pane.h));
            int top = pane.y + pane.scroll * (pane.h - size) / pane.max;
            g.fill(pane.x + pane.w - 3, top, pane.x + pane.w - 1, top + size, 0xff819775);
        }
        g.disableScissor();
    }

    private void drawControls(GuiGraphics g, Pane pane, int mx, int my) {
        for (int i = 0; i < controls.size(); i++) {
            Control c = controls.get(i);
            int top = pane.y + c.top - pane.scroll;
            if (c.pane != pane || top + c.h <= pane.y || top >= pane.y + pane.h) continue;
            int left = pane.x + c.left;
            boolean hot = focus == i || c.hit(mx, my);
            g.fill(left, top, left + c.w, top + c.h, hot ? 0xff405347 : c.selected ? 0xff33453a : 0xff24302a);
            if (hot || c.selected || pane != categories)
                g.renderOutline(left, top, c.w, c.h, hot ? GOLD : c.selected ? 0xff819675 : LINE);
            if (c.selected) g.fill(left, top, left + 2, top + c.h, OLIVE);
            int tx = left + 6;
            if (c.icon != null) {
                g.renderItem(c.icon, left + 5, top + c.h / 2 - 8);
                String count = Integer.toString(c.count);
                g.drawString(font, count, left + c.w - font.width(count) - 5, top + c.h / 2 - 4, OLIVE, false);
                tx += 19;
            }
            int ty = top + (c.h - c.title.size() * 10 - (c.summary.isEmpty() ? 0 : 12)) / 2 + 1;
            for (var line : c.title) {
                g.drawString(font, line, tx, ty, hot || c.selected ? PAPER : 0xffc7d6c6, false);
                ty += 10;
            }
            if (!c.summary.isEmpty()) {
                g.drawString(font, c.summary, tx, ty + 2, MUTED, false);
            }
        }
    }

    @Override public boolean mouseScrolled(double mx, double my, double delta) {
        for (var pane : List.of(categories, articles, page)) {
            if (pane.contains(mx, my)) pane.scrollBy((int) Math.round(-delta * 30));
        }
        return true;
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        focus = -1;
        if (search.isMouseOver(mx, my)) return super.mouseClicked(mx, my, button);
        setFocused(null);
        if (button == 0) {
            for (var c : controls) if (c.hit(mx, my)) {
                c.action.run();
                return true;
            }
        }
        return true;
    }

    @Override public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
        } else if (key == GLFW.GLFW_KEY_F && hasControlDown()) {
            focus = -1;
            setFocused(search);
            search.moveCursorToEnd();
            search.setHighlightPos(0);
        } else if (key == GLFW.GLFW_KEY_TAB) {
            int step = (modifiers & GLFW.GLFW_MOD_SHIFT) != 0 ? -1 : 1;
            if (focus != -1 || search.isFocused() || step < 0)
                focus = Math.floorMod(focus + 1 + step, controls.size() + 1) - 1;
            setFocused(focus == -1 ? search : null);
            if (focus >= 0) {
                Control c = controls.get(focus);
                c.pane.reveal(c.top, c.h);
            }
        } else if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            if (focus >= 0) controls.get(focus).action.run();
            else if (!results.isEmpty()) select(results.get(0), true, false);
        } else if (key == GLFW.GLFW_KEY_PAGE_UP || key == GLFW.GLFW_KEY_PAGE_DOWN) {
            Pane target = page.w > 0 ? page : articles;
            target.scrollBy((key == GLFW.GLFW_KEY_PAGE_UP ? -1 : 1) * (target.h - 18));
        } else if (search.isFocused()) {
            return search.keyPressed(key, scanCode, modifiers);
        } else if (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN) {
            Pane target = page.w > 0 ? page : articles;
            target.scrollBy(key == GLFW.GLFW_KEY_UP ? -18 : 18);
        } else return false;
        return true;
    }

    private record Line(Pane pane, int top, FormattedCharSequence text, int color) {}
    private record Control(Pane pane, int left, int top, int w, int h, List<FormattedCharSequence> title, String summary,
                           ItemStack icon, int count, boolean selected, Runnable action) {
        boolean hit(double mx, double my) {
            int px = pane.x + left, py = pane.y + top - pane.scroll;
            return pane.contains(mx, my) && mx >= px && mx < px + w && my >= py && my < py + h;
        }
    }

    private static final class Pane {
        int x, y, w, h, max, scroll;
        void bounds(int x, int y, int w, int h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
        void finish(int total) {
            max = Math.max(0, total - h);
            scrollBy(0);
        }
        void scrollBy(int delta) { scroll = Math.max(0, Math.min(max, scroll + delta)); }
        void reveal(int top, int height) {
            if (top < scroll) scrollBy(top - scroll);
            else if (top + height > scroll + h) scrollBy(top + height - scroll - h);
        }
    }
}
