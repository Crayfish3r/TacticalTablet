package com.makar.utopia.tutorial;

import static com.makar.utopia.tutorial.TutorialRules.*;
import static com.makar.utopia.tutorial.TutorialRules.Step.*;

public final class TutorialStage01Probe {
    private static int checks;
    private static void check(boolean ok) { checks++; if (!ok) throw new AssertionError("check "+checks); }
    public static void main(String[] args) {
        int bits=0;
        for (var s:Step.values()) { check(Integer.bitCount(s.bit)==1 && (bits&s.bit)==0); bits|=s.bit; }
        check(bits==ALL && COUNT==8);
        for (int m=0;m<=ALL;m++) {
            check(validSnapshot(m));
            check(validClient(m)==((m&MARKER.bit)==0));
            check(completed(m)==Integer.bitCount(m));
            check(next(m,false)==(done(m,TABLET)?null:TABLET));
            var n=next(m,true);
            check(n==null ? (m&~TABLET.bit)==(ALL&~TABLET.bit) : n!=TABLET && !done(m,n));
            for (int c=0;c<=ALL;c++) if (validClient(c)) {
                int next=mergeClient(m,c);
                check(next==(m|c)); check((next&MARKER.bit)==(m&MARKER.bit));
                check(mergeClient(next,c)==next);
            }
        }
        check(!validSnapshot(-1) && !validSnapshot(256) && !validClient(-1) && !validClient(256));
        try { mergeClient(0,MARKER.bit); throw new AssertionError("server-only accepted"); }
        catch (IllegalArgumentException expected) { checks++; }
        check((mergeClient(1<<20,TABLET.bit)&(1<<20))!=0);
        var p=new TutorialProgress();
        check(!p.observe(TABLET) && !p.known());
        p.accept(true,true,0);
        check(p.next(false)==TABLET && p.next(true)==PAN);
        check(p.observe(MARKET) && p.observe(TABLET) && !p.observe(TABLET) && !p.observe(MARKER));
        check(p.pending()==(MARKET.bit|TABLET.bit) && p.next(false)==null);
        p.accept(true,true,0); // write failed
        check(p.pending()==(MARKET.bit|TABLET.bit));
        p.accept(true,true,TABLET.bit|MARKER.bit);
        check(p.pending()==MARKET.bit && done(p.effective(),MARKER));
        p.contextChanged(); check(!p.active() && !p.known() && p.pending()==MARKET.bit);
        p.accept(false,false,0); check(p.known() && !p.active() && p.pending()==MARKET.bit);
        p.accept(true,true,TABLET.bit|MARKER.bit|MARKET.bit); check(p.pending()==0);
        check(p.observe(PAN)); p.accept(true,false,TABLET.bit|MARKER.bit|MARKET.bit);
        check(!p.active() && p.pending()==0 && p.next(true)==null);
        p.accept(true,true,ALL); check(p.next(true)==null && p.next(false)==null);
        p.reset(); check(!p.known() && p.effective()==0);
        System.out.println("TutorialStage01Probe: "+checks+" checks passed");
    }
}
