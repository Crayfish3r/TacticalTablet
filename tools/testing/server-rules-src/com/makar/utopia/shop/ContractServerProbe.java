package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.shop.ContractNetwork.Action;
import com.makar.utopia.shop.ContractNetwork.Request;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;

/** Runs only with the isolated server-rules fixture and its disposable player. */
public final class ContractServerProbe {
    private static void check(boolean value, String test) {
        if (!value) throw new AssertionError(test);
    }

    private static DeliveryRules.Stage stage(ServerPlayer player) {
        return Delivery.stage(PlayerWallet.journal(player));
    }

    public static void verify(ServerPlayer player) {
        player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Utopia.TABLET.get()));
        Contracts.request(player,new Request(Action.OPEN,"",0));
        check(stage(player)==DeliveryRules.Stage.INTRO,"tablet never accepts quests");
        Contracts.talk(player,Shop.Station.MEDICAL);
        check(stage(player)==DeliveryRules.Stage.INTRO,"cannot skip Bodyan");
        Contracts.talk(player,Shop.Station.HILL);
        Contracts.talk(player,Shop.Station.MEDICAL);
        check(stage(player)==DeliveryRules.Stage.INTRO,"opening shop never accepts quests");
        var hill=Shop.Station.HILL;
        var doc=Shop.Station.MEDICAL;
        long start=PlayerWallet.balance(player);
        check(Delivery.choose(player,hill,"work") && Delivery.choose(player,hill,"start"),"start");
        check(PlayerWallet.balance(player)==start && !Delivery.choose(player,hill,"start"),"no duplicate advance");
        check(Delivery.choose(player,doc,"pair") && !Delivery.choose(player,doc,"ask_med"),"paid pair once");
        check(Delivery.choose(player,hill,"port"),"accept run");
        if (ModList.get().isLoaded("moderndamage")) {
            var bundle=ShopCatalog.purchases(Shop.Station.MEDICAL).get(0);
            var plan=new InventoryPlan(player.getInventory());
            check(plan.add(bundle.newStack()),"space");
            long balance=PlayerWallet.balance(player);
            check(!Contracts.purchase(player,Shop.Station.MEDICAL,bundle,plan,-1) && stage(player)==DeliveryRules.Stage.PORT,
                    "failed purchase grants no progress");
            check(Contracts.purchase(player,Shop.Station.MEDICAL,bundle,plan,balance-bundle.buyCents())
                    && stage(player)==DeliveryRules.Stage.PORT,"ordinary purchase leaves story unchanged");
        }
        check(Contracts.admin(player,"stocks",true),"grant port daily");
        check(Contracts.admin(player,"haul",true),"grant one life daily");
        check(Contracts.admin(player,"junk",true),"three daily slots plus story");
        check(!Contracts.admin(player,"first",true),"daily limit");
        check(Delivery.finding(player,new ItemStack(net.minecraft.world.item.Items.GUNPOWDER)),"port loot");
        long before=PlayerWallet.balance(player);
        check(Delivery.choose(player,hill,"keep") && !Delivery.choose(player,hill,"keep")
                && PlayerWallet.balance(player)==before+1500,"run paid once");
        check(Delivery.choose(player,hill,"prepare") && Delivery.choose(player,Shop.Station.MARKET,"locate")
                && !Delivery.choose(player,doc,"help"),"no late preparation");
        check(!Delivery.choose(player,hill,"give_HILL"),"no delivery before cargo");
        Contracts.openCrate(player,new BlockPos(90,80,150));
        Contracts.openCrate(player,new BlockPos(50,80,0));
        var active=PlayerWallet.journal(player).getCompound("active");
        check(active.getCompound("stocks").getInt("count")==0,"opening is not counting");
        check(active.getCompound("haul").getInt("count")==2,"all crates");
        Contracts.respawn(new net.minecraftforge.event.entity.player.PlayerEvent.PlayerRespawnEvent(player,false));
        active=PlayerWallet.journal(player).getCompound("active");
        check(active.getCompound("stocks").getInt("count")==0 && active.getCompound("haul").getInt("count")==0,
                "death resets only single-life jobs");
    }
}
