package com.makar.utopia.shop.client;

import com.makar.utopia.shop.ShopNetwork;
import com.makar.utopia.shop.TrainingMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import java.util.regex.Pattern;

public final class TrainingScreen extends AbstractContainerScreen<TrainingMenu> {
    private static final Pattern KEY=Pattern.compile("\\{(key\\.[a-z_\\.]+)}");
    private final DialoguePanel dialogue;

    public TrainingScreen(TrainingMenu menu,Inventory inventory,Component title) {
        super(menu,inventory,title);
        dialogue=new DialoguePanel(menu::page,menu.containerId,menu.entityId(),-1,ShopNetwork::choose);
    }

    static Component withKeys(String text) {
        var result=Component.empty();
        var key=KEY.matcher(text);
        int start=0;
        while (key.find()) {
            result.append(text.substring(start,key.start()));
            result.append(Component.keybind(key.group(1)).withStyle(net.minecraft.ChatFormatting.GOLD));
            start=key.end();
        }
        return result.append(text.substring(start));
    }

    @Override protected void renderBg(GuiGraphics g,float delta,int mx,int my) {}

    @Override public void render(GuiGraphics g,int mx,int my,float delta) {
        renderBackground(g);
        dialogue.draw(g,width,height,mx,my);
    }

    @Override public boolean mouseClicked(double x,double y,int button) {
        if (button==0 && dialogue.click(x,y)==DialoguePanel.Action.CLOSE) onClose();
        return true;
    }

    @Override public boolean keyPressed(int key,int scan,int mods) {
        if (dialogue.key(key)==DialoguePanel.Action.CLOSE || minecraft.options.keyInventory.matches(key,scan)) onClose();
        return true;
    }

    @Override public boolean mouseScrolled(double x,double y,double amount) {
        dialogue.scroll(amount);
        return true;
    }
}
