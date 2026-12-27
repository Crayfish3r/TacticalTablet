package com.makar.utopia.shop.client;

import com.makar.utopia.shop.TrainingSkill;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.makar.utopia.shop.client.TrainingCanvas.*;
import static com.makar.utopia.shop.client.TrainingLayout.*;
import static com.makar.utopia.shop.client.TrainingView.*;

final class TrainingRenderer {
    private static final int PAPER=0xe3e5dc, MUTED=0x9ba6a2, GREEN=0xa4bc78, GOLD=0xe0b76c,
            LINE=0x394243, PANEL=0x202627, BOARD_BG=0x191f20, FIELD=0x3c4544;
    private static final Pattern WORD=Pattern.compile("\\{(key\\.[a-z_\\.]+)}|[^\\s{]+");
    private final TrainingCanvas g;
    private final TrainingLayout layout;
    private final TrainingView v;
    private final TrainingInput input;
    private final Function<String,String> binding;
    private long now;

    TrainingRenderer(TrainingCanvas graphics, TrainingLayout layout, TrainingView view,
                     TrainingInput input, Function<String,String> binding) {
        this.g=graphics;
        this.layout=layout;
        this.v=view;
        this.input=input;
        this.binding=binding;
    }

    private static int tint(int rgb,float light) {
        int result=0;
        for (int shift=0;shift<=16;shift+=8) {
            int channel=rgb>>shift & 255;
            result|=Math.min(255,Math.round(channel*(1+light*.2f)))<<shift;
        }
        return result;
    }

    void draw(long now) {
        this.now=now;
        int w=layout.width;
        for (int i=1;i<=12;i++) g.fill(new Box(-i,4-i,w+i*2,layout.height+i*2),0x08000000);
        g.panel(new Box(0,0,w,layout.height),0x151a1b,0x45504a);
        g.rect(1,1,w-2,TOP-1,0x1f2725);
        g.rect(1,TOP-1,w-2,1,LINE);
        var avatar=new Box(23,28,45,45);
        g.panel(avatar,0x303c2c,0x71825b);
        g.center("Э",avatar.cx(),avatar.cy(),23,BOLD,0xbbc99e);
        g.text("U T O P I A   /   Л А Г Е Р Ь",80,25,10,BOLD,0xa6b492);
        g.text("Эдик · Обучение",80,49,22,BOLD,PAPER);
        g.text("ParCool / Физическая подготовка",80,75,12,PLAIN,MUTED);
        if (v.data==null) {
            g.center("Получаем данные обучения…",w/2,layout.visible/2,16,PLAIN,MUTED);
            return;
        }
        int walletWidth=Math.max(100,g.width(money(v.data.balance()),20,BOLD)+20);
        int start=Math.max(292,w-22-walletWidth-268);
        counter(start,"Навыки",Integer.bitCount(v.data.learned())+" / "+TrainingSkill.values().length,PAPER,98);
        counter(start+120,"Жетоны тренера","◆ "+v.data.tokens(),GOLD,122);
        counter(start+268,"Кошелёк",money(v.data.balance()),PAPER,w-start-288);
        for (int i=0;i<3;i++) tab(i);
        graph();
        detail();
        g.rect(1,layout.footer,w-2,57,0x1d2423);
        g.rect(1,layout.footer,w-2,1,LINE);
        String quote=v.warning.isEmpty()?"«"+v.data.quote()+"»":v.warning;
        var lines=wrap(quote,layout.exchange.x()-32,14,ITALIC);
        int base=layout.footer+29-(lines.size()-1)*9;
        for (String line:lines) {
            g.text(line,18,base,14,ITALIC,0xc4cdc0);
            base+=18;
        }
        button(layout.exchange,"Обмен деталей на жетоны",false,!v.pending);
        button(layout.drinks,"Сдать товары",false,!v.pending);
        if (v.modal!=null) modal();
        if (v.focus!=null) g.outline(v.focus.grow(3),GOLD,2);
        if (layout.maxScroll>0 && v.modal==null) {
            int thumb=layout.visible*layout.visible/layout.height;
            int y=v.scroll+v.scroll*(layout.visible-thumb)/layout.maxScroll;
            g.rect(w-6,y,3,thumb,0x88938c);
        }
    }

    private static String money(long cents) {
        return "$"+cents/100+"."+(cents%100<10?"0":"")+cents%100;
    }

    private void counter(int x,String label,String value,int color,int limit) {
        g.rect(x,28,1,44,LINE);
        g.text(label,x+16,37,11,PLAIN,MUTED);
        int size=fit(value,limit-16,20,BOLD);
        g.text(value,x+16,59,size,BOLD,color);
    }

