package com.makar.utopia.shop.client;

import com.makar.utopia.shop.Conversation;
import com.makar.utopia.shop.ShopNetwork;
import com.makar.utopia.shop.TrainingMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;

import java.util.regex.Pattern;

public final class TrainingScreen extends AbstractContainerScreen<TrainingMenu> {
    private static final ResourceLocation SKIN=ResourceLocation.fromNamespaceAndPath("utopia","textures/entity/edik.png");
    private static final Pattern KEY=Pattern.compile("\\{(key\\.[a-z_\\.]+)}");
    private static final int PAPER=0xfff0f3e8, GOLD=0xffe6c27c, MUTED=0xffa4b9b1;
    private Conversation.Page shown;
    private int scroll;

    public TrainingScreen(TrainingMenu menu,Inventory inventory,Component title) {
        super(menu,inventory,title);
    }

    @Override protected void init() {
        imageWidth=Math.min(396,width-12);
        imageHeight=Math.min(270,height-12);
        super.init();
        updatePage();
    }

    @Override protected void containerTick() {
        super.containerTick();
        if (shown!=menu.page()) updatePage();
    }

    private void updatePage() {
        shown=menu.page();
        scroll=0;
        clearWidgets();
        addRenderableWidget(Button.builder(Component.literal("Закрыть"),button->onClose())
                .bounds(leftPos+imageWidth-75,topPos+8,67,18).build());
        if (shown==null) return;
        int y=topPos+imageHeight-8-shown.answers().size()*20;
        for (int i=0;i<shown.answers().size();i++) {
            var answer=shown.answers().get(i);
            int index=i;
            int revision=shown.revision();
            var label=Component.literal(answer.label()+(answer.lock().isEmpty()?"":"  ·  "+answer.lock()));
            var button=Button.builder(label,ignored->ShopNetwork.choose(
                    new Conversation.Selection(menu.containerId,menu.session(),revision,index)))
                    .bounds(leftPos+8,y,imageWidth-16,18).build();
            button.active=answer.lock().isEmpty();
            if (!answer.lock().isEmpty()) button.setTooltip(Tooltip.create(Component.literal(answer.lock())));
            addRenderableWidget(button);
            y+=20;
        }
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

    @Override protected void renderBg(GuiGraphics graphics,float partialTick,int mouseX,int mouseY) {
        int x=leftPos,y=topPos;
        graphics.fill(x,y,x+imageWidth,y+imageHeight,0xff171f1e);
        graphics.renderOutline(x,y,imageWidth,imageHeight,0xff566053);
        graphics.fill(x+1,y+1,x+imageWidth-1,y+3,GOLD);
        graphics.drawString(font,"Эдик",x+8,y+9,GOLD,false);
        graphics.drawString(font,"Тренер • Лагерь",x+8,y+22,MUTED,false);
        if (shown==null) return;
        int end=topPos+imageHeight-10-shown.answers().size()*20;
        int top=y+39;
        if (end<=top) return;
        int portrait=Math.min(52,Math.min(imageWidth/5,end-top));
        graphics.fill(x+8,top,x+8+portrait,top+portrait,0xff29332d);
        graphics.blit(SKIN,x+8,top,portrait,portrait,8f,8f,8,8,64,64);
        graphics.blit(SKIN,x+8,top,portrait,portrait,40f,8f,8,8,64,64);
        int left=x+16+portrait;
        var lines=font.split(withKeys(shown.text()),Math.max(1,x+imageWidth-8-left));
        int visible=Math.max(1,(end-top)/11);
        scroll=Math.min(scroll,Math.max(0,lines.size()-visible));
        graphics.enableScissor(left,top,x+imageWidth-8,end);
        for (int i=scroll;i<Math.min(lines.size(),scroll+visible);i++)
            graphics.drawString(font,lines.get(i),left,top+(i-scroll)*11,PAPER,false);
        graphics.disableScissor();
        if (lines.size()>visible) {
            if (scroll>0) graphics.drawString(font,"↑",x+imageWidth-12,top,MUTED,false);
            if (scroll+visible<lines.size()) graphics.drawString(font,"↓",x+imageWidth-12,end-10,MUTED,false);
        }
    }

    @Override public boolean mouseScrolled(double x,double y,double amount) {
        if (amount==0) return false;
        scroll=Math.max(0,scroll+(amount>0?-1:1)*2);
        return true;
    }

    @Override protected void renderLabels(GuiGraphics graphics,int mouseX,int mouseY) {}

    @Override public void render(GuiGraphics graphics,int mouseX,int mouseY,float partialTick) {
        renderBackground(graphics);
        super.render(graphics,mouseX,mouseY,partialTick);
        renderTooltip(graphics,mouseX,mouseY);
    }
}
