package com.makar.utopia.shop.client;

import com.makar.utopia.shop.Shop;
import com.makar.utopia.shop.Conversation;
import com.makar.utopia.client.ContractPanel;
import com.makar.utopia.shop.ShopMenu;
import com.makar.utopia.shop.ShopNetwork;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class ShopScreen extends AbstractContainerScreen<ShopMenu> {
    private static final int PANEL = 0xff191e1b;
    private static final int SURFACE = 0xff262d26;
    private static final int SELECTED = 0xff374334;
    private static final int LINE = 0xff455043;
    private static final int ACCENT = 0xffd9bb78;
    private static final int TEXT = 0xffedf0e7;
    private static final int MUTED = 0xffaeb9a8;
    private static final int ERROR = 0xfff0a58b;
    private static final int MODE_Y = 24;
    private static final int CATEGORY_Y = 47;
    private static final int ROW_HEIGHT = 19;
    private static final int MAX_VISIBLE_ROWS = 6;
    private static final int INFO_LINES = 4;
    private final boolean medical;
    private final ContractPanel contracts;
    private final int trader;
    private boolean journal;
    private final DialoguePanel dialogue;
    private boolean talking;
    private DocumentView document;
    private final Map<ItemStack,Component> names = new java.util.IdentityHashMap<>();
    private final Map<ItemStack,List<Component>> tooltips = new java.util.IdentityHashMap<>();
    private final Map<Integer, List<FormattedCharSequence>> descriptions = new HashMap<>();
    private int infoPage;
    private boolean sell;
    private int scroll;
    private ShopMenu.Category category = ShopMenu.Category.GEAR;
    private int purchaseId = -1;
    private int selected = -1;
    private long revision;
    private int amount = 1;
    private long sequence;
    private long pending;
    private long nextSubmitTime;
    private ShopMenu.Result feedback = ShopMenu.Result.NONE;
    private ShopMenu.Snapshot view;

    ShopScreen(ShopMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        medical = title.getContents() instanceof TranslatableContents contents
                && contents.getKey().equals(Shop.Station.MEDICAL.titleKey());
        trader = medical ? 1 : title.getContents() instanceof TranslatableContents t
                && t.getKey().equals(Shop.Station.MARKET.titleKey()) ? 2 : 0;
        contracts = new ContractPanel(trader);
        dialogue = new DialoguePanel(menu,trader);
        talking = !menu.quickTrade();
    }

    void read(Conversation.Reading reading) {
        if (talking) document = new DocumentView(reading);
    }

    private void navigate(DialoguePanel.Action action) {
        if (action == DialoguePanel.Action.NONE) return;
        if (action == DialoguePanel.Action.CLOSE) { onClose(); return; }
        talking = false;
        journal = action == DialoguePanel.Action.JOBS;
        sell = false;
        scroll = 0;
        feedback = ShopMenu.Result.NONE;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (document != null) {
            if (document.key(key)) document=null;
            return true;
        }
        if (talking) {
            navigate(dialogue.key(key));
            return true;
        }
        return super.keyPressed(key,scan,mods);
    }

    @Override
    protected void init() {
        imageWidth = Math.min(336, width - 12);
        imageHeight = Math.min(276, height - 12);
        descriptions.clear(); names.clear(); tooltips.clear();
        infoPage = 0;
        super.init();
        if (view != null) clampScroll();
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("shop.utopia." + key, args);
    }

    private void updateView() {
        var page=menu.page();
        if (page!=null && page.revision()!=seenPage) {
            seenPage=page.revision();
            if (page.view()!=Conversation.View.STAY) {
                talking=page.view()==Conversation.View.TALK;
                journal=false;
                sell=page.view()==Conversation.View.SELL;
                scroll=0;
            }
        }
        ShopMenu.Snapshot incoming = menu.view();
        if (incoming == null || incoming == view) return;
        var previousPurchase=view==null || purchaseId<0?null:purchaseSelection();
        view = incoming;
        names.clear(); tooltips.clear();
        descriptions.keySet().removeIf(id->id>=256);
        if (previousPurchase!=null && previousPurchase.used()) {
            var current=purchaseSelection();
            if (current==null || current.quote()!=previousPurchase.quote()) { purchaseId=-1; infoPage=0; }
        }
        if (pending != 0 && incoming.reply() == pending) {
            pending = 0;
            feedback = incoming.result();
            if (feedback == ShopMenu.Result.SOLD) selected = -1;
        }
        if (selected >= 0 && selection() == null) {
            selected = -1;
            if (pending == 0) feedback = ShopMenu.Result.CHANGED;
        }
        if (purchaseId>=0 && purchaseSelection()==null) {
            purchaseId=-1;
            infoPage=0;
        }
        clampScroll();
    }

    private int seenPage;

    private ShopMenu.Row selection() {
        if (view == null) return null;
        for (ShopMenu.Row row : view.rows()) {
            if (row.slot() == selected && row.revision() == revision) return row;
        }
        return null;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        updateView();
        renderBackground(graphics);
        if (document != null) {
            document.draw(graphics,width,height,mouseX,mouseY);
            return;
        }
        if (talking) {
            dialogue.draw(graphics,width,height,mouseX,mouseY);
            return;
        }
        super.render(graphics, mouseX, mouseY, delta);
        if (journal) return;
        ItemStack hovered = hoveredIcon(mouseX, mouseY);
        if (!hovered.isEmpty()) graphics.renderComponentTooltip(font,
                tooltips.computeIfAbsent(hovered,this::shopTooltip),mouseX,mouseY);
    }

    private List<Component> shopTooltip(ItemStack icon) {
        var lines=new java.util.ArrayList<Component>();
        lines.add(names.computeIfAbsent(icon,ProductDescription::name));
        // Keep gameplay details, even with F3+H, without the debug ID and NBT footer.
        var normal=icon.getTooltipLines(minecraft.player,net.minecraft.world.item.TooltipFlag.Default.NORMAL);
        for (int i=1;i<normal.size();i++) {
            var line=normal.get(i);
            if (ProductDescription.readable(line.getString())) lines.add(line);
        }
        if (icon.getMaxDamage()>0) lines.add(Component.translatable("item.durability",
                icon.getMaxDamage()-icon.getDamageValue(),icon.getMaxDamage()));
        if (sell && ProductDescription.plate(icon) && view.rows().stream()
                .anyMatch(r->r.icon()==icon && r.restriction()==ShopMenu.Result.NO_VALUE))
            lines.add(label("plate_minimum").copy().withStyle(net.minecraft.ChatFormatting.RED));
        if (sell && !net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(icon.getItem()).getNamespace().equals("tacz")) {
            var description=ProductDescription.describe(icon);
            if (lines.stream().noneMatch(line->line.getString().equals(description.getString()))) lines.add(description);
        }
        return lines;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float delta, int mouseX, int mouseY) {
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, PANEL);
        graphics.renderOutline(leftPos, topPos, imageWidth, imageHeight, LINE);
        graphics.fill(leftPos + 1, topPos + 1, leftPos + imageWidth - 1, topPos + 3, ACCENT);
        text(graphics, title, leftPos + 12, topPos + 10, 102, TEXT);
        text(graphics,Component.literal(ContractPanel.rank(trader)),leftPos+116,topPos+10,imageWidth-204,MUTED);
        Component balance = label("balance", view == null ? "…" : Shop.dollars(view.cents()));
        right(graphics, balance, leftPos + imageWidth - 12, topPos + 10, imageWidth / 2, ACCENT);
        int tab = (imageWidth - 24) / 4;
        int start = leftPos + 12, y = topPos + MODE_Y;
        button(graphics,label("buy"),start,y,tab-2,!journal && !sell,true,mouseX,mouseY);
        button(graphics,label("sell"),start+tab,y,tab-2,!journal && sell,true,mouseX,mouseY);
        button(graphics,Component.literal("Контракты"),start+2*tab,y,tab-2,journal,pending==0,mouseX,mouseY);
        button(graphics,Component.literal("Разговор"),start+3*tab,y,tab-2,false,pending==0,mouseX,mouseY);
        if (journal) {
            contracts.draw(graphics,leftPos+10,topPos+49,imageWidth-20,imageHeight-54);
            return;
        }
        if (view != null) {
            com.makar.utopia.client.TutorialClient.shopOpened(trader);
            if (sell) renderSales(graphics, mouseX, mouseY);
            else renderPurchase(graphics, mouseX, mouseY);
            if (!hasFeedback() && (sell ? selection()==null : purchaseSelection()==null)) {
                String hint=com.makar.utopia.client.TutorialClient.shopHint(sell);
                if (!hint.isEmpty()) text(graphics,Component.literal(hint),leftPos+12,bottomButtonY()-13,imageWidth-24,ACCENT);
            }
        }
        if (hasFeedback()) {
            Component status = pending > 0 ? label("pending") : Component.translatable(feedback.key());
            int color = feedback == ShopMenu.Result.BOUGHT || feedback == ShopMenu.Result.SOLD || pending > 0 ? ACCENT : ERROR;
            text(graphics, status, leftPos + 12, bottomButtonY() - 13, imageWidth - 24, color);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) { }

    private void renderPurchase(GuiGraphics graphics, int mouseX, int mouseY) {
        int x = leftPos + 12;
        int w = imageWidth - 24;
        if (medical) {
            text(graphics, label("category.medicine"), x + 4, topPos + CATEGORY_Y + 2, w - 8, ACCENT);
        } else {
            for (ShopMenu.Category tab : ShopMenu.Category.values()) {
                int left = categoryX(tab.ordinal(), w);
                int tabWidth = categoryX(tab.ordinal() + 1, w) - left - 2;
                button(graphics, Component.translatable(tab.key()), x + left, topPos + CATEGORY_Y, tabWidth,
                        tab == category, true, mouseX, mouseY);
            }
        }
        List<ShopMenu.Purchase> items = purchases();
        if (items.isEmpty()) text(graphics, label("empty_category"), x + 4, listY() + 8, w - 8, MUTED);
        for (int i = 0; i < visibleRows() && scroll + i < items.size(); i++) {
            var item = items.get(scroll + i);
            int rowY=listY()+i*ROW_HEIGHT;
            drawRow(graphics,x,rowY,w,mouseX,mouseY,item.id()==purchaseId,item.icon(),item.count()+"×"+item.lots(),item.cents());
            if (item.normal()>0) {
                int bar=Math.min(w-8,(int)((long)(w-8)*item.units()/item.normal()));
                graphics.fill(x+4,rowY+ROW_HEIGHT-3,x+w-4,rowY+ROW_HEIGHT-1,LINE);
                if (bar>0) graphics.fill(x+4,rowY+ROW_HEIGHT-3,x+4+bar,rowY+ROW_HEIGHT-1,stockColor(item));
                else graphics.fill(x+4,rowY+ROW_HEIGHT-3,x+12,rowY+ROW_HEIGHT-1,ERROR);
            }
        }
        scrollbar(graphics, x + w, items.size());
        var selected = purchaseSelection();
        renderInfo(graphics, selected, x, w);
        if (selected == null) return;
        if (!hasFeedback() && selected.status() != ShopMenu.Result.NONE) {
            text(graphics, Component.translatable(selected.status().key()), x, bottomButtonY() - 13, w, ERROR);
        }
        button(graphics, selected.lots()==0?label(selected.normal()==0?"stock.personal_limit":stockKey(selected)):label("buy_for", Shop.dollars(selected.cents())), x, bottomButtonY(), Math.min(w, 152),
                false, canSubmit() && selected.status() == ShopMenu.Result.NONE, mouseX, mouseY);
    }

    private List<FormattedCharSequence> description(ShopMenu.Purchase item) {
        return descriptions.computeIfAbsent(item.id(), ignored ->
                font.split(ProductDescription.describe(item.icon()), imageWidth - 36));
    }

    private int pages(ShopMenu.Purchase item) {
        return (item.normal()>0?1:0)+Math.max(1, (description(item).size() + INFO_LINES - 1) / INFO_LINES);
    }

    private void renderInfo(GuiGraphics graphics, ShopMenu.Purchase item, int x, int w) {
        int y = infoY();
        graphics.fill(x, y, x + w, y + 56, SURFACE);
        if (item == null) {
            text(graphics, label("info.select"), x + 6, y + 6, w - 12, MUTED);
            return;
        }
        int pages = pages(item);
        Component stock=item.used()?label("used.lot",item.count()):item.normal()==0?label(item.lots()>0?"stock.personal_ready":"stock.personal_limit"):
                Component.empty().append(label(stockKey(item))).append(" • ").append(label("used.standard",item.units(),item.normal(),item.lots(),item.count()));
        text(graphics,stock,x+6,y+5,w-(pages>1?64:12),stockColor(item));
        if (pages > 1) right(graphics, Component.literal((infoPage + 1) + "/" + pages + "  >"),
                x + w - 6, y + 5, 52, ACCENT);
        if (item.used() && infoPage==0) {
            var icon=item.icon();
            text(graphics,label("used.original"),x+6,y+17,w-12,ACCENT);
            var tag=icon.getTag();
            Component condition=icon.getMaxDamage()>0?label("used.durability",Math.max(0,icon.getMaxDamage()-icon.getDamageValue()),icon.getMaxDamage()):label("used.condition");
            if (tag!=null && tag.contains("PlateDurability",99)) condition=label("used.plate",String.format(java.util.Locale.ROOT,"%.1f",tag.getFloat("PlateDurability")));
            else if (item.category()==ShopMenu.Category.WEAPONS && tag!=null) condition=label("used.ammo",(long)Math.max(0,tag.getInt("GunCurrentAmmoCount"))+(tag.getBoolean("HasBulletInBarrel")?1:0));
            text(graphics,condition,x+6,y+26,w-12,TEXT);
            text(graphics,label("used.free_slot"),x+6,y+35,w-12,MUTED);
            text(graphics,label("used.preview"),x+6,y+44,w-12,MUTED);
            return;
        }
        if (item.normal()>0 && infoPage==0) {
            text(graphics,item.pending()>0?label("logistics.intake",item.pending(),eta(item.intakeMinutes())):label("logistics.no_intake"),x+6,y+17,w-12,MUTED);
            text(graphics,item.planned()>0?label(item.delayed()?"logistics.delayed":"logistics.import",item.planned(),eta(item.supplyMinutes())):label("logistics.no_import"),x+6,y+26,w-12,ACCENT);
            text(graphics,item.reason()==0?label("logistics.no_movement"):label("logistics.last",label("logistics.reason."+item.reason()),item.moved()),x+6,y+35,w-12,TEXT);
            text(graphics,label("logistics.prices"),x+6,y+44,w-12,MUTED);
            return;
        }
        var lines = description(item);
        int start = (infoPage-(item.normal()>0?1:0)) * INFO_LINES;
        for (int i = 0; i < INFO_LINES && start + i < lines.size(); i++) {
            graphics.drawString(font, lines.get(start + i), x + 6, y + 17 + 9 * i, TEXT, false);
        }
    }

    private static Component eta(int minutes) {
        return minutes==0?label("logistics.due"):label("logistics.minutes",minutes);
    }
    private static String stockKey(ShopMenu.Purchase p) {
        if (p.used()) return "used.available";
        if (p.lots()==0) return p.units()>0?"stock.no_pack":"stock.none";
        if (p.normal()==0) return "stock.personal_ready";
        long percent=(long)p.units()*100/p.normal();
        return percent<30?"stock.shortage":percent<60?"stock.low":percent>120?"stock.surplus":"stock.normal";
    }
    private static int stockColor(ShopMenu.Purchase p) {
        return switch (stockKey(p)) {
            case "stock.none","stock.no_pack","stock.shortage" -> ERROR;
            case "stock.low" -> ACCENT;
            default -> 0xff9fca91;
        };
    }
    private void renderSales(GuiGraphics graphics, int mouseX, int mouseY) {
        int x = leftPos + 12;
        int w = imageWidth - 24;
        List<ShopMenu.Row> rows = view.rows();
        if (rows.isEmpty()) text(graphics, label("empty"), x + 4, listY() + 8, w - 8, MUTED);
        else right(graphics, label("per_item"), x + w - 5, listY() - 11, 64, MUTED);
        for (int i = 0; i < visibleRows() && scroll + i < rows.size(); i++) {
            ShopMenu.Row row = rows.get(scroll + i);
            drawRow(graphics, x, listY() + i * ROW_HEIGHT, w, mouseX, mouseY, row.slot() == selected,
                    row.icon(), row.count(), row.unitCents());
        }
        scrollbar(graphics, x + w, rows.size());
        ShopMenu.Row row = selection();
        if (row == null) return;
        if (!hasFeedback()) {
            boolean blocked=row.restriction()!=ShopMenu.Result.NONE;
            Component detail=row.restriction()==ShopMenu.Result.NO_VALUE && ProductDescription.plate(row.icon())
                    ?label("plate_minimum"):blocked?Component.translatable(row.restriction().key()):row.gun()?label("gun_rounds"):row.normal()>0
                    ?label("logistics.sell",row.stock(),row.capacity(),row.maxSale()):label("stock.redemption");
            text(graphics,detail,x,bottomButtonY()-13,w,blocked?ERROR:MUTED);
        }
        int y = bottomButtonY();
        boolean enabled = pending == 0 && row.maxSale()>0;
        amount=Math.max(1,Math.min(amount,row.maxSale()));
        button(graphics, Component.literal("1"), x, y, 18, false, enabled, mouseX, mouseY);
        button(graphics, Component.literal("−"), x + 21, y, 16, false, enabled && amount > 1, mouseX, mouseY);
        text(graphics, Component.literal(Integer.toString(amount)), x + 41, y + 6, 25, TEXT);
        button(graphics, Component.literal("+"), x + 62, y, 16, false, enabled && amount < row.maxSale(), mouseX, mouseY);
        button(graphics, label("all"), x + 81, y, 31, false, enabled, mouseX, mouseY);
        int saleWidth = Math.min(134, w - 117);
        button(graphics, label("sell_for", Shop.dollars(row.total(amount))), x + w - saleWidth, y, saleWidth,
                false, canSubmit() && row.restriction() == ShopMenu.Result.NONE, mouseX, mouseY);
    }

    private void drawRow(GuiGraphics graphics, int x, int y, int w, int mouseX, int mouseY, boolean selected,
                         ItemStack icon, int count, long cents) {
        drawRow(graphics,x,y,w,mouseX,mouseY,selected,icon,"×"+count,cents);
    }
    private void drawRow(GuiGraphics graphics, int x, int y, int w, int mouseX, int mouseY, boolean selected,
                         ItemStack icon, String count, long cents) {
        boolean active = selected || inside(mouseX, mouseY, x, y, w, ROW_HEIGHT - 2);
        graphics.fill(x, y, x + w, y + ROW_HEIGHT - 2, active ? SELECTED : SURFACE);
        if (selected) graphics.fill(x, y, x + 2, y + ROW_HEIGHT - 2, ACCENT);
        graphics.renderItem(icon, x + 5, y + 1);
        text(graphics, names.computeIfAbsent(icon,ProductDescription::name), x + 27, y + 5, w - 118, TEXT);
        right(graphics, Component.literal(count), x + w - 56, y + 5, 36, MUTED);
        right(graphics, Component.literal(Shop.dollars(cents)), x + w - 5, y + 5, 50, ACCENT);
    }

    private void scrollbar(GuiGraphics graphics, int x, int count) {
        if (count <= visibleRows()) return;
        int track = visibleRows() * ROW_HEIGHT - 2;
        int bar = Math.max(3, track * visibleRows() / count);
        int y = listY() + (track - bar) * scroll / (count - visibleRows());
        graphics.fill(x + 3, listY(), x + 5, listY() + track, LINE);
        graphics.fill(x + 3, y, x + 5, y + bar, ACCENT);
    }

    private void button(GuiGraphics graphics, Component label, int x, int y, int w, boolean selected,
                        boolean enabled, int mouseX, int mouseY) {
        boolean hover = enabled && inside(mouseX, mouseY, x, y, w, 20);
        graphics.fill(x, y, x + w, y + 20, selected || hover ? SELECTED : SURFACE);
        graphics.renderOutline(x, y, w, 20, selected ? ACCENT : LINE);
        String title = font.plainSubstrByWidth(label.getString(), w - 6);
        graphics.drawString(font, title, x + (w - font.width(title)) / 2, y + 6, enabled ? TEXT : MUTED, false);
    }

    private void text(GuiGraphics graphics, Component value, int x, int y, int width, int color) {
        graphics.drawString(font, font.plainSubstrByWidth(value.getString(), Math.max(0, width)), x, y, color, false);
    }

    private void right(GuiGraphics graphics, Component value, int x, int y, int width, int color) {
        String text = font.plainSubstrByWidth(value.getString(), width);
        graphics.drawString(font, text, x - font.width(text), y, color, false);
    }

    private ItemStack hoveredIcon(int mouseX, int mouseY) {
        if (view == null) return ItemStack.EMPTY;
        int x = leftPos + 12;
        int i = mouseY - listY();
        if (i < 0 || i >= visibleRows() * ROW_HEIGHT || mouseX < x || mouseX >= x + 24) return ItemStack.EMPTY;
        int index = scroll + i / ROW_HEIGHT;
        if (sell) return index < view.rows().size() ? view.rows().get(index).icon() : ItemStack.EMPTY;
        var items = purchases();
        return index < items.size() ? items.get(index).icon() : ItemStack.EMPTY;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (document != null) {
            if (button==0 && document.click(mouseX,mouseY)) document=null;
            return true;
        }
        if (talking) {
            if (button==0) navigate(dialogue.click(mouseX,mouseY));
            return true;
        }
        if (button != 0) return super.mouseClicked(mouseX, mouseY, button);
        updateView();
        int x = leftPos + 12;
        int w = imageWidth - 24;
        int y = bottomButtonY();
        int tabWidth = w/4;
        if (inside(mouseX,mouseY,x,topPos+MODE_Y,tabWidth*4,20)) {
            if (pending!=0) return true;
            int mode = (int)(mouseX-x)/tabWidth;
            talking = mode==3;
            if (talking && menu.page()!=null)
                ShopNetwork.choose(new Conversation.Selection(menu.containerId,menu.session(),menu.page().revision(),-2));
            journal = mode==2;
            if (mode<2) {
                if (sell != (mode==1)) scroll=0;
                sell=mode==1;
            }
            return true;
        }
        if (journal) {
            var subject=contracts.click((int)mouseX-leftPos-10,(int)mouseY-topPos-49);
            if (subject!=null && menu.page()!=null) {
                talking=true;
                journal=false;
                int action=com.makar.utopia.shop.QuestType.of(subject.id())==com.makar.utopia.shop.QuestType.TRUST?-3:-2;
                ShopNetwork.choose(new Conversation.Selection(menu.containerId,menu.session(),menu.page().revision(),action));
            }
            return true;
        }
        if (view == null || pending != 0) return true;
        if (!sell) {
            if (inside(mouseX, mouseY, x, infoY(), w, 56)) {
                var item = purchaseSelection();
                if (item != null) infoPage = (infoPage + 1) % pages(item);
                return true;
            }
            if (!medical) {
                for (ShopMenu.Category tab : ShopMenu.Category.values()) {
                    int left = categoryX(tab.ordinal(), w);
                    if (inside(mouseX, mouseY, x + left, topPos + CATEGORY_Y, categoryX(tab.ordinal() + 1, w) - left - 2, 20)) {
                        if (category != tab) {
                            category = tab;
                            scroll = 0;
                            purchaseId = -1;
                            feedback = ShopMenu.Result.NONE;
                        }
                        return true;
                    }
                }
            }
            if (inside(mouseX, mouseY, x, listY(), w, visibleRows() * ROW_HEIGHT)) {
                var items = purchases();
                int index = scroll + (int) (mouseY - listY()) / ROW_HEIGHT;
                if (index < items.size()) {
                    purchaseId = items.get(index).id();
                    infoPage = 0;
                    feedback = ShopMenu.Result.NONE;
                }
                return true;
            }
            var purchase = purchaseSelection();
            if (purchase != null && inside(mouseX, mouseY, x, y, Math.min(w, 152), 20)
                    && purchase.status() == ShopMenu.Result.NONE) {
                send(true, purchase.id(), 1, purchase.quote());
            }
            return true;
        }
        if (inside(mouseX, mouseY, x, listY(), w, visibleRows() * ROW_HEIGHT)) {
            int index = scroll + (int) (mouseY - listY()) / ROW_HEIGHT;
            if (index < view.rows().size()) {
                var row = view.rows().get(index);
                selected = row.slot();
                revision = row.revision();
                amount = 1;
                feedback = ShopMenu.Result.NONE;
            }
            return true;
        }
        var row = selection();
        if (row != null) {
            int saleWidth = Math.min(134, w - 117);
            if (inside(mouseX, mouseY, x, y, 18, 20)) amount = 1;
            else if (inside(mouseX, mouseY, x + 21, y, 16, 20)) amount = Math.max(1, amount - 1);
            else if (inside(mouseX, mouseY, x + 62, y, 16, 20)) amount = Math.max(1,Math.min(row.maxSale(), amount + 1));
            else if (inside(mouseX, mouseY, x + 81, y, 31, 20)) amount = Math.max(1,row.maxSale());
            else if (inside(mouseX, mouseY, x + w - saleWidth, y, saleWidth, 20)
                    && row.restriction() == ShopMenu.Result.NONE && amount<=row.maxSale()) send(false, row.slot(), amount, row.revision());
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (document != null) { document.scroll(delta); return true; }
        if (talking) { dialogue.scroll(delta); return true; }
        if (journal) { contracts.scroll(mouseX-leftPos-10,delta); return true; }
        if (!sell && view != null && inside(mouseX, mouseY, leftPos + 12, infoY(), imageWidth - 24, 56)) {
            var item = purchaseSelection();
            if (item != null) infoPage = Mth.clamp(infoPage - (int) Math.signum(delta), 0, pages(item) - 1);
            return true;
        }
        if (view == null || !inside(mouseX, mouseY, leftPos + 12, listY(),
                imageWidth - 18, visibleRows() * ROW_HEIGHT)) return super.mouseScrolled(mouseX, mouseY, delta);
        scroll -= (int) Math.signum(delta);
        clampScroll();
        return true;
    }

    private void send(boolean buy, int slot, int quantity, long version) {
        if (!canSubmit()) return;
        nextSubmitTime = Util.getMillis() + 450;
        pending = ++sequence;
        feedback = ShopMenu.Result.NONE;
        ShopNetwork.request(new ShopNetwork.Request(menu.containerId, menu.session(), pending, buy, slot, quantity, version));
    }

    private boolean canSubmit() {
        return pending == 0 && Util.getMillis() >= nextSubmitTime;
    }

    private List<ShopMenu.Purchase> purchases() {
        return view.catalog().stream().filter(item -> item.category() == category).toList();
    }

    private ShopMenu.Purchase purchaseSelection() {
        for (var item : view.catalog()) {
            if (item.id() == purchaseId) return item;
        }
        return null;
    }

    private void clampScroll() {
        int count = sell ? view.rows().size() : purchases().size();
        scroll = Mth.clamp(scroll, 0, Math.max(0, count - visibleRows()));
    }

    private int categoryX(int index, int width) {
        int before = 0;
        int total = 0;
        for (ShopMenu.Category tab : ShopMenu.Category.values()) {
            int space = font.width(Component.translatable(tab.key())) + 10;
            if (tab.ordinal() < index) before += space;
            total += space;
        }
        return before * width / total;
    }

    private boolean hasFeedback() { return pending > 0 || feedback != ShopMenu.Result.NONE; }
    private int listY() { return topPos + (medical || sell ? 60 : 70); }
    private int infoY() { return bottomButtonY() - 73; }
    private int bottomButtonY() { return topPos + imageHeight - 27; }
    private int visibleRows() {
        int end = sell ? bottomButtonY() - 15 : infoY() - 3;
        return Mth.clamp((end - listY()) / ROW_HEIGHT, 1, MAX_VISIBLE_ROWS);
    }

    private static boolean inside(double x, double y, int left, int top, int width, int height) {
        return x >= left && y >= top && x < left + width && y < top + height;
    }
}