    private void tab(int i) {
        var box=layout.tab(i);
        boolean active=i==v.branch;
        g.panel(box,tint(active?0x2c382a:0x222929,v.light(box)),active?0x9bb674:LINE);
        if (active) g.rect(box.x()+1,box.y()+1,box.w()-2,3,GREEN);
        int x=box.x()+13;
        g.text(TABS.get(i),x,box.y()+20,14,BOLD,PAPER);
        g.right(v.count(layout,i)+" / "+layout.branches.get(i).size(),box.right()-13,box.y()+20,14,PLAIN,0xd8e0cb);
        g.text(SUBTITLES.get(i),x,box.y()+41,11,PLAIN,MUTED);
        g.rect(x,box.bottom()-14,box.w()-26,3,0x414a43);
        g.rect(x,box.bottom()-14,Math.round((box.w()-26)*v.bar(i)),3,GREEN);
    }

    private void graph() {
        var b=layout.board;
        g.panel(b,BOARD_BG,LINE);
        g.text(TABS.get(v.branch).toUpperCase(Locale.ROOT),b.x()+15,BOARD+21,13,BOLD,PAPER);
        g.right("Выберите приём · линии показывают зависимости",b.right()-14,BOARD+21,11,PLAIN,MUTED);
        g.rect(b.x()+1,GRAPH-1,b.w()-2,1,0x303939);
        g.dots(new Box(b.x()+1,GRAPH,b.w()-2,490));
        for (int i=0;i<4-v.branch;i++)
            g.center(TIERS.get(i),layout.column(i)+b.w()/10,GRAPH+17,10,PLAIN,0x88938c);
        var nodes=layout.branches.get(v.branch);
        TrainingSkill hot=v.selected;
        for (var n:nodes) if (n.box().equals(v.hover)) hot=n.skill();
        for (var n:nodes) if (n.skill().parent!=null) edge(nodes,n,false);
        for (var n:nodes) if (n.skill().parent!=null && ancestor(n.skill(),hot)) edge(nodes,n,true);
        for (var n:nodes) node(n,hot);
        int legendY=GRAPH+490;
        g.rect(b.x(),legendY,b.w(),1,LINE);
        int x=b.x()+14;
        for (var state:List.of(Status.LEARNED,Status.READY,Status.LOCKED)) {
            String label=state==Status.LEARNED?"Изучено":state==Status.READY?"Можно изучить":"Требуется навык";
            g.outline(new Box(x,legendY+15,9,9),state==Status.LOCKED?0xa7b0af:state.accent,1);
            g.text(label,x+14,legendY+19,11,PLAIN,0xbdc6c0);
            x+=g.width(label,11,PLAIN)+31;
        }
        g.text("◆ 1 — стоимость изучения",x,legendY+19,11,PLAIN,0xbdc6c0);
    }

    private void edge(List<Node> nodes,Node node,boolean highlighted) {
        var state=v.status(node.skill());
        Box parent=null;
        for (var n:nodes) if (n.skill()==node.skill().parent) parent=n.box();
        if (parent==null) return;
        int x1=parent.right(),y1=parent.cy(),x2=node.box().x(),y2=node.box().cy(),mid=(x1+x2)/2;
        int color=state==Status.LEARNED?0x8aa36a:state==Status.READY?0xbd9858:0x505c5d;
        if (highlighted) color=state==Status.LEARNED?GREEN:GOLD;
        boolean dashed=state==Status.LOCKED || state==Status.UNAVAILABLE;
        int thick=highlighted?3:2;
        segment(x1,y1,mid-x1,true,thick,color,dashed);
        segment(mid,Math.min(y1,y2),Math.abs(y1-y2),false,thick,color,dashed);
        segment(mid,y2,x2-mid,true,thick,color,dashed);
    }

    private void segment(int x,int y,int length,boolean horizontal,int t,int color,boolean dashed) {
        for (int i=0;i<length;i+=dashed?9:length) {
            int run=dashed?Math.min(4,length-i):length;
            if (horizontal) g.rect(x+i,y-1,run,t,color);
            else g.rect(x-1,y+i,t,run,color);
        }
    }

    private void node(Node node,TrainingSkill hot) {
        var skill=node.skill();
        var box=node.box();
        Status state=v.status(skill);
        float hover=v.light(box);
        g.fill(new Box(box.x()-1,box.y()+2,box.w()+2,box.h()+1),0x42000000);
        g.panel(box,tint(state.bg,hover),tint(state.edge,hover));
        if (skill==v.selected) {
            int pulse=(int)(2*Math.max(0,1-(now-v.selectionTime)/180f));
            g.outline(box.grow(4+pulse),0xf1cf8c,2);
        } else if (ancestor(skill,hot)) g.outline(box.grow(1),GOLD,1);
        var icon=new Box(box.x()+9,box.cy()-14,28,28);
        g.outline(icon,state.accent,1);
        g.icon(TrainingIcon.of(skill),icon.cx(),icon.cy(),21,state.accent);
        int x=icon.right()+6,w=box.right()-x-6;
        int size=12;
        var lines=wrap(skill.title,w,size,BOLD);
        while (lines.size()>2 && size>9) lines=wrap(skill.title,w,--size,BOLD);
        int y=box.cy()-7-(lines.size()-1)*7;
        for (String line:lines) {
            g.text(line,x,y,fit(line,w,size,BOLD),BOLD,state.ink);
            y+=14;
        }
        String label=skill.parent==null?"✓ БАЗОВЫЙ":state.label;
        g.text(label,x,y,fit(label,w,9,PLAIN),PLAIN,state.accent);
    }

