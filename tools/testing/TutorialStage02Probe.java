package com.makar.utopia.tutorial;

import static com.makar.utopia.tutorial.TutorialRules.*;
import static com.makar.utopia.tutorial.TutorialRules.Step.*;

public final class TutorialStage02Probe {
    private static int checks;
    private static void check(boolean ok) { checks++; if (!ok) throw new AssertionError("check "+checks); }
    private static Step w(int m,boolean doc,boolean port,boolean tool,boolean med,boolean trainer,boolean resources,boolean sale) {
        return world(m,doc,port,tool,med,trainer,resources,sale);
    }
    public static void main(String[] args) {
        int bits=0, client=0;
        for (var s:Step.values()) {
            check(Integer.bitCount(s.bit)==1 && (bits&s.bit)==0); bits|=s.bit;
            if(s.client) client|=s.bit;
            else { check(!validClient(s.bit));try{mergeClient(0,s.bit);throw new AssertionError("server-only");}catch(IllegalArgumentException expected){checks++;} }
        }
        check(bits==ALL && client==CLIENT && COUNT==17);
        for (int m=0;m<=ALL;m++) {
            check(validSnapshot(m)); check(validClient(m)==((m&~CLIENT)==0));
            check(completed(m)==Integer.bitCount(m&ACTIVE));
            var n=next(m,true);
            check(n==null || !done(m,n) && !n.retired() && (n!=MARKET_DATA && n!=MARKET_HISTORY || introDone(m)&&done(m,HILL_SHOP)));
            var step=w(m,false,false,false,false,false,false,false);
            check(step==null || step==TABLET&&!introDone(m) || !done(m,step)&&!step.retired());
        }
        int m=INTRO;
        check(w(m,false,false,false,false,true,false,false)==HILL_SHOP);
        check(next(m,true)==HILL_SHOP);
        m|=HILL_SHOP.bit;
        check(w(m,true,false,false,false,true,false,false)==DOC);
        check(w(m,false,true,false,false,true,false,false)==CROWBAR);
        check(w(m,false,false,false,true,true,false,false)==MED_USE);
        check(w(m,false,false,false,false,true,false,true)==SELL);
        check(next(m,true)==MARKET_DATA);
        m|=MARKET_DATA.bit;
        check(next(m,true)==MARKET_HISTORY);
        m|=MARKET_HISTORY.bit;
        check(next(m,true)==null);
        check(w(m,false,false,false,false,true,false,false)==null);
        check(w(m,false,false,false,false,true,true,false)==EDIK);
        check(w(m,false,false,false,false,false,true,false)==null);
        check(w(m|SELL.bit,false,false,false,false,true,false,false)==EDIK);
        check(w(m|EDIK.bit|SKILL.bit,false,false,false,false,true,true,false)==null);
        check(near(5.5,.5,.5,0,0,0)); check(!near(5.50001,.5,.5,0,0,0));
        check(near(.5,5.5,.5,0,0,0)); check(!near(.5,5.50001,.5,0,0,0));
        check(near(3.5,4.5,.5,0,0,0)); check(!near(3.5,4.5,.51,0,0,0));
        check(near(-9.5,-19.5,-29.5,-10,-20,-30));
        var p=new TutorialProgress();p.accept(true,true,INTRO);
        check(p.observe(HILL_SHOP) && p.observe(MARKET_DATA) && !p.observe(BUY));
        p.accept(true,true,INTRO);check(p.pending()==(HILL_SHOP.bit|MARKET_DATA.bit));
        p.accept(true,true,INTRO|HILL_SHOP.bit|BUY.bit);check(p.pending()==MARKET_DATA.bit);
        p.accept(true,true,INTRO|HILL_SHOP.bit|BUY.bit|MARKET_DATA.bit);check(p.pending()==0);
        System.out.println("TutorialStage02Probe: "+checks+" checks passed");
    }
}
