package com.makar.utopia.shop;

import net.minecraft.nbt.CompoundTag;
import java.util.*;
import static com.makar.utopia.shop.DeliveryRules.*;
import static com.makar.utopia.shop.Shop.Station.*;

/** Reads compiled dev classes without starting a world, a client or a server. */
public final class DeliverySceneProbe {
    private static void require(boolean value,String what) {
        if (!value) throw new AssertionError(what);
    }
    public static void main(String[] args) {
        Contracts.sites=Map.of("training",new Delivery.Site(125,71,179),"shipment",new Delivery.Site(-2,70,-319),
                "reserve",new Delivery.Site(22,84,45),"personal",new Delivery.Site(69,85,-2));
        int scenes=0;
        for (var stage:Stage.values()) for (int mask=0;mask<16;mask++) {
            var j=new CompoundTag();
            j.putString(Delivery.KEY,stage.name());
            if ((mask&1)!=0) j.putString("origin","family");
            if ((mask&2)!=0) j.putBoolean("prepare",true);
            if ((mask&4)!=0) j.putBoolean("help",true);
            if ((mask&8)!=0) j.putBoolean("askedMarket",true);
            if (stage==Stage.CACHE || stage==Stage.END) j.putString("supplySide","FREE");
            var pending=new CompoundTag();
            pending.putInt("utopia:canned_salo",2);
            j.put("deliveryPending",pending);
            var cards=new ArrayList<ContractNetwork.Card>();
            Delivery.cards(j,cards);
            for (var c:cards) {
                require(c.step()<=c.lines().size() && c.lines().size()<=8 && c.brief().length()<=180,"card");
                require(c.lines().stream().allMatch(l->l.length()<=128),"line");
            }
            for (var t:Shop.Station.values()) {
                var scene=Delivery.options(j,t);
                require(scene.options().size()<=5 && scene.text().length()<480,"page");
                require(scene.options().stream().allMatch(o->o.label().length()<=64),"answer");
                var ids=scene.options().stream().map(Delivery.Option::id).toList();
                require(!ids.contains("archive"),"no archive in dialogue");
                require(ids.contains("give_"+t.name())==(stage==Stage.CARRY),"cargo");
                require(ids.contains("help")==(stage==Stage.MARKET && t==MEDICAL && (mask&6)==2),"preparation");
                require(ids.contains("past")==(stage==Stage.MARKET && t==MARKET && (mask&8)==0),"lore");
                scenes++;
            }
        }
        System.out.println("DELIVERY_SCENE_PROBE PASSED "+scenes);
    }
}
