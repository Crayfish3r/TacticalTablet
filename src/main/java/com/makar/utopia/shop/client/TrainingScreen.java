package com.makar.utopia.shop.client;

import com.makar.utopia.shop.Conversation;
import com.makar.utopia.shop.ShopNetwork;
import net.minecraft.Util;
import org.lwjgl.glfw.GLFW;
import com.makar.utopia.shop.TrainingMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import java.util.regex.Pattern;

public final class TrainingScreen extends AbstractContainerScreen<TrainingMenu> {
    private static final Pattern KEY=Pattern.compile("\\{(key\\.[a-z_\\.]+)}");
    private final TrainingView view = new TrainingView();
    private TrainingLayout layout;
    private TrainingGraphics canvas;
    private TrainingInput input;
    private TrainingRenderer renderer;

    public TrainingScreen(TrainingMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    @Override protected void init() {
        super.init();
        if (canvas != null) canvas.close();
        layout = new TrainingLayout(width, height, minecraft.getWindow().getGuiScale());
        view.scroll = Math.min(view.scroll,layout.maxScroll);
        view.focus = view.hover = null;
        canvas = new TrainingGraphics();
        input = new TrainingInput(view,layout,this::send);
        renderer = new TrainingRenderer(canvas,layout,view,input,TrainingScreen::binding);
    }

    @Override public void removed() {
        if (canvas != null) {
            canvas.close();
            canvas = null;
        }
        super.removed();
    }

    private void send(int action) {
        ShopNetwork.choose(new Conversation.Selection(menu.containerId,menu.session(),view.data.revision(),action));
    }

    private static String binding(String key) {
        String text=Component.keybind(key).getString();
        return text.equals(key) || !ProductDescription.readable(text)?Component.translatable("shop.utopia.unbound").getString():text;
    }

    static Component withKeys(String text) {
        var result=Component.empty();
        var key=KEY.matcher(text);
        int start=0;
        while (key.find()) {
            result.append(text.substring(start,key.start()));
            result.append(Component.literal(binding(key.group(1))).withStyle(net.minecraft.ChatFormatting.GOLD));
            start=key.end();
        }
        return result.append(text.substring(start));
    }

    @Override protected void renderBg(GuiGraphics g,float delta,int mx,int my) {}

    @Override public void render(GuiGraphics g,int mx,int my,float delta) {
        renderBackground(g);
        long now = Util.getMillis();
        view.hover = input.hit(mx,my);
        view.update(menu.snapshot(),layout,now);
        canvas.begin(g);
        g.pose().pushPose();
        try {
            g.pose().translate(layout.left,layout.top-view.scroll*layout.scale,0);
            g.pose().scale(layout.scale,layout.scale,1);
            renderer.draw(now);
        } finally {
            g.pose().popPose();
            com.mojang.blaze3d.systems.RenderSystem.disableBlend();
        }
        if (view.modal==null) com.makar.utopia.client.TutorialClient.trainerHud(g,(int)layout.left,(int)layout.top);
    }

    @Override public boolean mouseClicked(double x,double y,int button) {
        if (button==0) {
            view.focus = null;
            input.activate(input.hit(x,y),Util.getMillis());
        }
        return true;
    }

    @Override public boolean keyPressed(int key,int scan,int mods) {
        switch (key) {
            case GLFW.GLFW_KEY_ESCAPE -> {
                if (view.modal!=null) view.closeModal();
                else onClose();
            }
            case GLFW.GLFW_KEY_TAB -> input.focus(hasShiftDown()?-1:1);
            case GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_DOWN -> input.focus(1);
            case GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_UP -> input.focus(-1);
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER, GLFW.GLFW_KEY_SPACE ->
                    input.activate(view.focus,Util.getMillis());
            default -> {
                if (minecraft.options.keyInventory.matches(key,scan)) onClose();
            }
        }
        return true;
    }

    @Override public boolean mouseScrolled(double x,double y,double amount) {
        input.scroll(amount);
        return true;
    }
}
