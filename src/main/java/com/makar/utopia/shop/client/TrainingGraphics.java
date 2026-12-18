package com.makar.utopia.shop.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import java.util.HashMap;
import java.util.Map;

import static com.makar.utopia.shop.client.TrainingLayout.Box;

/** A screen-local atlas. Hover and animation frames reuse labels without pixel uploads. */
final class TrainingGraphics extends TrainingCanvas implements AutoCloseable {
    private static final int SIDE=2048;
    private final DynamicTexture atlas = new DynamicTexture(SIDE,SIDE,true);
    private final ResourceLocation texture = Minecraft.getInstance().getTextureManager().register("edik_tree",atlas);
    private final Map<Sprite,Box> entries = new HashMap<>();
    private int x=2,y=2,row;
    private GuiGraphics graphics;

    void begin(GuiGraphics graphics) {
        this.graphics=graphics;
    }

    @Override void fill(Box area,int argb) {
        graphics.fill(area.x(),area.y(),area.right(),area.bottom(),argb);
    }

    @Override void sprite(Sprite sprite,Box area) {
        var source=entries.get(sprite);
        if (source==null) {
            source=cache(sprite,area);
            entries.put(sprite,source);
        }
        RenderSystem.enableBlend();
        graphics.blit(texture,area.x(),area.y(),area.w(),area.h(),
                (float)source.x(),(float)source.y(),source.w(),source.h(),SIDE,SIDE);
    }

    private Box cache(Sprite sprite,Box area) {
        double density=sprite.size()==0?1:2;
        var image=raster(sprite,area.w(),area.h(),density);
        int w=image.getWidth(),h=image.getHeight();
        if (x+w+2>SIDE) {
            x=2;
            y+=row+4;
            row=0;
        }
        if (y+h+2>SIDE) {
            entries.clear();
            x=y=2;
            row=0;
        }
        var pixels=atlas.getPixels();
        for (int j=-1;j<=h;j++) for (int i=-1;i<=w;i++) {
            int argb=i<0 || j<0 || i>=w || j>=h ? 0 : image.getRGB(i,j);
            int abgr=(argb & 0xff00ff00) | ((argb & 0xff)<<16) | ((argb >> 16)&255);
            pixels.setPixelRGBA(x+i,y+j,abgr);
        }
        atlas.bind();
        pixels.upload(0,x-1,y-1,x-1,y-1,w+2,h+2,true,true,false,false);
        var source=new Box(x,y,w,h);
        x+=w+4;
        row=Math.max(row,h);
        return source;
    }

    @Override public void close() {
        Minecraft.getInstance().getTextureManager().release(texture);
    }
}
