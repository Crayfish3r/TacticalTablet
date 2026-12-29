package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.survival.Supplies;
import com.makar.utopia.survival.SupplyRules;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import java.util.UUID;

/** Sealed loads are carried in the player journal so dropping, stacking or moving items cannot bypass the limit. */
public final class Shipment {
    static final String LOAD="pineLoads", RUN="pineRun", SLOT="pineSlot";
    private Shipment() {}

    public static int carried(ServerPlayer p) { return PlayerWallet.journal(p).getInt(LOAD); }

    static void hint(ServerPlayer p,String text) { p.displayClientMessage(Component.literal(text),true); }

    public static boolean take(ServerPlayer p,UUID run,int slot,boolean pry) {
        if (!NewPlayerExperience.canStart(p)) { NewPlayerExperience.hint(p,NewPlayerExperience.LOCKED); return false; }
        if (!PlayerWallet.initialize(p)) return false;
        int n=carried(p);
        if (!pry && !FieldRules.canCarry(n)) { hint(p,"Уже 3/3 • Отнесите груз Бодяну"); return false; }
        int loss=Math.min(3,Contracts.reputation(p,Shop.Station.HILL));
        var plan=new InventoryPlan(p.getInventory());
        var j=PlayerWallet.journal(p).copy();
        j.putUUID(RUN,run);
        j.putInt(SLOT,slot);
        if (pry) {
            var rng=new java.util.Random(run.getLeastSignificantBits()+slot*104729L);
            var snack=Supplies.bonus(SupplyRules.food(rng.nextInt(100)));
            var meal=rng.nextBoolean()?new ItemStack(Supplies.HARDTACK.get(),4):new ItemStack(Supplies.CANNED_SALO.get());
            if (!plan.add(snack) || !plan.add(meal)) {
                hint(p,"Освободите место для еды");
                return false;
            }
            TransactionService.reputation(j,"HILL",-3);
        } else j.putInt(LOAD,n+1);
        String msg=pry?"Груз вскрыт • −"+loss+" репутации у Бодяна":"Груз "+(n+1)+"/3 • Отнесите Бодяну";
        if(pry)PlayerStatistics.record(j,com.makar.utopia.persistence.player.PlayerStatisticsData.Key.CRATES,1);
        PlayerStatistics.record(j,com.makar.utopia.persistence.player.PlayerStatisticsData.Key.SHIPMENT_CRATES,1);
        if (!Contracts.save(p,j,plan,PlayerWallet.balance(p),msg)) return false;
        hint(p,msg);
        FieldWork.sound(p,pry?Utopia.ALT:Utopia.NOTICE);
        return true;
    }

    static boolean deliver(ServerPlayer p) {
        int n=carried(p);
        if (n<1 || n>3 || p.containerMenu!=p.inventoryMenu || !p.inventoryMenu.getCarried().isEmpty()) return false;
        var j=PlayerWallet.journal(p).copy();
        long balance=PlayerWallet.balance(p);
        if (balance>Long.MAX_VALUE-FieldRules.payout(n)) { hint(p,"Достигнут предел баланса"); return true; }
        j.remove(LOAD);
        TransactionService.reputation(j,"HILL",2*n);
        String text="Бодян • Сдано: "+n+" • +"+Shop.dollars(FieldRules.payout(n))+" • +"+2*n+" реп.";
        if (Contracts.save(p,j,new InventoryPlan(p.getInventory()),balance+FieldRules.payout(n),text)) {
            p.sendSystemMessage(Component.literal(text));
            FieldWork.sound(p,Utopia.TRADE);
        }
        return true;
    }
}