    private int fit(String text,int width,int size,int style) {
        while (size>7 && g.width(text,size,style)>width) size--;
        return size;
    }

    private List<String> wrap(String text,int width,int size,int style) {
        List<String> lines=new ArrayList<>();
        String line="";
        for (String word:text.split(" ")) {
            String next=line.isEmpty()?word:line+" "+word;
            if (!line.isEmpty() && g.width(next,size,style)>width) {
                lines.add(line);
                line=word;
            } else line=next;
        }
        lines.add(line);
        return lines;
    }

    private int paragraph(String text,int x,int y,int width,int size,int spacing,int color) {
        for (String line:wrap(text,width,size,PLAIN)) {
            g.text(line,x,y+spacing/2,fit(line,width,size,PLAIN),PLAIN,color);
            y+=spacing;
        }
        return y;
    }

    private int field(String title,int x,int y,int w) {
        g.rect(x,y,w,1,FIELD);
        g.text(title,x,y+17,10,BOLD,0xa1ada6);
        return y+30;
    }

    private int controls(String controls,int x,int y,int width) {
        var words=WORD.matcher(controls);
        int cursor=x;
        while (words.find()) {
            boolean key=words.group(1)!=null;
            String value=key?binding.apply(words.group(1)):words.group();
            int size=fit(value,width-12,key?11:14,PLAIN);
            int length=g.width(value,size,PLAIN)+(key?12:0);
            if (cursor>x && words.start()>0 && controls.charAt(words.start()-1)==' ') cursor+=4;
            if (cursor+length>x+width) {
                y+=22;
                cursor=x;
            }
            if (key) g.panel(new Box(cursor,y+1,length,19),0x303a38,0x4d5b54);
            g.text(value,cursor+(key?6:0),y+10,size,PLAIN,key?0xe3d3a9:PAPER);
            cursor+=length;
        }
        return y+22;
    }

    private void detail() {
        var b=layout.detail;
        var skill=v.selected;
        var state=v.status(skill);
        g.panel(b,PANEL,LINE);
        int x=b.x()+16, y=b.y()+54;
        int w=layout.stacked?(b.w()-52)/2:b.w()-32;
        g.text("КАРТОЧКА ПРИЁМА",x,b.y()+19,11,BOLD,0xa7b49e);
        if (layout.stacked && layout.maxScroll>0) button(layout.back,"К дереву",false,true);
        g.rect(b.x()+1,b.y()+38,b.w()-2,1,LINE);
        var icon=new Box(x,y,50,50);
        g.panel(icon,0x363024,0xb69863);
        g.icon(TrainingIcon.of(skill),icon.cx(),icon.cy(),33,GOLD);
        int titleWidth=w-60;
        var title=wrap(skill.title,titleWidth,19,BOLD);
        int base=y+(title.size()==1?14:7);
        for (String line:title) {
            g.text(line,x+60,base,fit(line,titleWidth,19,BOLD),BOLD,PAPER);
            base+=22;
        }
        g.text(state.title,x+60,base,fit(state.title,titleWidth,11,BOLD),BOLD,GOLD);
        y=paragraph(skill.description,x,y+69,w,14,20,0xd4dad1);
        y=controls(skill.controls,x,field("УПРАВЛЕНИЕ",x,y+15,w),w);
        if (layout.stacked) {
            x+=w+20;
            y=b.y()+39;
        }
        y=field("УСЛОВИЯ",x,y+15,w);
        if (skill.parent==null) {
            g.text("✓ Базовый навык · бесплатно",x,y+10,14,PLAIN,GREEN);
            y+=20;
        } else {
            boolean learned=v.data.knows(skill.parent);
            String parent=(learned?"✓ ":"◇ ")+skill.parent.title;
            g.text(parent,x,y+10,fit(parent,w,14,PLAIN),PLAIN,learned?GREEN:GOLD);
            boolean paid=v.data.knows(skill);
            boolean enough=v.data.tokens()>0;
            String tokens=paid?"✓ Уже изучено":(enough?"✓ ":"◇ ")+"Жетоны: "+v.data.tokens()+" / 1";
            g.text(tokens,x,y+30,14,PLAIN,paid || enough?GREEN:GOLD);
            y+=40;
        }
        var children=skill.children();
        String next=children.isEmpty()?"Конечный приём ветки":
                children.stream().map(child->child.title).collect(Collectors.joining(" · "));
        int nextTop=field("ОТКРЫВАЕТ ДАЛЬШЕ",x,y+15,w);
        int priceY=layout.learn.y()-43;
        int size=14;
        while (size>10 && nextTop+wrap(next,w,size,PLAIN).size()*(size+5)>priceY-3) size--;
        paragraph(next,x,nextTop,w,size,size+5,0xd4dad1);
        x=b.x()+16;
        g.rect(x,priceY,b.w()-32,1,FIELD);
        g.text("Стоимость",x,priceY+21,14,PLAIN,0xc4ccc3);
        g.right(skill.parent==null?"Бесплатно":"◆ 1 жетон",b.right()-16,priceY+21,16,BOLD,GOLD);
        boolean recover=v.data.recoverToken();
        button(layout.learn,v.pending?"ОЖИДАНИЕ…":recover?"ВЕРНУТЬ УЧЕБНЫЙ ЖЕТОН":state.action,true,(recover || state==Status.READY) && !v.pending);
        g.text(recover?"Только для текущего задания.":state.hint,x,layout.learn.bottom()+18,11,PLAIN,MUTED);
    }

