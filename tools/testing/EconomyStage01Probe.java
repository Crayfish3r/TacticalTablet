package com.makar.utopia.shop;

/** Standalone JDK 17+ regression probe, no Forge/Gradle needed. */
public final class EconomyStage01Probe {
    private static long cases;
    private static void check(boolean ok,String message) {
        cases++;
        if (!ok) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        var r=EconomyMath.DEFAULT;
        check(EconomyMath.ask(10000,0,10,0,r)==16000,"scarcity ask");
        check(EconomyMath.ask(10000,10,10,0,r)==10000,"normal ask");
        check(EconomyMath.ask(10000,20,10,0,r)==8000,"surplus ask");
        check(EconomyMath.bid(5000,0,10,r)==8000,"scarcity bid");
        check(EconomyMath.bid(5000,10,10,r)==5000,"normal bid");
        check(EconomyMath.bid(5000,20,10,r)==1750,"surplus bid");
        check(EconomyMath.adjust(9,2,10)==-1,"reject overflow, no lost goods");
        check(EconomyMath.adjust(9,1,10)==10,"exact full warehouse");
        check(EconomyMath.adjust(11,-1,8)==10,"legacy excess can be sold to players");
        check(EconomyMath.adjust(11,1,8)==-1,"legacy excess cannot grow");
        check(EconomyMath.adjust(0,-1,10)==-1,"last unit race");
        check(EconomyMath.room(14,10)==0,"no room after config reduction");
        // Same-store purchase -> sell-back for all reputations, stock positions and bundle sizes.
        for (var settings:new EconomyMath.Rates[]{r,new EconomyMath.Rates(200,80,200,90,1),new EconomyMath.Rates(0,0,0,0,5)}) {
            for (int normal:new int[]{1,3,10,32,180}) {
                for (int bundle:new int[]{1,3,6,30,60}) {
                    for (int stock=bundle;stock<=bundle+4*normal;stock++) {
                        for (int discount:new int[]{0,3,5,8,12}) {
                            long ask=EconomyMath.ask(1234L*bundle,stock,normal,discount,settings);
                            long total=0,previous=Long.MAX_VALUE;
                            for(int i=0;i<bundle;i++) {
                                int n=stock-bundle+i;
                                long cap=EconomyMath.cap(EconomyMath.ask(1234L*bundle,n+bundle,normal,12,settings),bundle,settings);
                                long bid=Math.min(EconomyMath.bid(1000,n,normal,settings),cap);
                                check(bid<=previous,"marginal price cannot rise while filling");
                                total+=bid; previous=bid;
                            }
                            check(total<ask,"same-store bundle arbitrage");
                        }
                    }
                }
            }
        }
        // A discounted alternate bundle must cap buyback even for customers without that offer.
        int normal=12, maxBundle=6, stock=18;
        long paid=EconomyMath.ask(550,stock,normal,12,r);
        long back=0;
        for(int i=0;i<6;i++) {
            int projected=stock-6+i+maxBundle;
            long cap=Math.min(EconomyMath.cap(EconomyMath.ask(300,projected,normal,12,r),3,r),
                    EconomyMath.cap(EconomyMath.ask(550,projected,normal,12,r),6,r));
            back+=Math.min(EconomyMath.bid(50,stock-6+i,normal,r),cap);
        }
        check(back<paid,"alternate bundle arbitrage");
        System.out.println("ECONOMY_STAGE_01_PROBE PASSED: "+cases+" assertions");
    }
}
