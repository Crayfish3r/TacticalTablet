package com.makar.utopia.client;

import com.makar.utopia.shop.People;
import net.minecraft.client.gui.GuiGraphics;
import java.util.List;
import static com.makar.utopia.client.PeoplePanel.*;

/** Physical tablet content; no extra screen, no new input or rendering pipeline. */
final class StatisticsPanel {
    private static final String[] TABS={"Общее","Бой","Экономика","Задания"};
    private List<List<String>> pages;private int page,scroll;
    void accept(People.Statistics packet){pages=packet.pages();scroll=0;}
    void draw(GuiGraphics g,int h){
        for(int i=0;i<4;i++)button(g,6+i*94,27,90,20,TABS[i],page==i);
        if(pages==null){label(g,"Ожидание данных • нажмите Обновить",12,57,356,MUTED);}
        else{
            var lines=pages.get(page);int count=Math.max(1,(h-78)/15);scroll=Math.min(scroll,Math.max(0,lines.size()-count));
            for(int i=0;i<count&&scroll+i<lines.size();i++){int y=52+i*15;g.fill(6,y,378,y+14,i%2==0?PANEL:FIELD);label(g,lines.get(scroll+i),11,y+3,362,PAPER);}
        }
        button(g,6,h-23,372,20,"Обновить • данные с начала учёта",false);
    }
    boolean click(int x,int y,int h){if(y>=27&&y<47&&x>=6&&x<378){page=Math.min(3,(x-6)/94);scroll=0;repaint();return false;}return y>=h-23&&y<h-3&&x>=6&&x<378;}
    void scroll(int step){scroll=Math.max(0,scroll-step);repaint();}
}