    private void button(Box b,String label,boolean primary,boolean enabled) {
        int bg=!enabled?0x303837:primary?0xd3aa5e:0x2b3530;
        int edge=!enabled?0x495652:primary?0xdfb86e:0x53615a;
        int ink=!enabled?0x9aa7a3:primary?0x171c18:PAPER;
        float hover=enabled?v.light(b):0;
        g.panel(b,tint(bg,hover),tint(edge,hover));
        int style=primary?BOLD:PLAIN;
        g.center(label,b.cx(),b.cy(),fit(label,b.w()-12,primary?14:12,style),style,ink);
    }

    private void modal() {
        var modal=v.modal;
        var b=layout.modal(modal,v.scroll);
        int x=b.x()+20,y=b.y();
        g.fill(new Box(-layout.width,v.scroll-layout.height,layout.width*3,layout.height*3),0xaa000000);
        g.fill(b.grow(8),0x30000000);
        g.panel(b,0x222b28,0x7d8e70);
        String title=switch (modal) {
            case LEARN -> "Изучить приём?";
            case EXCHANGE -> "Обмен деталей на жетон";
            case DRINKS -> "Сдать энергетики и жетоны";
        };
        g.text(title,x,y+32,19,BOLD,PAPER);
        if (modal==Modal.LEARN) {
            g.text(v.selected.title,x,y+70,15,PLAIN,PAPER);
            g.text("◆ Жетоны: "+v.data.tokens()+"  →  "+(v.data.tokens()-1),x,y+105,15,BOLD,GOLD);
            button(confirm(b),v.pending?"Ожидание…":"Изучить",true,input.enabled(0));
        } else {
            boolean exchange=modal==Modal.EXCHANGE;
            String balance=exchange?"◆ "+v.data.tokens()+"  ·  Обмен за один раз":"Кошелёк  "+money(v.data.balance())+"  ·  Продажа по одному предмету";
            g.text(balance,x,y+55,12,PLAIN,MUTED);
            int count=exchange?2:v.data.drinks().size();
            for (int i=0;i<count;i++) {
                String name,price;
                int owned;
                if (exchange) {
                    name=i==0?"2 предохранителя":"1 аккумулятор";
                    price="◆ 1 жетон";
                    owned=i==0?v.data.fuses():v.data.batteries();
                } else {
                    var drink=v.data.drinks().get(i);
                    name=drink.name();
                    owned=drink.count();
                    price="+ "+money(drink.price());
                }
                var row=offer(b,i);
                boolean enabled=input.enabled(i);
                g.panel(row,tint(0x2b3530,enabled?v.light(row):0),enabled?0x718959:0x495652);
                g.text(name,row.x()+12,row.cy(),14,BOLD,enabled?PAPER:MUTED);
                g.text("В сумке · "+owned,row.x()+188,row.cy(),12,PLAIN,MUTED);
                g.right(price,row.right()-12,row.cy(),14,BOLD,enabled?GOLD:MUTED);
            }
            String quote=v.pending?"Ожидание ответа…":v.warning.isEmpty()?v.data.quote():v.warning;
            paragraph(quote,x,b.bottom()-100,b.w()-40,12,16,0xc4cdc0);
        }
        button(dismiss(b,modal==Modal.LEARN),modal==Modal.LEARN?"Отмена":"Закрыть",false,true);
    }
}
