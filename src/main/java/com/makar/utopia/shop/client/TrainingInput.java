package com.makar.utopia.shop.client;

import com.makar.utopia.shop.TrainingSnapshot;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import static com.makar.utopia.shop.client.TrainingLayout.*;
import static com.makar.utopia.shop.client.TrainingView.*;

final class TrainingInput {
    private final TrainingView view;
    private final TrainingLayout layout;
    private final IntConsumer send;

    TrainingInput(TrainingView view, TrainingLayout layout, IntConsumer send) {
        this.view=view;
        this.layout=layout;
        this.send=send;
    }

    private List<Box> targets() {
        var list=new ArrayList<Box>();
        if (view.data==null) return list;
        if (view.modal!=null) {
            var box=layout.modal(view.modal,view.scroll);
            boolean learning=view.modal==Modal.LEARN;
            list.add(dismiss(box,learning));
            if (learning) list.add(confirm(box));
            else {
                int count=view.modal==Modal.EXCHANGE?2:TrainingSnapshot.DRINK_COUNT;
                for (int i=0;i<count;i++) list.add(offer(box,i));
            }
        } else {
            for (int i=0;i<3;i++) list.add(layout.tab(i));
            for (var node:layout.branches.get(view.branch)) list.add(node.box());
            if (layout.stacked && layout.maxScroll>0) list.add(layout.back);
            list.add(layout.learn);
            list.add(layout.exchange);
            list.add(layout.drinks);
        }
        return list;
    }

    Box hit(double x,double y) {
        double localX=(x-layout.left)/layout.scale;
        double localY=(y-layout.top)/layout.scale+view.scroll;
        for (var target:targets()) if (target.contains(localX,localY)) return target;
        return null;
    }

    void focus(int direction) {
        var list=targets();
        if (list.isEmpty()) return;
        int previous=list.indexOf(view.focus);
        view.focus=list.get(Math.floorMod(previous<0 && direction<0?-1:previous+direction,list.size()));
        if (view.modal==null) {
            int target=Math.max(view.focus.bottom()+8-layout.visible,Math.min(view.scroll,view.focus.y()-8));
            view.scroll=Math.max(0,Math.min(target,layout.maxScroll));
        }
    }

    void scroll(double amount) {
        if (view.modal==null)
            view.scroll=Math.max(0, Math.min(layout.maxScroll,view.scroll-(int)Math.round(amount*65)));
    }

    private void request(int action,long now) {
        // The server's TRAINING bucket refills once per three ticks.
        if (view.pendingSince!=0 && now-view.pendingSince<150) return;
        view.pending=true;
        view.pendingSince=now;
        view.warning="";
        send.accept(action);
    }

    boolean enabled(int index) {
        if (view.pending) return false;
        return switch (view.modal) {
            case DRINKS -> view.data.drinks().get(index).count()>0;
            case EXCHANGE -> index==0?view.data.fuses()>=2:view.data.batteries()>=1;
            case LEARN -> view.status(view.selected)==Status.READY;
        };
    }

    void activate(Box target,long now) {
        if (target==null || view.data==null) return;
        if (view.modal!=null) {
            var box=layout.modal(view.modal,view.scroll);
            boolean learning=view.modal==Modal.LEARN;
            if (target.equals(dismiss(box,learning))) view.closeModal();
            else if (learning) {
                if (target.equals(confirm(box)) && enabled(0)) request(view.selected.ordinal(),now);
            } else {
                int count=view.modal==Modal.EXCHANGE?2:TrainingSnapshot.DRINK_COUNT;
                for (int i=0;i<count;i++) {
                    if (target.equals(offer(box,i)) && enabled(i)) {
                        int base=view.modal==Modal.EXCHANGE?TrainingSnapshot.FUSES:TrainingSnapshot.SELL;
                        request(base+i,now);
                        return;
                    }
                }
            }
            return;
        }
        for (int i=0;i<3;i++) {
            if (target.equals(layout.tab(i))) {
                view.selectBranch(layout,i,now);
                return;
            }
        }
        for (var node:layout.branches.get(view.branch)) {
            if (target.equals(node.box())) {
                view.selected=node.skill();
                view.selectionTime=now;
                if (layout.stacked) {
                    view.scroll=Math.min(layout.maxScroll,layout.detail.y());
                    if (view.focus!=null) view.focus=layout.learn;
                }
                return;
            }
        }
        if (layout.stacked && target.equals(layout.back)) {
            view.scroll=0;
            if (view.focus!=null) view.focus=layout.tab(view.branch);
            return;
        }
        if (view.pending) return;
        if (target.equals(layout.exchange)) view.modal=Modal.EXCHANGE;
        if (target.equals(layout.drinks)) view.modal=Modal.DRINKS;
        if (target.equals(layout.learn) && view.data.recoverToken()) { request(TrainingSnapshot.RECOVER,now); return; }
        if (target.equals(layout.learn) && view.status(view.selected)==Status.READY) view.modal=Modal.LEARN;
        if (view.modal!=null) {
            view.focus=dismiss(layout.modal(view.modal,view.scroll),view.modal==Modal.LEARN);
            view.hover=null;
        }
    }
}
