package com.makar.utopia.shop;

import java.util.List;
import java.util.Random;
import static com.makar.utopia.shop.QuestType.*;

public final class ContractProgressionProbe {
    public static void main(String[] args) {
        expect(ContractOfferPolicy.tier(2,75)==0 && ContractOfferPolicy.tier(8,24)==0,"both rare requirements");
        expect(ContractOfferPolicy.tier(3,25)==1,"rare threshold");
        expect(ContractOfferPolicy.tier(7,75)==1 && ContractOfferPolicy.tier(8,74)==1,"both hard requirements");
        expect(ContractOfferPolicy.tier(8,75)==2,"hard threshold");
        var catalogue=List.of(EASY,MEDIUM,MEDIUM,HARD,RARE);
        for (int tier=0;tier<=2;tier++) {
            int rare=0,hard=0;
            for (int roll=0;roll<100;roll++) {
                var type=ContractOfferPolicy.extra(tier,roll);
                if (type==RARE) rare++;
                if (type==HARD) hard++;
            }
            expect(rare==(tier==0?0:tier==1?60:50) && hard==(tier==2?25:0),"category distribution");
            for (int seed=0;seed<100;seed++) {
                var jobs=ContractOfferPolicy.select(catalogue,t->t,tier,new Random(seed));
                expect(jobs.equals(ContractOfferPolicy.select(catalogue,t->t,tier,new Random(seed))),"reopen");
                expect(jobs.size()==(tier==0?2:3) && jobs.get(0)==EASY && jobs.get(1)==MEDIUM,"base slots");
                for (var type:jobs) expect(ContractFlow.unlocked(type,tier),"locked in draw");
            }
        }
    }

    private static void expect(boolean ok,String name) {
        if (!ok) throw new AssertionError(name);
    }
}
