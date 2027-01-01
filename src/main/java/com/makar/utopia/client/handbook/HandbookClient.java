package com.makar.utopia.client.handbook;

import com.makar.utopia.Utopia;
import com.makar.utopia.client.CreativeFreedomClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.toasts.AdvancementToast;
import net.minecraft.client.gui.components.toasts.RecipeToast;
import net.minecraft.client.gui.components.toasts.TutorialToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.BlastFurnaceScreen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.FurnaceScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.SmokerScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeUpdateListener;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.event.ToastAddEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;

@Mod.EventBusSubscriber(modid = Utopia.MOD_ID, value = Dist.CLIENT)
public final class HandbookClient {
    public interface BookControl {
        void utopia$disable();
        void utopia$enable();
        boolean utopia$isDisabled();
    }
    public interface AdvancementNotice { boolean utopia$isVanilla(); }

    private HandbookClient() {}

    private static boolean vanilla(Screen screen) {
        Class<?> type = screen.getClass();
        return type == InventoryScreen.class || type == CraftingScreen.class || type == FurnaceScreen.class
                || type == BlastFurnaceScreen.class || type == SmokerScreen.class;
    }

    @SubscribeEvent public static void beforeInit(ScreenEvent.Init.Pre event) {
        if (vanilla(event.getScreen()) && event.getScreen() instanceof RecipeUpdateListener listener
                && listener.getRecipeBookComponent() instanceof BookControl book) {
            if (CreativeFreedomClient.active()) book.utopia$enable();
            else book.utopia$disable();
        }
    }

    @SubscribeEvent public static void afterInit(ScreenEvent.Init.Post event) {
        if (CreativeFreedomClient.active() || !vanilla(event.getScreen()) || !(event.getScreen() instanceof AbstractContainerScreen<?> screen)
                || !(screen instanceof RecipeUpdateListener listener)) return;
        var book = listener.getRecipeBookComponent();
        if (screen.getFocused() == book) screen.setFocused(null);
        event.removeListener(book);
        boolean inventory = screen instanceof InventoryScreen;
        int x = screen.getGuiLeft() + (inventory ? 104 : screen instanceof CraftingScreen ? 5 : 20);
        int y = screen.height / 2 - (inventory ? 22 : 49);
        for (var widget : List.copyOf(event.getListenersList())) {
            if (widget.getClass() == ImageButton.class && widget instanceof ImageButton button
                    && button.getWidth() == 20 && button.getHeight() == 18 && button.getX() == x && button.getY() == y) {
                button.active = button.visible = false;
                event.removeListener(button);
            }
        }
        if (screen instanceof InventoryScreen parent && Minecraft.getInstance().gameMode != null
                && !Minecraft.getInstance().gameMode.hasInfiniteItems()) {
            event.addListener(new FieldBook(parent, x, y));
        }
    }

    @SubscribeEvent public static void refreshRecipeBook(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        // A container can stay open when the server changes the player's permissions or mode.
        if (mc.screen instanceof RecipeUpdateListener listener && vanilla(mc.screen)
                && listener.getRecipeBookComponent() instanceof BookControl book
                && book.utopia$isDisabled() == CreativeFreedomClient.active()) {
            mc.screen.resize(mc, mc.screen.width, mc.screen.height);
        }
    }

    // Forge fires before enqueue, including notifications arriving during login or reload.
    @SubscribeEvent public static void toast(ToastAddEvent event) {
        if (CreativeFreedomClient.active()) return;
        var toast = event.getToast();
        if (toast.getClass() == RecipeToast.class || toast.getClass() == TutorialToast.class
                || toast.getClass() == AdvancementToast.class && toast instanceof AdvancementNotice notice
                && notice.utopia$isVanilla()) event.setCanceled(true);
    }

    private static final class FieldBook extends Button {
        FieldBook(InventoryScreen parent, int x, int y) {
            super(x, y, 20, 18, Component.literal("Справочник выжившего"),
                    button -> HandbookScreen.open(parent), DEFAULT_NARRATION);
            setTooltip(Tooltip.create(getMessage()));
        }

        @Override public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int x = getX(), y = getY();
            g.fill(x, y, x + 20, y + 18, isHoveredOrFocused() ? 0xff556650 : 0xff25332e);
            g.renderOutline(x, y, 20, 18, isHoveredOrFocused() ? 0xffe6d09a : 0xff82917a);
            notebook(g, x + 5, y + 3);
        }
    }

    public static void notebook(GuiGraphics g, int x, int y) {
        g.fill(x, y, x + 10, y + 12, 0xffe3dec4);
        g.fill(x + 1, y + 1, x + 10, y + 10, 0xff687c57);
        g.fill(x + 2, y, x + 3, y + 11, 0xff354231);
        g.fill(x + 4, y + 3, x + 9, y + 5, 0xffeeead6);
        g.fill(x + 7, y + 8, x + 9, y + 13, 0xffdbac5f);
    }
}
