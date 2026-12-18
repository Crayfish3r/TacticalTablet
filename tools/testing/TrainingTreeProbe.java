package com.makar.utopia.shop.client;

import com.makar.utopia.shop.TrainingSkill;
import com.makar.utopia.shop.TrainingSnapshot;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.imageio.ImageIO;

import static com.makar.utopia.shop.TrainingSkill.*;
import static com.makar.utopia.shop.client.TrainingLayout.*;
import static com.makar.utopia.shop.client.TrainingView.*;

public final class TrainingTreeProbe {
    private static void check(boolean ok,String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static TrainingSnapshot data(int tokens,TrainingSkill... skills) {
        int bits=0;
        for (var base:ROOTS) bits|=1<<base.ordinal();
        for (var skill:skills) bits|=1<<skill.ordinal();
        return new TrainingSnapshot(new UUID(1,2),1,bits,(1<<22)-1,tokens,3800,2,0,
                List.of(new TrainingSnapshot.Drink("Энергетик",305,3),
                        new TrainingSnapshot.Drink("Monster Original",350,0),
                        new TrainingSnapshot.Drink("Monster White",390,2),
                        new TrainingSnapshot.Drink("Monster VR45",520,1)),"Ну, что сегодня тренируем?");
    }

    private static final class Preview extends TrainingCanvas {
        final BufferedImage image;
        final Graphics2D g;
        Preview(int width,int height) {
            image=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
            g=image.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        }
        @Override void fill(Box box,int argb) {
            g.setColor(new Color(argb,true));
            g.fillRect(box.x(),box.y(),box.w(),box.h());
        }
        @Override void sprite(Sprite sprite,Box box) {
            check(box.w()*2<2048 && box.h()*2<2048,"atlas bounds");
            var tile=raster(sprite,box.w(),box.h(),sprite.size()==0?1:2);
            g.drawImage(tile,box.x(),box.y(),box.w(),box.h(),null);
        }
    }

    private static void preview(String file,TrainingLayout layout,TrainingView view,TrainingInput input) throws Exception {
        var canvas=new Preview(layout.width,layout.height);
        new TrainingRenderer(canvas,layout,view,input,key->key.equals("key.jump")?"Пробел":"Левый Ctrl").draw(1700);
        canvas.g.dispose();
        ImageIO.write(canvas.image,"png",new File(file));
    }

    public static void main(String[] args) throws Exception {
        for (int[] size:new int[][]{{1920,1080,1},{960,540,2},{640,360,3},{480,270,4},
                {320,240,2},{427,240,2},{375,667,2},{3440,1440,1},{320,240,1},{1280,240,1}}) {
            var layout=new TrainingLayout(size[0],size[1],size[2]);
            var view=new TrainingView();
            var sent=new ArrayList<Integer>();
            var input=new TrainingInput(view,layout,sent::add);
            check(layout.width*layout.scale<=size[0],"width");
            for (var dialog:Modal.values()) {
                var box=layout.modal(dialog,layout.maxScroll);
                check(box.y()>=layout.maxScroll && box.bottom()<=layout.height,"modal bounds");
            }
            view.update(data(0),layout,1000);
            check(view.status(VAULT)==Status.POOR && view.status(BREAKFALL)==Status.LOCKED,"token states");
            view.update(data(2,VAULT,TRICK_JUMP),layout,1100);
            for (int i=0;i<3;i++) {
                view.selectBranch(layout,i,1200);
                for (var n:layout.branches.get(i)) {
                    var b=n.box();
                    check(b.x()>layout.board.x() && b.right()<layout.board.right(),"node x");
                    check(b.y()>=GRAPH && b.bottom()<=GRAPH+490,"node y");
                    view.scroll=Math.min(layout.maxScroll,Math.max(0,b.cy()-layout.visible/2));
                    var hit=input.hit(layout.left+b.cx()*layout.scale,layout.top+(b.cy()-view.scroll)*layout.scale);
                    check(b.equals(hit),"hit "+n.skill());
                    input.activate(hit,1250);
                    check(view.selected==n.skill(),"selection");
                    if (layout.stacked && layout.maxScroll>0) {
                        check(layout.learn.bottom()<=view.scroll+layout.visible,"action in view");
                        input.activate(layout.back,1260);
                        check(view.scroll==0,"back to tree");
                    }
                }
            }
            view.selectBranch(layout,0,1300);
            view.selected=BREAKFALL;
            for (int i=0;i<14;i++) view.update(view.data,layout,1300+i*25);
            check(view.status(BREAKFALL)==Status.READY && view.status(VAULT)==Status.LEARNED,"real progress");
            boolean wide=size[0]==960;
            if (args.length>0 && (wide || size[0]==375))
                preview(args[0]+(wide?"-wide.png":"-compact.png"),layout,view,input);
            input.activate(layout.learn,1700);
            check(view.modal==Modal.LEARN && sent.isEmpty(),"confirmation");
            var modal=layout.modal(view.modal,view.scroll);
            if (wide && args.length>0) preview(args[0]+"-confirm.png",layout,view,input);
            input.activate(confirm(modal),1701);
            input.activate(confirm(modal),1702);
            check(sent.equals(List.of(BREAKFALL.ordinal())) && !view.data.knows(BREAKFALL),"server authority");
            view.update(data(1,VAULT,TRICK_JUMP,BREAKFALL),layout,2000);
            check(!view.pending && view.modal==null && view.data.knows(BREAKFALL),"confirmed");
            input.activate(layout.drinks,2000);
            if (wide && args.length>0) preview(args[0]+"-drinks.png",layout,view,input);
            input.activate(offer(layout.modal(view.modal,view.scroll),1),2000);
            check(sent.size()==1,"empty drink disabled");
            input.activate(offer(layout.modal(view.modal,view.scroll),0),2001);
            check(sent.get(1)==TrainingSnapshot.SELL,"sell");
            view.update(data(1),layout,2150);
            view.closeModal();
            input.activate(layout.exchange,2200);
            if (wide && args.length>0) preview(args[0]+"-exchange.png",layout,view,input);
            input.activate(offer(layout.modal(view.modal,view.scroll),0),2200);
            check(sent.get(2)==TrainingSnapshot.FUSES,"exchange");
        }
        System.out.println("TRAINING_TREE_PROBE PASSED");
    }
}
