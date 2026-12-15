package com.makar.utopia.shop;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Random;

import static com.makar.utopia.shop.MarketRules.*;

public class MarketProbe {
    static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        var book=ContractBook.parse(Files.readString(Path.of("src/main/resources/defaults/utopia/contracts.json"))).withPartners();
        check(book.jobs().stream().filter(j->!j.story()).noneMatch(j->j.steps().stream().allMatch(s->s.kind()==ContractBook.Kind.ZONE)),"travel-only");
        for (String id:ContractBook.FIELD) check(book.find(id).steps().size()==2,"missing job");
        check(ContractBook.fee("signal_hill")==4 && ContractBook.fee("signal_market")==6,"fees");
        check(book.find("cold_chain").minutes()==18,"timer");
        var medical=policy("MEDICAL","GEAR","israeli_bandage",3);
        check(available(medical,new Stock(9,1),4*PERIOD)==0,"unsupplied medicine");
        var normal=policy("HILL","FOOD","energy_drink",1);
        check(available(normal,new Stock(0,0),PERIOD)==1,"basic trickle");
        check(available(normal,new Stock(0,0),10000*PERIOD)==normal.normal(),"basic cap");
        check(available(normal,new Stock(20,0),PERIOD)==19,"surplus");
        int remaining=adjust(1,-1,normal);
        check(remaining==0 && adjust(remaining,-1,normal)==-1 && adjust(remaining,4,normal)==4,"last lot race");
        var random=new Random(45);
        var initial=new HashSet<Integer>();
        for (int i=0;i<64;i++) initial.add(normal.initial(random));
        check(initial.size()>1 && initial.stream().allMatch(n->n<=normal.normal()),"varied starting quantities");
        var gauze=policy("MEDICAL","GEAR","sterile_gauze",6);
        long start=10*PERIOD;
        var empty=at(2,start);
        check(available(gauze,empty,start+RESTOCK-1)/6==0,"less than one bundle is unavailable");
        check(available(gauze,empty,start+RESTOCK)==8,"first passive refill");
        check(available(gauze,empty,start+100*RESTOCK)==32,"gauze cap");
        check(available(gauze,new Stock(2,10),start+RESTOCK)==8,"legacy stock tick migrates to passive time");
        check(afterMissedContract(gauze,8)==2 && afterMissedContract(gauze,2)==2,"one lot lost, never negative");
        check(ContractBook.SALVAGE.stream().allMatch(id->book.find(id).step(0).kind()==ContractBook.Kind.ITEM),"salvage");
        var scarce=policy("MARKET","ATTACHMENTS","scope_standard_8x",1);
        check(scarce.initial(random)==0 && !unlock(3,scarce) && unlock(4,scarce),"market threshold");
        check(available(scarce,new Stock(0,0),100*PERIOD)==0,"rare out of stock");
        check(ask(500,1,8,0)>ask(500,8,8,0) && bid(300,16,8)<bid(300,8,8),"pressure");
        for(int i=0;i<33;i++) for(int rep:new int[]{0,100,250,500,1000}) {
            for (var table:java.util.List.of(SupplyPrices.MEDICINE,SupplyPrices.HILL_FOOD,SupplyPrices.MARKET_FOOD))
                for (var row:table) check(ask(row.price(),i,8,rep)>=row.quantity()*row.buyback(),row.id());
            check(ask(550,i,8,rep)>=450,"special pack");
        }
        check(afterLoss("HILL",true,10)==6 && afterLoss("HILL",false,8)==6,"north losses");
        check(afterLoss("MARKET",false,8)==4 && afterLoss("MEDICAL",false,3)==1,"market and medic");
        check(medicalBid(400,0,3,800,1)==560,"shortage payout");
        check(policy("MARKET","FOOD","jack_daniels",1).initial(random)==0,"limited import");
        for (var row:SupplyPrices.MEDICINE)
            check(medicalBid(row.buyback(),0,3,row.price(),row.quantity())*row.quantity()
                    < ContractBook.price(row.price(),1000),"medic arbitrage "+row.id());
        for (String id:java.util.List.of("monster_white","monster_original","monster_vr45","snikers","jack_daniels")) {
            var food=policy("MARKET","FOOD",id,1);
            check(food.orders()>=2 && food.initial(random)==0,"scarce "+id);
        }
        check(policy("HILL","FOOD","baltyca_9",1).orders()==0,"regular beer");
        System.out.println("MARKET_PROBE PASSED");
    }
}
