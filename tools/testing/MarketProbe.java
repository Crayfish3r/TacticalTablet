package com.makar.utopia.shop;

import java.nio.file.Files;
import java.nio.file.Path;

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
        check(opening(policy("HILL","AMMO","357mag",20),"357mag","AMMO",20)==20,"basic ammo pack");
        check(opening(policy("MARKET","WEAPONS","m4a1",1),"m4a1","WEAPONS",1)==0,"uncommon");
        check(opening(new Policy(1,1,0,false),"m870","WEAPONS",1)==0,"no minimum for guns");
        check(opening(new Policy(2,1,0,false),"hardtack","FOOD",2)==2,"one complete ration");
        check(opening(new Policy(10,1,0,false),"hardtack","FOOD",2)==2,"round by display bundle");
        var metadata=new java.util.HashMap<String,Long>();
        String sku="HILL/packengine:fracturepoint_kevlar_plate_level_iiia";
        metadata.putAll(java.util.Map.of(LogisticsLedger.VERSION,1L,"HILLBlocked",99L,"HILLSkip",1L,
                "info04/cash/in",200L,"incidentHi",77L,"shipmentTaken",3L,"MARKET",5L));
        var retained=java.util.Map.copyOf(metadata);
        metadata.put("HILL",4L);
        metadata.put("HILLTime",60L);
        LogisticsLedger.accept(metadata,sku,1,50,100);
        LogisticsLedger.next(metadata,"HILL",500);
        LogisticsLedger.plan(metadata,sku,1);
        PlateStock.recycle(metadata,sku,1);
        check(PlateStock.clear(metadata,"HILL")==1,"remove paid half pair");
        LogisticsLedger.resetStock(metadata,"HILL");
        check(metadata.equals(retained),"reset only stock metadata");
        for (String id:java.util.List.of("svd","m95")) {
            int required=id.equals("svd")?2:4;
            var rule=policy("MARKET","WEAPONS",id,1);
            check(rule.orders()==required && !rule.passive() && opening(rule,id,"WEAPONS",1)==0
                    && !unlock(1,rule) && unlock(required,rule),"gated "+id);
        }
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
        check(opening(scarce,"scope_standard_8x","ATTACHMENTS",1)==0 && !unlock(3,scarce) && unlock(4,scarce),"market threshold");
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
        check(opening(policy("MARKET","FOOD","jack_daniels",1),"jack_daniels","FOOD",1)==0,"limited import");
        for (var row:SupplyPrices.MEDICINE)
            check(medicalBid(row.buyback(),0,3,row.price(),row.quantity())*row.quantity()
                    < ContractBook.price(row.price(),1000),"medic arbitrage "+row.id());
        for (String id:java.util.List.of("monster_white","monster_original","monster_vr45","snikers","jack_daniels")) {
            var food=policy("MARKET","FOOD",id,1);
            check(food.orders()>=2 && opening(food,id,"FOOD",1)==0,"scarce "+id);
        }
        check(policy("HILL","FOOD","baltyca_9",1).orders()==0,"regular beer");
        System.out.println("MARKET_PROBE PASSED");
    }
}
