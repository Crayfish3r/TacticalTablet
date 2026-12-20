package com.makar.utopia.client;

import com.makar.utopia.shop.EconomyNetwork;
import com.makar.utopia.shop.Shop;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** Fourth page of the physical tablet. Client owns navigation, server owns every value. */
public final class MarketPanel {
    private static final int BG=0xff162124, PANEL=0xff233438, LINE=0xff40565a, PAPER=0xffe6efeb,
            MUTED=0xffa6bcb9, GOLD=0xffd9bb78, RED=0xfff0a58b, GREEN=0xff9fca91;
    private static final String[] NAMES={"Бодян","Док","Спектр"};
    private static final DateTimeFormatter CLOCK=DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneOffset.UTC);
    private static long sequence;
    private int station,scroll,visibleRows=1;
    private boolean shortageOnly,historyPage;
    private String selected="";
    private long nonce,nextRequest,received,revision;
    private EconomyNetwork.Brief view;
    private final java.util.Map<String,String> names=new java.util.HashMap<>();
    public static void accept(EconomyNetwork.Brief packet) {
        if (Minecraft.getInstance().screen instanceof TabletPrototypeScreen screen)
            screen.map().panel.marketAccept(packet);
    }
    void acceptView(EconomyNetwork.Brief packet) {
        if (packet.nonce()!=nonce || packet.station()!=station) return;
        names.clear();
        view=packet; received=Util.getMillis(); revision++;
        if (rows().stream().noneMatch(r->r.sku().equals(selected))) selected="";
        clamp();
    }
    long revision() { return revision; }
    void open() { nextRequest=0; tick(); }
    void tick() {
        var mc=Minecraft.getInstance(); long now=Util.getMillis();
        if (mc.getConnection()==null || mc.player==null || now<nextRequest) return;
        nextRequest=now+5000; nonce=++sequence;
        EconomyNetwork.request(station,nonce);
    }
    private List<EconomyNetwork.Row> rows() {
        if (view==null) return List.of();
        return view.rows().stream().filter(r->!shortageOnly || r.shelf()*100L<60L*r.normal() || r.generic()<r.pack()&&r.used()==0).toList();
    }
    private void clamp() { scroll=Math.max(0,Math.min(scroll,Math.max(0,rows().size()-visibleRows))); }
    void scroll(double delta) { scroll-=(int)Math.signum(delta); clamp(); revision++; }
    void click(int x,int y,int h) {
        if (y>=21 && y<39 && x>=5 && x<379) {
            int next=Math.min(2,(x-5)/125);
            if (next!=station) { station=next; view=null; selected=""; scroll=0; nextRequest=0; revision++; tick(); }
            return;
        }
        if (y>=42 && y<58 && x>=5 && x<379) {
            shortageOnly=x>=192; selected=""; scroll=0; revision++; return;
        }
        if (x>=205 && x<379 && y>=70 && y<87) {
            historyPage=x>=292; revision++;
            if (historyPage && view!=null && Util.getMillis()-received<=15000 && !rows().isEmpty()) TutorialClient.marketHistory();
            return;
        }
        if (x>=5 && x<201 && y>=70 && y<70+visibleRows*17) {
            int i=scroll+(y-70)/17; var list=rows();
            if (i<list.size()) {
                selected=list.get(i).sku(); revision++;
                if (view!=null && Util.getMillis()-received<=15000) TutorialClient.marketSelected();
            }
        }
    }
    void draw(GuiGraphics g,int h) {
        g.fill(0,0,384,h,BG);
        text(g,"ТОРГОВАЯ СВОДКА",8,6,205,GOLD);
        text(g,view==null?"Ожидание данных":Util.getMillis()-received>15000?"Данные устарели":"Обновлено: "+CLOCK.format(Instant.ofEpochMilli(view.at()))+" UTC",224,6,153,MUTED);
        for (int i=0;i<3;i++) button(g,5+i*125,21,124,18,NAMES[i],station==i);
        button(g,5,42,186,16,"Все товары"+(view==null?"":" • "+view.rows().size()),!shortageOnly);
        long shortage=view==null?0:view.rows().stream().filter(r->r.shelf()*100L<60L*r.normal() || r.generic()<r.pack()&&r.used()==0).count();
        button(g,192,42,187,16,"Нехватка / дефицит"+(view==null?"":" • "+shortage),shortageOnly);
        text(g,"Товар / склад",8,60,142,MUTED); text(g,"Цена",158,60,40,MUTED);
        visibleRows=Math.max(1,(h-94)/17); clamp();
        var list=rows();
        if (view==null) { text(g,"Нет данных (планшет / связь)",8,80,368,MUTED); return; }
        for (int i=0;i<visibleRows && scroll+i<list.size();i++) {
            var r=list.get(scroll+i); int y=70+i*17;
            g.fill(5,y,201,y+16,r.sku().equals(selected)?LINE:PANEL);
            text(g,name(r),8,y+1,116,PAPER); text(g,Integer.toString(r.shelf()),127,y+1,29,color(r));
            text(g,Shop.dollars(r.ask()),157,y+1,43,GOLD);
            g.fill(8,y+12,194,y+14,LINE);
            int width=(int)Math.min(186,186L*r.shelf()/r.normal());
            if (width>0) g.fill(8,y+12,8+width,y+14,color(r));
        }
        text(g,list.isEmpty()?"Нет позиций":(scroll+1)+"–"+Math.min(list.size(),scroll+visibleRows)+" / "+list.size(),8,h-31,188,MUTED);
        var item=list.stream().filter(r->r.sku().equals(selected)).findFirst().orElse(null);
        if (item==null && !list.isEmpty()) item=list.get(Math.min(scroll,list.size()-1));
        if (item!=null) detail(g,item,h);
        else text(g,"Выберите товар",211,76,165,MUTED);
    }
    private void detail(GuiGraphics g,EconomyNetwork.Row r,int h) {
        g.fill(205,70,379,h-23,PANEL);
        button(g,205,70,86,17,"Обзор",!historyPage);
        button(g,292,70,87,17,"История",historyPage);
        int x=210,y=91,w=164;
        text(g,name(r),x,y,w,GOLD); y+=11;
        if (historyPage) { drawHistory(g,r,x,y,w,h); return; }
        String status=r.shelf()==0?"Нет на полке":r.generic()<r.pack()&&r.used()==0?"Нет полной партии":r.shelf()*100L<30L*r.normal()?"Дефицит":r.shelf()*100L<60L*r.normal()?"Мало товара":r.shelf()*100L>120L*r.normal()?"Избыток":"В наличии";
        text(g,status+" • "+r.shelf()+"/"+r.normal(),x,y,w,color(r)); y+=11;
        text(g,"Обычные: "+r.generic()/r.pack()+"×"+r.pack()+" • с рук: "+r.used(),x,y,w,PAPER); y+=11;
        text(g,(r.generic()<r.pack()?"Ориентир/партия: ":"Цена/партия: ")+Shop.dollars(r.ask()),x,y,w,GOLD); y+=11;
        text(g,"Скупка/ед.: "+(r.bid()==0?"—":Shop.dollars(r.bid())),x,y,w,GREEN); y+=11;
        text(g,"Приёмка: "+r.pending()+(r.pending()>0?" • ~"+r.intakeMinutes()+" мин.":""),x,y,w,MUTED); y+=11;
        text(g,"Импорт: "+r.planned()+(r.planned()>0?" • ~"+r.supplyMinutes()+" мин.":"")+(r.delayed()?" задержка":""),x,y,w,MUTED); y+=12;
        if (y+9<h-23) text(g,"Цены без скидки; скупка справочная",x,y,w,MUTED);
    }
    private void drawHistory(GuiGraphics g,EconomyNetwork.Row r,int x,int y,int w,int h) {
        text(g,"Цена без скидки • 24 ч UTC",x,y,w,GOLD); y+=11;
        text(g,"Сейчас: "+Shop.dollars(r.ask())+" / "+r.pack()+" ед.",x,y,w,PAPER); y+=12;
        int bottom=h-42;
        if (bottom-y<14) return;
        if (r.history().isEmpty()) { text(g,"История ещё не накоплена",x,y+3,w,MUTED); return; }
        long min=r.history().stream().mapToLong(EconomyNetwork.Point::cents).min().orElse(r.ask());
        long max=r.history().stream().mapToLong(EconomyNetwork.Point::cents).max().orElse(r.ask());
        g.fill(x,y,x+w,bottom, BG);
        int prevX=-1,prevY=0; long prevAt=0;
        long now=view.at(),from=now-86_400_000L;
        for (var p:r.history()) {
            int px=x+(int)Math.max(0,Math.min(w-2,(w-2)*(p.at()-from)/86_400_000L));
            int py=bottom-3-(int)((bottom-y-6)*(max==min?0.5:(double)(p.cents()-min)/(max-min)));
            if (prevX>=0 && p.at()/7_200_000L==prevAt/7_200_000L+1) {
                int dx=Math.max(1,px-prevX);
                for (int step=0;step<=dx;step++) {
                    int yy=prevY+(py-prevY)*step/dx; g.fill(prevX+step,yy,prevX+step+1,yy+1,GREEN);
                }
            }
            g.fill(px,py,px+2,py+2,GOLD); prevX=px;prevY=py;prevAt=p.at();
        }
        text(g,Shop.dollars(min)+" – "+Shop.dollars(max)+" • "+r.history().size()+" точек",x,bottom+2,w,MUTED);
        text(g,"-24 ч                              Сейчас",x,bottom+12,w,MUTED);
    }
    private String name(EconomyNetwork.Row r) {
        return names.computeIfAbsent(r.sku(),sku->com.makar.utopia.shop.client.ProductDescription.marketName(sku,r.label()));
    }
    private static int color(EconomyNetwork.Row r) {
        return r.shelf()*100L<30L*r.normal()?RED:r.shelf()*100L<60L*r.normal()?GOLD:GREEN;
    }
    private static void text(GuiGraphics g,String value,int x,int y,int w,int color) {
        var font=Minecraft.getInstance().font;
        g.drawString(font,font.plainSubstrByWidth(value,Math.max(0,w)),x,y,color,false);
    }
    private static void button(GuiGraphics g,int x,int y,int w,int h,String title,boolean active) {
        g.fill(x,y,x+w,y+h,active?LINE:PANEL); g.renderOutline(x,y,w,h,active?GOLD:LINE);
        var font=Minecraft.getInstance().font; g.drawCenteredString(font,title,x+w/2,y+(h-8)/2,active?GOLD:PAPER);
    }
}
