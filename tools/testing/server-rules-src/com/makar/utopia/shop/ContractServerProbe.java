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

    private static int step(ServerPlayer player) {
        return PlayerWallet.journal(player).getCompound("active").getCompound("welcome").getInt("step");
    }

    public static void verify(ServerPlayer player) {
        player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Utopia.TABLET.get()));
        Contracts.request(player,new Request(Action.OPEN,"",0));
        check(step(player)==1,"tablet starts chapter one");
        Contracts.talk(player,Shop.Station.MEDICAL);
        check(step(player)==1,"cannot skip Bodyan");
        Contracts.talk(player,Shop.Station.HILL);
        Contracts.talk(player,Shop.Station.MEDICAL);
        check(step(player)==3,"talk stages");
        if (ModList.get().isLoaded("moderndamage")) {
            var bundle=ShopCatalog.purchases(Shop.Station.MEDICAL).get(0);
            var plan=new InventoryPlan(player.getInventory());
            check(plan.add(bundle.newStack()),"space");
            long balance=PlayerWallet.balance(player);
            check(!Contracts.purchase(player,Shop.Station.MEDICAL,bundle,plan,-1) && step(player)==3,
                    "failed purchase grants no progress");
            check(Contracts.purchase(player,Shop.Station.MEDICAL,bundle,plan,balance-bundle.buyCents())
                    && step(player)==4,"successful purchase advances once");
            Contracts.talk(player,Shop.Station.HILL);
            check(step(player)==5,"chapter ready for manual claim");
        }
        check(Contracts.admin(player,"stocks",true),"grant port daily");
        check(Contracts.admin(player,"haul",true),"grant one life daily");
        check(!Contracts.admin(player,"junk",true),"three active slots");
        Contracts.openCrate(player,new BlockPos(90,80,150));
        Contracts.openCrate(player,new BlockPos(50,80,0));
        var active=PlayerWallet.journal(player).getCompound("active");
        check(active.getCompound("stocks").getInt("count")==1,"port only");
        check(active.getCompound("haul").getInt("count")==2,"all crates");
        Contracts.respawn(new net.minecraftforge.event.entity.player.PlayerEvent.PlayerRespawnEvent(player,false));
        active=PlayerWallet.journal(player).getCompound("active");
        check(active.getCompound("stocks").getInt("count")==1 && active.getCompound("haul").getInt("count")==0,
                "death resets only single-life jobs");
    }
}
