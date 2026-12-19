package com.makar.utopia.shop.client;

import com.makar.utopia.shop.Conversation;
import com.makar.utopia.shop.ShopNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class RadioScreen extends Screen {
    private final DialoguePanel panel;

    private RadioScreen(Conversation.Page page) {
        super(Component.literal(page.name()));
        panel=new DialoguePanel(()->page,-1,-1,-1,selection->{
            ShopNetwork.choose(selection);
            onClose();
        });
    }

    static void open(Conversation.Page page) {
        Minecraft.getInstance().setScreen(new RadioScreen(page));
        if (page.revision()==ShopNetwork.STORY_RADIO_REVISION) com.makar.utopia.client.StoryClient.radioShown(page.session());
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void tick() {
        if (minecraft.player==null || !minecraft.player.isAlive()) onClose();
    }
    @Override public void render(GuiGraphics g,int mx,int my,float delta) {
        renderBackground(g);
        panel.draw(g,width,height,mx,my);
    }
    @Override public boolean mouseClicked(double x,double y,int button) {
        if (button==0 && panel.click(x,y)==DialoguePanel.Action.CLOSE) onClose();
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods) {
        if (panel.key(key)==DialoguePanel.Action.CLOSE) onClose();
        return true;
    }
    @Override public boolean mouseScrolled(double x,double y,double delta) {
        panel.scroll(delta);
        return true;
    }
}
