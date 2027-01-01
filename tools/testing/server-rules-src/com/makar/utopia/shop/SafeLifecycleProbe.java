package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.crate.DeathCrateEntity;
import com.makar.utopia.crate.PlayerDeathLoot;
import com.makar.utopia.network.RequestLimits;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;

import java.io.IOException;
import java.util.*;

/** Disposable dedicated world only. Run with server-rules.init.gradle and -Dutopia.safeProbe=true. */
public final class SafeLifecycleProbe {
    private static void check(boolean ok,String label) {
        if(!ok)throw new AssertionError(label);
        Utopia.LOGGER.info("SafeLifecycleProbe OK {}",label);
    }
    private static ServerPlayer login(ServerLevel level,GameProfile profile){
        var p=new ServerPlayer(level.getServer(),level,profile);
        var connection=new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        connection.setProtocol(ConnectionProtocol.PLAY);
        level.getServer().getPlayerList().placeNewPlayer(connection,p);
        check(PlayerWallet.ready(p),"wallet "+profile.getName());
        return p;
    }
    private static void resetRate(ServerPlayer p){
        RequestLimits.logout(new PlayerEvent.PlayerLoggedOutEvent(p));
    }
    private static void place(ServerPlayer p,BlockPos pos,ItemStack stack){
        resetRate(p);
        p.getInventory().setItem(p.getInventory().selected,stack);
        Safes.route(p,pos.below(),Direction.UP,p.serverLevel().getBlockState(pos.below()));
    }
    private static ItemStack fromCrate(ServerPlayer p,ItemStack stack){
        var level=p.serverLevel();
        var drops=new ArrayList<>(List.of(new ItemEntity(level,p.getX(),p.getY(),p.getZ(),stack)));
        PlayerDeathLoot.collect(new LivingDropsEvent(p,p.damageSources().generic(),drops,0,false));
        check(drops.isEmpty(),"death crate accepted drops");
        var crate=level.getEntitiesOfClass(DeathCrateEntity.class,p.getBoundingBox().inflate(5)).get(0);
        var nbt=crate.saveWithoutId(new CompoundTag());
        var result=ItemStack.of(nbt.getList("Slots",10).getCompound(0));
        crate.discard();
        check(ItemStack.matches(result,stack),"death crate persisted token");
        return result;
    }
    private static ShopMenu.Result buy(ServerPlayer player,Shop.Station station,long cents)throws ReflectiveOperationException{
        var trader=station.trader.get().create(player.serverLevel());
        var menu=new ShopMenu(1,player.getInventory(),trader,UUID.randomUUID(),1);
        var catalog=Market.catalog(station);
        var product=catalog.stream().filter(Safes::product).findFirst().orElseThrow();
        var buy=ShopMenu.class.getDeclaredMethod("buy",int.class,int.class,long.class);
        buy.setAccessible(true);
        return (ShopMenu.Result)buy.invoke(menu,catalog.indexOf(product),1,cents);
    }
    private static void diagnostics(ServerLevel level,UUID id)throws IOException{
        var server=level.getServer();
        var source=server.createCommandSourceStack().withPermission(2);
        var dispatcher=server.getCommands().getDispatcher();
        try{
            for(String cmd:List.of("list 1","status SafeBuyer","info "+id,"locate "+id))
                check(dispatcher.execute("utopia safes "+cmd,source)==1,"OP2 "+cmd);
            check(dispatcher.parse("utopia safes recover "+id,source).getReader().canRead(),"OP2 denied recover");
            check(dispatcher.parse("utopia safes list",source.withPermission(0)).getReader().canRead(),"ordinary user denied list");
        }catch(com.mojang.brigadier.exceptions.CommandSyntaxException ex){throw new IOException(ex);}
    }
    // A restarted fixture with two v3 packed safes (slots 1 and 2) for SafeBuyer.
    private static void legacy(ServerLevel level)throws IOException{
        var server=level.getServer();
        var rows=new SafeStore(server).current();
        var holder=PlayerWallet.identities().byName(new com.makar.utopia.persistence.player.Nickname("SafeHolder"));
        var p=login(level,new GameProfile(holder.vanillaId(),holder.nickname().spelling()));
        check(rows.size()==2,"migrated two safes");
        for(var row:rows.values()){
            var old=new ItemStack(Utopia.SAFE_ITEM.get());
            var tag=old.getOrCreateTag();
            tag.putUUID("UtopiaSafeId",row.token());
            if(row.legacySlot()==1)tag.putUUID("UtopiaSafeOwner",row.owner());
            else PlayerOwners.put(tag,"UtopiaSafeOwner",row.owner());
            var pos=new BlockPos(115,210,25+row.legacySlot()*18);
            level.getChunkAt(pos);
            level.setBlockAndUpdate(pos.below(),Blocks.STONE.defaultBlockState());
            p.teleportTo(pos.getX()-2,210,pos.getZ());
            tag.putInt("UtopiaSafeSlot",3-row.legacySlot());
            place(p,pos,old.copy());
            check(Safes.live(row.id()).site()==null,"wrong legacy slot rejected");
            tag.putInt("UtopiaSafeSlot",row.legacySlot());
            place(p,pos,old.copy());
            var current=Safes.live(row.id());
            check(current.site()!=null&&current.owner().equals(p.getUUID())&&current.revision()==row.revision()+1
                    &&current.legacySlot()==0&&current.token()==null,"legacy bearer transferred "+row.legacySlot());
            place(p,pos,old);
            check(!p.getMainHandItem().isEmpty()&&Safes.live(row.id())==current,"legacy replay rejected");
        }
        Utopia.LOGGER.info("SafeLifecycleProbe legacy PASS");
    }
    public static void verify(ServerLevel level)throws IOException,ReflectiveOperationException {
        if(Boolean.getBoolean("utopia.legacySafeProbe")){legacy(level);return;}
        var server=level.getServer();
        var a=login(level,new GameProfile(UUID.randomUUID(),"SafeBuyer"));
        var b=login(level,new GameProfile(UUID.randomUUID(),"SafeHolder"));
        var market=Shop.Station.MARKET;
        var hill=Shop.Station.HILL;
        a.getInventory().clearContent();
        b.getInventory().clearContent();
        check(TransactionService.commit(a,Map.of(),100000,TransactionService.journal(a),null).ok(),"fund");
        for(int i=0;i<36;i++)a.getInventory().setItem(i,new ItemStack(Items.STONE,64));
        check(buy(a,market,30000)==ShopMenu.Result.NO_SPACE&&PlayerWallet.balance(a)==100000,"full inventory");
        a.getInventory().clearContent();
        for(var station:List.of(market,market,hill,hill))
            check(buy(a,station,station==market?30000:20000)==ShopMenu.Result.BOUGHT,"repeat "+station);
        check(PlayerWallet.balance(a)==0&&buy(a,hill,20000)==ShopMenu.Result.NO_MONEY,"insufficient funds");
        var bought=a.getInventory().items.stream().filter(i->i.is(Utopia.SAFE_ITEM.get())).toList();
        check(bought.size()==4&&bought.stream().map(i->i.getTag().getUUID("UtopiaSafeId")).distinct().count()==4,"unique IDs");
        var pos=new BlockPos(115,210,25);
        level.getChunkAt(pos);
        level.setBlockAndUpdate(pos.below(),Blocks.STONE.defaultBlockState());
        a.teleportTo(pos.getX()-2,210,pos.getZ());
        b.teleportTo(pos.getX()+2,210,pos.getZ());
        var stack=bought.get(0).copy();
        bought.get(0).setCount(0);
        var id=stack.getTag().getUUID("UtopiaSafeId");
        place(b,pos,fromCrate(a,stack));
        check(Safes.live(id).owner().equals(b.getUUID())&&Safes.live(id).site()!=null&&b.getMainHandItem().isEmpty(),"bearer placed");
        diagnostics(level,id);
        String dim=level.dimension().location().toString();
        check(Safes.pins(a,dim).isEmpty()&&Safes.pins(b,dim).size()==1,"only new owner sees location");
        place(a,pos,stack.copy());
        check(Safes.live(id).revision()==1&&!a.getMainHandItem().isEmpty(),"replay rejected");
        resetRate(b);
        Safes.use(level,pos,b);
        check(b.containerMenu instanceof SafeMenu,"owner opens");
        var menu=(SafeMenu)b.containerMenu;
        var nested=new ItemStack(Items.SHULKER_BOX);
        var contents=new net.minecraft.nbt.ListTag();
        contents.add(stack.save(new CompoundTag()));
        nested.getOrCreateTagElement("BlockEntityTag").put("Items",contents);
        for(var denied:List.of(stack,nested,new ItemStack(Utopia.CONTRACT_CARGO.get()))){
            resetRate(b);
            b.getInventory().setItem(9,denied);
            check(!Safes.transfer(menu,b,id,1,54),"protected item rejected");
        }
        b.getInventory().setItem(9,new ItemStack(Items.DIAMOND,3));
        resetRate(b);
        check(Safes.transfer(menu,b,id,1,54),"deposit");
        resetRate(b);
        check(!Safes.transfer(menu,b,id,1,0),"stale revision");
        a.getInventory().setItem(a.getInventory().selected,new ItemStack(Utopia.CROWBAR.get()));
        resetRate(a);
        Safes.use(level,pos,a);
        check(a.containerMenu==a.inventoryMenu,"second user blocked");
        b.closeContainer();
        resetRate(a);
        Safes.use(level,pos,a);
        long now=level.getGameTime();
        server.getWorldData().overworldData().setGameTime(now+600);
        Safes.tick(new TickEvent.ServerTickEvent(TickEvent.Phase.END,()->true,server));
        check(Safes.live(id).breached()&&a.containerMenu instanceof SafeMenu,"crowbar breach");
        resetRate(a);
        check(Safes.transfer((SafeMenu)a.containerMenu,a,id,3,0)&&Safes.live(id).empty(),"loot");
        a.closeContainer();
        a.getInventory().setItem(a.getInventory().selected,ItemStack.EMPTY);
        a.setShiftKeyDown(true);
        resetRate(a);
        Safes.use(level,pos,a);
        var packed=Safes.live(id);
        check(packed.site()==null&&packed.owner().equals(a.getUUID())&&packed.revision()==5,"thief packs empty safe");
        check(!packed.token().equals(stack.getTag().getUUID("UtopiaSafeToken")),"rotated token");
        place(b,pos,stack);
        check(Safes.live(id).site()==null,"old token still invalid after pack");
        for(int i=0;i<36;i++){
            var item=a.getInventory().getItem(i);
            if(item.hasTag()&&item.getTag().hasUUID("UtopiaSafeId")&&id.equals(item.getTag().getUUID("UtopiaSafeId")))
                a.getInventory().setItem(i,ItemStack.EMPTY);
        }
        server.getPlayerList().remove(a);
        var source=server.createCommandSourceStack();
        var dispatcher=server.getCommands().getDispatcher();
        try{
            check(dispatcher.execute("utopia safes status SafeBuyer",source)==1,"offline status");
            check(dispatcher.execute("utopia safes recover "+id,source)==1,"offline recover");
            check(dispatcher.execute("utopia safes recover "+id,source)==0,"duplicate recovery refused");
        }catch(com.mojang.brigadier.exceptions.CommandSyntaxException ex){throw new IOException(ex);}
        var restored=new SafeStore(server).current();
        check(restored.size()==4&&restored.get(id).revision()==6&&!restored.get(id).token().equals(packed.token()),"durable recovery");
        var rejoined=login(level,a.getGameProfile());
        check(rejoined.getInventory().items.stream().anyMatch(i->i.hasTag()&&i.getTag().hasUUID("UtopiaSafeToken")
                &&i.getTag().getUUID("UtopiaSafeToken").equals(restored.get(id).token())),"offline delivery on reconnect");
        check(Safes.pins(b,dim).isEmpty(),"old owner's pin removed");
        int count=0;
        for(var item:rejoined.getInventory().items.stream().filter(i->i.is(Utopia.SAFE_ITEM.get())).map(ItemStack::copy).toList()){
            var at=pos.offset(0,0,count*18);
            level.getChunkAt(at);
            level.setBlockAndUpdate(at.below(),Blocks.STONE.defaultBlockState());
            rejoined.teleportTo(at.getX()-2,210,at.getZ());
            place(rejoined,at,item);
            count++;
            check(Safes.pins(rejoined,dim).size()==count,"map pin "+count);
        }
        check(count==4&&Safes.pins(b,dim).isEmpty(),"four private pins");
        Utopia.LOGGER.info("SafeLifecycleProbe PASS");
    }
}
