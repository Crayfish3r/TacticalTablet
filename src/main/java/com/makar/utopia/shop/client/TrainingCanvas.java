package com.makar.utopia.shop.client;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;

import static com.makar.utopia.shop.client.TrainingLayout.Box;

/** Only labels and vector symbols are rasterized. All panel geometry uses the GUI coordinate system. */
abstract class TrainingCanvas {
    static final int PLAIN=0, BOLD=1, ITALIC=2;
    private static final FontRenderContext METRICS = new FontRenderContext(new AffineTransform(),true,true);
    private final Map<Integer,Font> fonts = new HashMap<>();
    private final Map<Sprite,Integer> widths = new HashMap<>();

    record Sprite(String text, int size, int style, int color, TrainingIcon icon) {}

    private Font font(int size, int style) {
        return fonts.computeIfAbsent(size*4+style, ignored -> new Font("Segoe UI", style, size));
    }

    int width(String text, int size, int style) {
        if (widths.size()>2048) widths.clear();
        return widths.computeIfAbsent(new Sprite(text,size,style,0,null),
                key -> {
                    int start = hasMark(text) ? 1 : 0;
                    return start*size + (int)Math.ceil(font(size,style)
                            .getStringBounds(text,start,text.length(),METRICS).getWidth());
                });
    }

    // Segoe UI on Windows lacks these marks. Keep them independent of installed symbol fonts.
    private static boolean hasMark(String label) {
        return !label.isEmpty() && "◆◇✓".indexOf(label.charAt(0))>=0;
    }

    private static void mark(java.awt.Graphics2D g,char symbol,int size,int h) {
        var transform=g.getTransform();
        g.translate(1,(h-size)/2d);
        g.scale(size/16d,size/16d);
        var path=new Path2D.Float();
        if (symbol=='✓') {
            path.moveTo(2,8);
            path.lineTo(6,12);
            path.lineTo(14,3);
        } else {
            path.moveTo(8,1);
            path.lineTo(15,8);
            path.lineTo(8,15);
            path.lineTo(1,8);
            path.closePath();
        }
        g.setStroke(new BasicStroke(symbol=='✓'?2:1.35f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
        if (symbol=='◆') g.fill(path);
        else g.draw(path);
        g.setTransform(transform);
    }

    BufferedImage raster(Sprite sprite, int w, int h, double density) {
        var image = new BufferedImage((int)Math.ceil(w*density),(int)Math.ceil(h*density),BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        try {
            g.scale(density,density);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            g.setColor(new Color(sprite.color));
            if (sprite.icon!=null) {
                g.scale(w/24d,h/24d);
                g.setStroke(new BasicStroke(1.55f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
                g.draw(sprite.icon.path());
            } else if (sprite.size==0) {
                for (int y=9;y<h;y+=18) for (int x=9;x<w;x+=18)
                    g.fill(new java.awt.geom.Ellipse2D.Float(x-.8f,y-.8f,1.6f,1.6f));
            } else {
                var face=font(sprite.size,sprite.style);
                var metrics=face.getLineMetrics(sprite.text,METRICS);
                g.setFont(face);
                boolean marked=hasMark(sprite.text);
                if (marked) mark(g,sprite.text.charAt(0),sprite.size,h);
                g.drawString(marked?sprite.text.substring(1):sprite.text,marked?sprite.size+1:1,
                        (h+metrics.getAscent()-metrics.getDescent())/2);
            }
        } finally { g.dispose(); }
        return image;
    }

    abstract void sprite(Sprite sprite, Box area);
    abstract void fill(Box box, int argb);

    void rect(int x,int y,int w,int h,int color) {
        if (w>0 && h>0) fill(new Box(x,y,w,h),color | 0xff000000);
    }

    void panel(Box b,int color,int line) {
        rect(b.x(),b.y(),b.w(),b.h(),color);
        outline(b,line,1);
    }

    void outline(Box b,int color,int t) {
        rect(b.x(),b.y(),b.w(),t,color);
        rect(b.x(),b.bottom()-t,b.w(),t,color);
        rect(b.x(),b.y(),t,b.h(),color);
        rect(b.right()-t,b.y(),t,b.h(),color);
    }

    void text(String label,int x,int cy,int size,int style,int color) {
        if (label.isEmpty()) return;
        sprite(new Sprite(label,size,style,color,null),
                new Box(x-1,cy-size,width(label,size,style)+5,size*2));
    }

    void center(String label,int cx,int cy,int size,int style,int color) {
        text(label,cx-width(label,size,style)/2,cy,size,style,color);
    }

    void right(String label,int x,int cy,int size,int style,int color) {
        text(label,x-width(label,size,style),cy,size,style,color);
    }

    void icon(TrainingIcon icon,int cx,int cy,int size,int color) {
        sprite(new Sprite("",size,0,color,icon),new Box(cx-size/2,cy-size/2,size,size));
    }

    void dots(Box box) {
        sprite(new Sprite("",0,0,0x37403c,null),box);
    }
}
