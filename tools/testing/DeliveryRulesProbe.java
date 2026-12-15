package com.makar.utopia.shop;

import java.nio.file.*;
import java.util.*;
import static com.makar.utopia.shop.DeliveryRules.*;
import static com.makar.utopia.shop.DeliveryRules.Stage.*;

public final class DeliveryRulesProbe {
    static void check(boolean ok,String name) {
        if (!ok) throw new AssertionError(name);
    }

    public static void main(String[] args) throws Exception {
        var before=ContractBook.parse(Files.readString(Path.of("src/main/resources/defaults/utopia/contracts.json")));
        var after=before.withPartners();
        for (int i=0;i<100;i++) {
            var id=new UUID(31,i);
            check(before.rotation(id,i).stream().map(ContractBook.Job::id).toList().equals(
                    after.rotation(id,i).stream().map(ContractBook.Job::id).toList()),"partner jobs changed the rotation");
        }
        check(ContractBook.PARTNER.size()==3,"jobs");
        ContractBook.PARTNER.forEach((key,owner)->check(after.find(key).trader().equals(owner),"owner"));
        check(migrate(0,0,0)==INTRO,"new");
        check(migrate(0,1,1)==DOC && migrate(0,1,4)==OFFER,"welcome");
        check(migrate(1,2,1)==PORT && migrate(1,2,3)==RETURN,"crate");
        check(migrate(2,3,0)==MARKET && migrate(2,3,4)==PICKUP,"badge");
        check(migrate(3,4,3)==ROUTE && migrate(4,0,0)==ROUTE,"returning player");
        check(CARRY.id().equals("ties") && !CACHE.id().equals("ties"),"personal cache");
        check(reputation(Integer.MAX_VALUE,4)==Integer.MAX_VALUE && reputation(2,-5)==0,"limits");
        for (var side:Side.values()) {
            check(side.replies.size()==3 && side.terms().length()<100,"epilogue");
            check(side.cash+RUN_PAY<=55,"cash ceiling");
            for (int delta:side.rep) check(delta>=-5 && delta<=25,"standing");
        }
        check(ContractBook.price(550,1000)>450,"food buyback");
        check(ContractBook.price(550,1000)>300,"bandages and crowbar buyback");
        System.out.println("DELIVERY_RULES_PROBE PASSED");
    }
}
