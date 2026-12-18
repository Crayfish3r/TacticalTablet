package com.makar.utopia.tutorial;

import static com.makar.utopia.tutorial.TutorialRules.*;
import static com.makar.utopia.tutorial.TutorialRules.Step.*;

/** Regression of original bits, stage-01 batching and backwards compatibility. */
public final class TutorialStage01Probe {
    private static int checks;
    private static void check(boolean ok) { checks++; if (!ok) throw new AssertionError("check "+checks); }
    public static void main(String[] args) {
        check(TABLET.bit==1 && PAN.bit==2 && ZOOM.bit==4 && RECENTER.bit==8 && MARKER.bit==16
                && CONTRACTS.bit==32 && REPUTATION.bit==64 && MARKET.bit==128);
        check(Integer.bitCount(INTRO)==6 && (INTRO&(RECENTER.bit|MARKET.bit))==0);
        for (int m=0;m<256;m++) {
            check(validSnapshot(m));
            check(validClient(m)==((m&MARKER.bit)==0));
            check(completed(m)==Integer.bitCount(m&INTRO));
            check(next(m,false)==(introDone(m)?null:TABLET));
            var n=next(m,true);
            check(introDone(m)?n==HILL_SHOP:n!=null && !n.retired() && !done(m,n));
            for (int c=0;c<256;c++) if (validClient(c)) {
                int next=mergeClient(m,c);
                check(next==(m|c)); check((next&MARKER.bit)==(m&MARKER.bit));
                check(mergeClient(next,c)==next);
            }
        }
        check(!validSnapshot(-1) && !validSnapshot(1<<19) && !validClient(-1));
        try { mergeClient(0,MARKER.bit); throw new AssertionError("server-only accepted"); }
        catch (IllegalArgumentException expected) { checks++; }
        check((mergeClient(1<<20,TABLET.bit)&(1<<20))!=0);
        var p=new TutorialProgress();
        check(!p.observe(TABLET) && !p.known());
        p.accept(true,true,0);
        check(p.next(false)==TABLET && p.next(true)==TABLET);
        check(!p.observe(MARKET) && !p.observe(RECENTER));
        check(p.observe(PAN) && p.observe(TABLET) && !p.observe(TABLET) && !p.observe(MARKER));
        check(p.pending()==(PAN.bit|TABLET.bit));
        p.accept(true,true,0);
        check(p.pending()==(PAN.bit|TABLET.bit));
        p.accept(true,true,TABLET.bit|MARKER.bit);
        check(p.pending()==PAN.bit && done(p.effective(),MARKER));
        p.contextChanged(); check(!p.active() && !p.known() && p.pending()==PAN.bit);
        p.accept(false,false,0); check(p.known() && !p.active() && p.pending()==PAN.bit);
        p.accept(true,true,TABLET.bit|MARKER.bit|PAN.bit); check(p.pending()==0);
        check(p.observe(ZOOM)); p.accept(true,false,TABLET.bit|MARKER.bit|PAN.bit);
        check(!p.active() && p.pending()==0 && p.next(true)==null);
        p.accept(true,true,ALL); check(p.next(true)==null && p.next(false)==null);
        p.reset(); check(!p.known() && p.effective()==0);
        System.out.println("TutorialStage01Probe: "+checks+" checks passed");
    }
}
