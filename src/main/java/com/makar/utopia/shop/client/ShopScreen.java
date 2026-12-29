package com.makar.utopia.shop.client;

import com.makar.utopia.shop.Shop;
import com.makar.utopia.shop.Conversation;
import com.makar.utopia.client.ContractPanel;
import com.makar.utopia.shop.ShopMenu;
import com.makar.utopia.shop.SalePackets;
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
    private static final int TOOL_WIDTH = 191;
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
    private boolean trainingTool;
    private ShopListing.Entry chosen;
    private ShopListing listing;
    private final Map<Integer,ShopMenu.Purchase> offers = new HashMap<>();
    private final java.util.Set<String> expanded = new java.util.HashSet<>();
    private List<ShopListing.Entry> entries = List.of();
    private net.minecraft.locale.Language language;
    private net.minecraft.client.gui.components.EditBox search;
    private ShopFavorites favorites;
    private boolean filtersOpen, stockOnly, affordableOnly, usedOnly;
    private ShopListing.Sort sort = ShopListing.Sort.DEFAULT;
    private Component notice;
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
        if (browsing() && key != org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            if (hasControlDown() && key == org.lwjgl.glfw.GLFW.GLFW_KEY_F) {
                search.setFocused(true);
                search.moveCursorToEnd();
                search.setHighlightPos(0);
                return true;
            }
            if (search.isFocused()) {
                if (key == 257 || key == 335 || key == 258) search.setFocused(false);
                else search.keyPressed(key,scan,mods);
                return true;
            }
        }
        return super.keyPressed(key,scan,mods);
    }

    private boolean browsing() {
        return !talking && !journal && !sell && document==null && view!=null && pending==0;
    }

    @Override
    public boolean charTyped(char character, int mods) {
        if (browsing() && search.isFocused()) return search.charTyped(character,mods);
        return super.charTyped(character,mods);
    }

    @Override
    protected void init() {
        imageWidth = Math.min(336, width - 12);
        imageHeight = Math.min(276, height - 12);
        descriptions.clear(); names.clear(); tooltips.clear();
        infoPage = 0;
        super.init();
        String query = search == null ? "" : search.getValue();
        search = new net.minecraft.client.gui.components.EditBox(font,leftPos+12,topPos+69,imageWidth-24-TOOL_WIDTH,18,label("browse.search"));
        search.setMaxLength(64);
        search.setValue(query);
        search.setHint(label("browse.search").copy().withStyle(net.minecraft.ChatFormatting.GRAY));
        search.setResponder(value -> refilter());
        if (favorites == null) {
            var server = minecraft.getCurrentServer();
            String scope = server == null ? ShopClient.LocalWorld.scope : "remote:"+server.ip.trim().toLowerCase(java.util.Locale.ROOT);
            if (scope != null) favorites = new ShopFavorites(minecraft.gameDirectory.toPath().resolve("config/utopia/favorites"),
                    minecraft.player.getUUID().toString(),scope);
        }
        if (view != null) indexCatalog();
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("shop.utopia." + key, args);
    }

    private void updateView() {
        var page=menu.page();
        if (page!=null && page.revision()!=seenPage) {
            seenPage=page.revision();
            if (page.view()!=Conversation.View.STAY) {
                search.setFocused(false);
                talking=page.view()==Conversation.View.TALK;
                journal=false;
                sell=page.view()==Conversation.View.SELL;
                scroll=0;
                if (page.view()==Conversation.View.BUY && trainingTool && chosen!=null && listing!=null)
                    scroll=Math.max(0,listing.position(chosen.id()));
            }
        }
        if (view!=null && multi) receiveQuote();
        ShopMenu.Snapshot incoming = menu.view();
        if (incoming == null) return;
        if (incoming == view) {
            if (language != net.minecraft.locale.Language.getInstance()) indexCatalog();
            return;
        }
        if (multi && view!=null && view.cents()!=incoming.cents()) quote=null;
        view = incoming;
        notice = null;
        indexCatalog();
        if (pending != 0 && incoming.reply() == pending) {
            pending = 0;
            feedback = incoming.result();
            if (feedback == ShopMenu.Result.SOLD) {
                selected=-1;
                if (multi) {
                    clearBasket();
                    feedback=ShopMenu.Result.SOLD;
                }
            }
        }
        if (multi) reconcileBasket();
        if (selected >= 0 && selection() == null) {
            selected = -1;
            if (pending == 0) feedback = ShopMenu.Result.CHANGED;
        }
        clampScroll();
    }

    private void indexCatalog() {
        language = net.minecraft.locale.Language.getInstance();
        names.clear();
        tooltips.clear();
        descriptions.clear();
        offers.clear();
        var indexed = new java.util.ArrayList<ShopListing.Entry>();
        String station = switch (trader) { case 1 -> "MEDICAL"; case 2 -> "MARKET"; default -> "HILL"; };
        for (var item : view.catalog()) {
            offers.put(item.id(),item);
            var icon = item.icon();
            var id = net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(icon.getItem());
            String field = switch (item.category()) {
                case WEAPONS -> "GunId";
                case ATTACHMENTS -> "AttachmentId";
                case AMMO -> "AmmoId";
                default -> "";
            };
            String variant = field.isEmpty() || !icon.hasTag() ? "" : icon.getTag().getString(field);
            String key = ShopListing.key(station,id.toString(),variant,item.used(),item.count());
            String display = names.computeIfAbsent(icon,ProductDescription::name).getString();
            String base = item.used() ? ProductDescription.label(id,variant,icon.getDescriptionId()).getString() : display;
            indexed.add(new ShopListing.Entry(item.id(),item.quote(),key,item.category().ordinal(),base,display,
                    item.used(),ShopListing.inStock(item.lots(),item.units(),item.count()),item.cents()));
        }
        entries = List.copyOf(indexed);
        boolean required=trader==0 && view.catalog().stream().anyMatch(item->item.status()==ShopMenu.Result.TRAINING_TOOL);
        boolean focus=required && !trainingTool;
        trainingTool=required;
        if (focus) {
            category=ShopMenu.Category.GEAR; stockOnly=affordableOnly=usedOnly=false;
            if (search!=null && !search.getValue().isBlank()) search.setValue("");
            chosen=indexed.stream().filter(e->offers.get(e.id()).icon().is(com.makar.utopia.Utopia.CROWBAR.get()))
                    .min(java.util.Comparator.comparing((ShopListing.Entry e)->offers.get(e.id()).status()!=ShopMenu.Result.NONE)
                            .thenComparing(ShopListing.Entry::used).thenComparingLong(ShopListing.Entry::cents)).orElse(null);
            if (chosen!=null && chosen.used()) expanded.add(chosen.key());
            infoPage=0;
        }
        rebuild(true);
        if (focus && chosen!=null && listing.position(chosen.id())>=0) {
            scroll=listing.position(chosen.id()); clampScroll();
        }
    }

    private void refilter() {
        scroll = 0;
        feedback = ShopMenu.Result.NONE;
        notice = null;
        rebuild(false);
    }

    private void rebuild(boolean snapshot) {
        if (view == null) return;
        var filter = new ShopListing.Filter(medical ? -1 : category.ordinal(),ShopListing.normalize(search.getValue()),
                stockOnly,affordableOnly,usedOnly,sort);
        boolean follow = snapshot && !sell && chosen!=null && listing!=null
                && listing.inWindow(chosen.id(),scroll,visibleRows());
        listing = new ShopListing(entries,filter,view.cents(),favorites==null ? java.util.Set.of() : favorites.keys(),expanded);
        if (chosen != null && !listing.retains(chosen.id(),chosen.quote(),chosen.key())) {
            chosen = null;
            infoPage = 0;
            if (snapshot && !sell && pending==0) feedback = ShopMenu.Result.CHANGED;
        } else if (follow && !listing.inWindow(chosen.id(),scroll,visibleRows())) {
            scroll = listing.position(chosen.id());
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
        if (sell && multi && view!=null && inside(mouseX,mouseY,leftPos+36,listY(),imageWidth-48,visibleRows()*ROW_HEIGHT)) {
            int index=scroll+(mouseY-listY())/ROW_HEIGHT;
            if (index<view.rows().size()) {
                var row=view.rows().get(index);
                var reason=lock(row);
                if (reason!=ShopMenu.Result.NONE) graphics.renderTooltip(font,Component.translatable(reason.key()),mouseX,mouseY);
            }
        }
        if (browsing() && browseTooltip(graphics,mouseX,mouseY)) return;
        ItemStack hovered = hoveredIcon(mouseX, mouseY);
        if (!hovered.isEmpty()) graphics.renderComponentTooltip(font,
                tooltips.computeIfAbsent(hovered,this::shopTooltip),mouseX,mouseY);
    }

    private boolean browseTooltip(GuiGraphics g, int mx, int my) {
        int x = leftPos+12;
        int tools = x+imageWidth-24-TOOL_WIDTH;
        if (inside(mx,my,tools+87,topPos+68,59,20)) {
            g.renderTooltip(font,label("browse.sort_hint"),mx,my);
            return true;
        }
        if (!inside(mx,my,x,listY(),imageWidth-24,visibleRows()*ROW_HEIGHT)) return false;
        int index = scroll+(my-listY())/ROW_HEIGHT;
        if (index>=listing.rows.size()) return false;
        var row = listing.rows.get(index);
        if (!row.child() && mx>=x+23 && mx<x+40) {
            g.renderTooltip(font,label("browse.favorite"),mx,my);
        } else if (row.group()) {
            g.renderTooltip(font,label("used.title",row.name()),mx,my);
        } else if (row.child() && mx>=x+24) {
            var item = offers.get(row.offer().id());
            Component status = item.status()==ShopMenu.Result.NONE ? label("browse.stock") : Component.translatable(item.status().key());
            g.renderComponentTooltip(font,List.of(names.get(item.icon()),condition(item),status),mx,my);
        } else return false;
        return true;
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
        Component balance = label("balance", view == null ? "…" : Shop.dollars(view.cents()));
        int balanceWidth = Math.min(imageWidth/2,font.width(balance));
        text(graphics,Component.literal(ContractPanel.rank(trader)),leftPos+116,topPos+10,imageWidth-134-balanceWidth,MUTED);
        right(graphics, balance, leftPos + imageWidth - 12, topPos + 10, imageWidth / 2, ACCENT);
        int tab = (imageWidth - 24) / 4;
        int start = leftPos + 12, y = topPos + MODE_Y;
        button(graphics,label("buy"),start,y,tab-2,!journal && !sell,true,mouseX,mouseY);
        button(graphics,label("sell"),start+tab,y,tab-2,!journal && sell,true,mouseX,mouseY);
        button(graphics,label("browse.jobs"),start+2*tab,y,tab-2,journal,pending==0,mouseX,mouseY);
        button(graphics,label("browse.talk"),start+3*tab,y,tab-2,false,pending==0,mouseX,mouseY);
        if (journal) {
            contracts.draw(graphics,leftPos+10,topPos+49,imageWidth-20,imageHeight-54);
            return;
        }
        if (view != null) {
            com.makar.utopia.client.TutorialClient.shopOpened(trader);
            if (sell) renderSales(graphics, mouseX, mouseY);
            else renderPurchase(graphics, mouseX, mouseY, delta);
            if (!(sell && multi) && !hasFeedback() && (sell ? selection()==null : purchaseSelection()==null)) {
                String hint=com.makar.utopia.client.TutorialClient.shopHint(sell);
                if (!hint.isEmpty()) text(graphics,Component.literal(hint),leftPos+12,bottomButtonY()-13,imageWidth-24,ACCENT);
            }
        }
        if (notice != null && !sell && pending==0) {
            text(graphics,notice,start,bottomButtonY()-13,imageWidth-24,ERROR);
        } else if (hasFeedback()) {
            Component status = pending > 0 ? label("pending") : Component.translatable(feedback.key());
            if (sell && multi && failedSlot>=0 && pending==0) status=label("batch.error",failedSlot+1,status);
            int color = feedback == ShopMenu.Result.BOUGHT || feedback == ShopMenu.Result.SOLD || pending > 0 ? ACCENT : ERROR;
            if (sell && multi) {
                var lines=font.split(status,imageWidth-24);
                for (int i=0;i<Math.min(2,lines.size());i++)
                    graphics.drawString(font,lines.get(i),start,bottomButtonY()-26+i*11,color,false);
            } else text(graphics, status, leftPos + 12, bottomButtonY() - 13, imageWidth - 24, color);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) { }

    private void toolbar(GuiGraphics g, int x, int w, int mx, int my, float delta) {
        int y = topPos+68;
        int left = x+w-TOOL_WIDTH;
        search.render(g,mx,my,delta);
        button(g,Component.literal("×"),left+2,y,18,false,!search.getValue().isEmpty(),mx,my);
        int active = (stockOnly?1:0)+(affordableOnly?1:0)+(usedOnly?1:0);
        button(g,label("browse.filters").copy().append(active==0?"":" "+active),left+22,y,63,filtersOpen || active>0,true,mx,my);
        button(g,label("browse.sort"+sort.ordinal()),left+87,y,59,sort!=ShopListing.Sort.DEFAULT,true,mx,my);
        button(g,label("browse.reset"),left+148,y,43,false,true,mx,my);
        int tab = w/3;
        if (filtersOpen) {
            button(g,label("browse.stock"),x,topPos+CATEGORY_Y,tab-2,stockOnly,true,mx,my);
            button(g,label("browse.afford"),x+tab,topPos+CATEGORY_Y,tab-2,affordableOnly,true,mx,my);
            button(g,label("used.available"),x+2*tab,topPos+CATEGORY_Y,tab-2,usedOnly,true,mx,my);
        } else if (medical) {
            text(g,label("category.medicine"),x+4,topPos+CATEGORY_Y+5,w-8,ACCENT);
        } else {
            for (ShopMenu.Category section : ShopMenu.Category.values()) {
                int start = categoryX(section.ordinal(),w);
                int width = categoryX(section.ordinal()+1,w)-start-2;
                button(g,Component.translatable(section.key()),x+start,topPos+CATEGORY_Y,width,
                        section==category && search.getValue().isBlank(),true,mx,my);
            }
        }
    }

    private void renderOffer(GuiGraphics g, ShopListing.Row row, int x, int y, int w, int mx, int my) {
        var item = row.group() ? null : offers.get(row.offer().id());
        boolean selected = item!=null && item==purchaseSelection();
        boolean hover = inside(mx,my,x,y,w,ROW_HEIGHT-2);
        g.fill(x,y,x+w,y+ROW_HEIGHT-2,selected || hover ? SELECTED : SURFACE);
        if (selected) g.fill(x,y,x+2,y+ROW_HEIGHT-2,ACCENT);
        if (trainingTool && item!=null && item.icon().is(com.makar.utopia.Utopia.CROWBAR.get()))
            g.renderOutline(x,y,w,ROW_HEIGHT-2,ACCENT);
        if (!row.child()) {
            boolean star = favorites!=null && favorites.keys().contains(row.key());
            text(g,Component.literal(star?"★":"☆"),x+25,y+5,14,star || (hover && mx>=x+23 && mx<x+40)?ACCENT:MUTED);
        }
        Component price = row.group()?label("browse.from",Shop.dollars(row.cents())):Component.literal(Shop.dollars(row.cents()));
        int priceWidth = Math.min(w/3,font.width(price)+3);
        right(g,price,x+w-5,y+5,priceWidth,ACCENT);
        int end = x+w-10-priceWidth;
        if (row.group()) {
            text(g,Component.literal(expanded.contains(row.key())?"−":"+"),x+8,y+5,12,ACCENT);
            Component count = label("browse.lots",row.lots());
            int space = font.width(count);
            right(g,count,end,y+5,space,MUTED);
            text(g,label("used.title",row.name()),x+40,y+5,end-x-45-space,TEXT);
            return;
        }
        g.renderItem(item.icon(),x+5,y+1);
        String count = row.child()?"×"+item.count():item.count()+"×"+item.lots();
        right(g,Component.literal(count),end,y+5,font.width(count),MUTED);
        int space = end-x-45-font.width(count);
        if (row.child()) {
            boolean available = item.status()==ShopMenu.Result.NONE;
            text(g,Component.literal(available?"+":"!"),x+26,y+5,12,available?0xff9fca91:ERROR);
            text(g,condition(item),x+40,y+5,space,available?TEXT:MUTED);
        } else {
            text(g,Component.literal(row.name()),x+40,y+5,space,TEXT);
            if (item.normal()>0) {
                int bar=Math.min(w-8,(int)((long)(w-8)*item.units()/item.normal()));
                g.fill(x+4,y+ROW_HEIGHT-3,x+w-4,y+ROW_HEIGHT-1,LINE);
                g.fill(x+4,y+ROW_HEIGHT-3,x+4+(bar>0?bar:8),y+ROW_HEIGHT-1,bar>0?stockColor(item):ERROR);
            }
        }
    }

    private Component condition(ShopMenu.Purchase item) {
        var icon = item.icon();
        var tag = icon.getTag();
        if (tag!=null && tag.contains("PlateDurability",99))
            return label("used.plate",String.format(java.util.Locale.ROOT,"%.1f",tag.getFloat("PlateDurability")));
        if (item.category()==ShopMenu.Category.WEAPONS && tag!=null)
            return label("used.ammo",(long)Math.max(0,tag.getInt("GunCurrentAmmoCount"))+(tag.getBoolean("HasBulletInBarrel")?1:0));
        return icon.getMaxDamage()>0 ? label("used.durability",Math.max(0,icon.getMaxDamage()-icon.getDamageValue()),icon.getMaxDamage()) : label("used.condition");
    }

    private void renderPurchase(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        int x = leftPos + 12;
        int w = imageWidth - 24;
        toolbar(graphics,x,w,mouseX,mouseY,delta);
        var items = listing.rows;
        if (items.isEmpty()) text(graphics,label(listing.noMatches?"browse.no_matches":"empty_category"),x+4,listY()+5,w-8,MUTED);
        for (int i=0; i<visibleRows() && scroll+i<items.size(); i++)
            renderOffer(graphics,items.get(scroll+i),x,listY()+i*ROW_HEIGHT,w,mouseX,mouseY);
        scrollbar(graphics, x + w, items.size());
        var selected = purchaseSelection();
        renderInfo(graphics, selected, x, w);
        if (trainingTool && !hasFeedback())
            text(graphics,Component.literal("Обучение • Сначала монтировка. Нет денег — поговори с Бодяном."),x,bottomButtonY()-13,w,ACCENT);
        if (selected == null) return;
        if (!trainingTool && !hasFeedback() && selected.status() != ShopMenu.Result.NONE) {
            text(graphics, Component.translatable(selected.status().key()), x, bottomButtonY() - 13, w, ERROR);
        }
        right(graphics,label(selected.used()?"browse.lot_price":"browse.pack_price"),x+w,bottomButtonY()+6,w-156,MUTED);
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
            text(graphics,names.get(item.icon()),x+6,y+17,w-12,ACCENT);
            text(graphics,condition(item),x+6,y+26,w-12,TEXT);
            text(graphics,label("used.free_slot"),x+6,y+35,w-12,MUTED);
            text(graphics,label("used.original"),x+6,y+44,w-12,MUTED);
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
    private boolean multi;
    private final java.util.SortedMap<Integer,SalePackets.Line> basket=new java.util.TreeMap<>();
    private final java.util.Set<Integer> stale=new java.util.TreeSet<>();
    private SalePackets.Reply quote;
    private int failedSlot=-1;

    private void edited() {
        quote=null;
        failedSlot=-1;
        feedback=ShopMenu.Result.NONE;
    }

    private void clearBasket() {
        basket.clear();
        stale.clear();
        edited();
    }

    private void reconcileBasket() {
        if (basket.isEmpty()) return;
        stale.addAll(basket.keySet());
        for (var row:view.rows()) {
            var line=basket.get(row.slot());
            if (line!=null && line.revision()==row.revision() && line.amount()<=row.maxSale() && !row.batchBound())
                stale.remove(row.slot());
        }
        if (!stale.isEmpty()) {
            quote=null;
            feedback=ShopMenu.Result.CHANGED;
            failedSlot=stale.iterator().next();
        }
    }

    private void receiveQuote() {
        var reply=menu.batchReply();
        if (pending==0 || reply==null || pending!=reply.sequence()) return;
        pending=0;
        feedback=reply.result();
        failedSlot=reply.slot();
        quote=feedback==ShopMenu.Result.NONE && stale.isEmpty()?reply:null;
        if (quote!=null) nextSubmitTime=Util.getMillis()+450;
        else if (!stale.isEmpty() && feedback==ShopMenu.Result.NONE) feedback=ShopMenu.Result.CHANGED;
        if (failedSlot>=0) {
            for (int i=0;i<view.rows().size();i++) if (view.rows().get(i).slot()==failedSlot) {
                scroll=i;
                clampScroll();
                break;
            }
        }
    }

    private ShopMenu.Result lock(ShopMenu.Row row) {
        if (stale.contains(row.slot())) return ShopMenu.Result.CHANGED;
        if (row.batchBound()) return ShopMenu.Result.BOUND_ITEM;
        return row.restriction();
    }

    private void renderBasket(GuiGraphics g,int x,int w,int mx,int my) {
        int y=topPos+CATEGORY_Y;
        button(g,label("batch.all"),x+101,y,w-175,false,pending==0,mx,my);
        button(g,label("batch.clear"),x+w-72,y,72,false,pending==0 && !basket.isEmpty(),mx,my);
        text(g,label("batch.order"),x,listY()-11,w,MUTED);
        var rows=view.rows();
        if (rows.isEmpty()) text(g,label("empty"),x+4,listY()+6,w-8,MUTED);
        for (int i=0;i<visibleRows() && scroll+i<rows.size();i++) {
            var row=rows.get(scroll+i);
            int top=listY()+i*ROW_HEIGHT;
            var line=basket.get(row.slot());
            var reason=lock(row);
            boolean blocked=reason!=ShopMenu.Result.NONE || failedSlot==row.slot();
            boolean checked=line!=null && !stale.contains(row.slot());
            g.fill(x,top,x+w,top+17,checked?SELECTED:SURFACE);
            g.renderItem(row.icon(),x+4,top+1);
            text(g,Component.literal((checked?"[x] ":"[ ] ")+(row.slot()+1)),x+24,top+5,37,blocked?ERROR:ACCENT);
            text(g,names.computeIfAbsent(row.icon(),ProductDescription::name),x+62,top+5,w-148,blocked?MUTED:TEXT);
            if (reason!=ShopMenu.Result.NONE) {
                right(g,label(stale.contains(row.slot())?"batch.changed":"batch.locked"),x+w-4,top+5,79,ERROR);
            } else if (checked) {
                text(g,Component.literal("−"),x+w-74,top+5,12,line.amount()>1?ACCENT:MUTED);
                right(g,Component.literal(line.amount()+"/"+row.count()),x+w-22,top+5,42,TEXT);
                text(g,Component.literal("+"),x+w-13,top+5,12,line.amount()<row.maxSale()?ACCENT:MUTED);
            } else {
                right(g,Component.literal("×"+row.maxSale()),x+w-5,top+5,74,MUTED);
            }
            if (blocked) g.renderOutline(x,top,w,17,ERROR);
        }
        scrollbar(g,x+w,rows.size());
        int bottom=bottomButtonY();
        int units=basket.values().stream().mapToInt(SalePackets.Line::amount).sum();
        text(g,label("batch.count",basket.size(),units),x,bottom-39,w,TEXT);
        if (quote!=null) {
            text(g,label("batch.total",Shop.dollars(Math.addExact(quote.payment(),quote.bonus()))),x,bottom-26,w,ACCENT);
            if (quote.bonus()>0) text(g,label("batch.bonus",Shop.dollars(quote.bonus())),x,bottom-13,w,ACCENT);
        } else if (!hasFeedback()) {
            text(g,label(stale.isEmpty()?"batch.preview":"batch.stale"),x,bottom-26,w,MUTED);
        }
        if (quote!=null) button(g,label("batch.cancel"),x,bottom,92,false,pending==0,mx,my);
        button(g,label(quote==null?"batch.sell":"batch.confirm"),x+w-172,bottom,172,quote!=null,
                !basket.isEmpty() && stale.isEmpty() && canSubmit(),mx,my);
    }

    private void toggleRow(ShopMenu.Row row,int delta) {
        int slot=row.slot();
        var line=basket.get(slot);
        edited();
        if (line!=null && (delta==0 || stale.contains(slot))) {
            basket.remove(slot);
            stale.remove(slot);
        } else if (lock(row)!=ShopMenu.Result.NONE) {
            feedback=lock(row);
            failedSlot=slot;
        } else {
            int amount=line==null?row.maxSale():Mth.clamp(line.amount()+delta,1,row.maxSale());
            basket.put(slot,new SalePackets.Line(slot,row.revision(),amount));
        }
    }

    private void clickBasket(double mx,double my,int x,int w) {
        int y=topPos+CATEGORY_Y;
        if (inside(mx,my,x+101,y,w-175,20)) {
            edited();
            for (var row:view.rows()) if (lock(row)==ShopMenu.Result.NONE)
                basket.putIfAbsent(row.slot(),new SalePackets.Line(row.slot(),row.revision(),row.maxSale()));
        } else if (inside(mx,my,x+w-72,y,72,20)) {
            clearBasket();
        } else if (inside(mx,my,x,listY(),w,visibleRows()*ROW_HEIGHT)) {
            int index=scroll+(int)(my-listY())/ROW_HEIGHT;
            if (index<view.rows().size()) toggleRow(view.rows().get(index),mx>=x+w-20?1:mx>=x+w-82 && mx<x+w-60?-1:0);
        } else if (quote!=null && inside(mx,my,x,bottomButtonY(),92,20)) {
            edited();
        } else if (inside(mx,my,x+w-172,bottomButtonY(),172,20) && !basket.isEmpty() && stale.isEmpty() && canSubmit()) {
            long token=quote==null?0:quote.token();
            edited();
            nextSubmitTime=Util.getMillis()+450;
            pending=++sequence;
            ShopNetwork.batch(new SalePackets.Request(menu.containerId,menu.session(),pending,token,List.copyOf(basket.values())));
        }
    }

    private void renderSales(GuiGraphics graphics, int mouseX, int mouseY) {
        int x = leftPos + 12;
        int w = imageWidth - 24;
        button(graphics,label(multi?"batch.single":"batch.mode"),x,topPos+CATEGORY_Y,multi?99:146,multi,pending==0,mouseX,mouseY);
        if (multi) {
            renderBasket(graphics,x,w,mouseX,mouseY);
            return;
        }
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
                    ?label("plate_minimum"):blocked?Component.translatable(row.restriction().key())
                    :ProductDescription.recycling(row.icon())?label("recycle.detail"):row.gun()?label("gun_rounds"):row.normal()>0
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
        button(graphics, label(ProductDescription.recycling(row.icon())?"recycle.action":"sell_for", Shop.dollars(row.total(amount))), x + w - saleWidth, y, saleWidth,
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
        if (index>=listing.rows.size()) return ItemStack.EMPTY;
        var row = listing.rows.get(index);
        return row.group()?ItemStack.EMPTY:offers.get(row.offer().id()).icon();
    }

    private boolean clickToolbar(double mx, double my, int x, int w) {
        if (search.isMouseOver(mx,my)) {
            search.setFocused(true);
            search.mouseClicked(mx,my,0);
            return true;
        }
        int left = x+w-TOOL_WIDTH;
        if (inside(mx,my,left,topPos+68,TOOL_WIDTH,20)) {
            if (mx<left+21) search.setValue("");
            else if (mx<left+86) filtersOpen = !filtersOpen;
            else if (mx<left+147) {
                var values = ShopListing.Sort.values();
                sort = values[(sort.ordinal()+1)%values.length];
                refilter();
            } else {
                stockOnly = affordableOnly = usedOnly = filtersOpen = false;
                sort = ShopListing.Sort.DEFAULT;
                search.setValue("");
                refilter();
            }
            return true;
        }
        if (filtersOpen && inside(mx,my,x,topPos+CATEGORY_Y,w,20)) {
            int index = (int)(mx-x)/(w/3);
            if (index==0) stockOnly = !stockOnly;
            else if (index==1) affordableOnly = !affordableOnly;
            else usedOnly = !usedOnly;
            refilter();
            return true;
        }
        return false;
    }

    private void clickOffer(ShopListing.Row row, boolean star) {
        feedback = ShopMenu.Result.NONE;
        notice = null;
        if (star && !row.child()) {
            var result = favorites==null ? ShopFavorites.Result.FAILED : favorites.toggle(row.key());
            switch (result) {
                case FULL -> notice = label("browse.full");
                case FAILED -> notice = label("browse.failed");
                case SAVED -> refilter();
            }
        } else if (row.group()) {
            if (!expanded.remove(row.key())) expanded.add(row.key());
            rebuild(false);
        } else {
            chosen = row.offer();
            infoPage = 0;
        }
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
        if (!search.isMouseOver(mouseX,mouseY)) search.setFocused(false);
        if (button != 0) return super.mouseClicked(mouseX, mouseY, button);
        var before = listing;
        updateView();
        if (talking) return true;
        int x = leftPos + 12;
        int w = imageWidth - 24;
        int y = bottomButtonY();
        int tabWidth = w/4;
        if (inside(mouseX,mouseY,x,topPos+MODE_Y,tabWidth*4,20)) {
            if (pending!=0) return true;
            int mode = (int)(mouseX-x)/tabWidth;
            if (mode!=1 && multi) {
                clearBasket();
                multi=false;
                scroll=0;
            }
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
            if (clickToolbar(mouseX,mouseY,x,w)) return true;
            if (inside(mouseX, mouseY, x, infoY(), w, 56)) {
                var item = purchaseSelection();
                if (item != null) infoPage = (infoPage + 1) % pages(item);
                return true;
            }
            if (!medical && !filtersOpen) {
                for (ShopMenu.Category tab : ShopMenu.Category.values()) {
                    int left = categoryX(tab.ordinal(), w);
                    if (inside(mouseX, mouseY, x + left, topPos + CATEGORY_Y, categoryX(tab.ordinal() + 1, w) - left - 2, 20)) {
                        category = tab;
                        search.setValue("");
                        refilter();
                        return true;
                    }
                }
            }
            if (inside(mouseX, mouseY, x, listY(), w, visibleRows() * ROW_HEIGHT)) {
                int index = scroll + (int)(mouseY-listY())/ROW_HEIGHT;
                if (index<listing.rows.size() && before==listing)
                    clickOffer(listing.rows.get(index),mouseX>=x+23 && mouseX<x+40);
                return true;
            }
            var purchase = purchaseSelection();
            if (purchase != null && inside(mouseX, mouseY, x, y, Math.min(w, 152), 20)
                    && purchase.status() == ShopMenu.Result.NONE) {
                send(true, purchase.id(), 1, purchase.quote());
            }
            return true;
        }
        if (inside(mouseX,mouseY,x,topPos+CATEGORY_Y,multi?99:146,20)) {
            multi=!multi;
            clearBasket();
            selected=-1;
            scroll=0;
            return true;
        }
        if (multi) {
            if (before==listing) clickBasket(mouseX,mouseY,x,w);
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

    private ShopMenu.Purchase purchaseSelection() {
        return chosen == null ? null : offers.get(chosen.id());
    }

    private void clampScroll() {
        int count = sell ? view.rows().size() : listing.rows.size();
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

    private boolean hasFeedback() { return (!sell && notice!=null) || pending > 0 || feedback != ShopMenu.Result.NONE; }
    private int listY() { return topPos + (sell ? (multi?82:70) : 91); }
    private int infoY() { return bottomButtonY() - 70; }
    private int bottomButtonY() { return topPos + imageHeight - 27; }
    private int visibleRows() {
        int end = sell ? bottomButtonY() - (multi?42:15) : infoY() - 1;
        return Mth.clamp((end - listY()) / ROW_HEIGHT, 1, MAX_VISIBLE_ROWS);
    }

    private static boolean inside(double x, double y, int left, int top, int width, int height) {
        return x >= left && y >= top && x < left + width && y < top + height;
    }
}
