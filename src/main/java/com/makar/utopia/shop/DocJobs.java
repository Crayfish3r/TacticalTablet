package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.shop.ContractBook.Job;
import com.makar.utopia.shop.ContractBook.Point;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;

import net.minecraftforge.registries.ForgeRegistries;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.LongStream;

import static com.makar.utopia.shop.DocRules.*;

/** Durable assignments live in the player's journal. Waiting and visual blocks are session-local. */
final class DocJobs {
    private static final String RADIO="Черт, кажется мы в дерьме! Курьер не отвечает по рации, посмотри вокруг, нет ли чего-то странного?";
    private static final List<String> MEDS=List.of("sterile_gauze","israeli_bandage","pfizer_ibuprofen",
            "saline_iv_500ml","cat7_tourniquet","dr_stitch_suture");
    private final Map<UUID,Integer> arrivals=new HashMap<>();
    private int shown;

    void reset() {
        arrivals.clear();
        shown=0;
    }

    private static Item item(String id) {
        return ForgeRegistries.ITEMS.getValue(ResourceLocation.fromNamespaceAndPath("moderndamage",id));
    }

    static boolean available(Job job) {
        if (!job.trader().equals("MEDICAL")) return true;
        if (PHARMACY.equals(job.id())) return MEDS.stream().allMatch(id->item(id)!=null && item(id)!=Items.AIR);
        return !courier(job.id()) || item(job.id())!=null && item(job.id())!=Items.AIR;
    }

    static void start(CompoundTag journal,Job job,CompoundTag run) {
        if (!job.trader().equals("MEDICAL")) return;
        var random=ThreadLocalRandom.current();
        if (PHARMACY.equals(job.id())) {
            journal.remove("pharmacyOutcome");
            run.putUUID(KEY,UUID.randomUUID());
            run.putLong("seed",random.nextLong());
        } else if (courier(job.id())) {
            run.putUUID(KEY,UUID.randomUUID());
            var active=journal.getCompound("active");
            int[] used=new int[2];
            boolean[] missing=new boolean[2];
            for (var id:active.getAllKeys()) {
                var other=active.getCompound(id);
                if (!courier(id) || !other.hasUUID(KEY) || other.getInt("step")!=0) continue;
                int index=other.getInt("site");
                used[index]++;
                missing[index]=other.getBoolean("missing");
            }
            int site=chooseSite(used[0],used[1],random.nextInt(2));
            run.putInt("site",site);
            run.putBoolean("missing",used[site]==0?random.nextBoolean():missing[site]);
        }
    }

    private static BlockPos pos(Place pt) { return new BlockPos(pt.x(),pt.y(),pt.z()); }
    private static void hint(ServerPlayer p,String text) { p.displayClientMessage(Component.literal(text),true); }
    private static boolean pending(String id,CompoundTag run,long now) {
        return courier(id) && run.hasUUID(KEY) && run.getInt("step")==0
                && !Contracts.expired(Contracts.book.find(id),run,now);
    }

    void tick(ServerPlayer p,long now) {
        var journal=PlayerWallet.journal(p);
        var active=journal.getCompound("active");
        if (active.isEmpty() && shown==0 && arrivals.isEmpty()) return;
        int crates=0, smoke=0;
        for (String id:active.getAllKeys()) {
            var run=active.getCompound(id);
            if (!pending(id,run,now)) continue;
            int index=run.getInt("site");
            var site=SITES.get(index);
            var key=run.getUUID(KEY);
            var meeting=pos(site.meeting());
            var crate=pos(site.crate());
            if (run.getBoolean("search")) {
                var at=pos(site.smoke());
                if (at.closerToCenterThan(p.position(),96) && (smoke & 1<<index)==0) {
                    smoke|=1<<index;
                    p.serverLevel().sendParticles(p,Utopia.AIRDROP_SMOKE.get(),true,
                            at.getX()+0.5,at.getY()+1.15,at.getZ()+0.5,2,0.16,0.1,0.16,0);
                }
                if (at.closerToCenterThan(p.position(),PICKUP) && p.tickCount%10==0
                        && p.containerMenu==p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty()) {
                    receive(p,id,true);
                    return;
                }
            } else if (!meeting.closerToCenterThan(p.position(),24)) {
                arrivals.remove(key);
            } else if (!run.getBoolean("missing") && (p.serverLevel().isEmptyBlock(crate)
                    || p.serverLevel().getBlockState(crate).is(Utopia.PINE.get()))) {
                if (p.serverLevel().isEmptyBlock(crate)) crates|=1<<index;
                if (p.tickCount%40==0 && meeting.closerToCenterThan(p.position(),ARRIVAL))
                    hint(p,"Посылка курьера • ПКМ по сосновому ящику");
            } else if (meeting.closerToCenterThan(p.position(),ARRIVAL)) {
                int since=arrivals.computeIfAbsent(key,unused->p.tickCount);
                if (waited(since,p.tickCount)) {
                    var next=journal.copy();
                    next.getCompound("active").getCompound(id).putBoolean("search",true);
                    if (Contracts.commit(p,next,new InventoryPlan(p.getInventory()),"Док • связь потеряна. Ищи красный дым")) {
                        p.sendSystemMessage(Component.literal("Док: "+RADIO));
                        FieldWork.sound(p,Utopia.NOTICE);
                    }
                    arrivals.remove(key);
                    return;
                }
                if ((p.tickCount-since)%20==0) hint(p,"Ждите курьера • "+((WAIT-p.tickCount+since+19)/20)+" с");
            } else arrivals.remove(key);
        }
        // A client-only block never replaces terrain or another player's assignment.
        for (int i=0;i<SITES.size();i++) {
            int bit=1<<i;
            if (((shown|crates)&bit)==0) continue;
            var at=pos(SITES.get(i).crate());
            if ((crates & bit)!=0 && ((shown & bit)==0 || p.tickCount%20==0))
                p.connection.send(new ClientboundBlockUpdatePacket(at,Utopia.PINE.get().defaultBlockState()));
            if ((shown & bit)!=0 && (crates & bit)==0 && p.serverLevel().hasChunkAt(at))
                p.connection.send(new ClientboundBlockUpdatePacket(p.serverLevel(),at));
        }
        shown=crates;
        if (!arrivals.isEmpty()) arrivals.keySet().removeIf(uuid->active.getAllKeys().stream()
                .map(active::getCompound).noneMatch(run->run.hasUUID(KEY) && uuid.equals(run.getUUID(KEY))));
    }

    static boolean use(ServerPlayer p,BlockPos at) {
        if (!at.closerToCenterThan(p.position(),6)) return false;
        var active=PlayerWallet.journal(p).getCompound("active");
        long now=System.currentTimeMillis();
        var state=p.serverLevel().getBlockState(at);
        if (state.is(Utopia.PINE.get()) && AREA.contains(at.getX(),at.getZ()) && active.contains(PHARMACY)
                && !Contracts.expired(Contracts.book.find(PHARMACY),active.getCompound(PHARMACY),now)) {
            if (active.getCompound(PHARMACY).getInt("step")==0 || active.getCompound(PHARMACY).hasUUID(KEY)) {
                collect(p,at);
                return true;
            }
        }
        for (var id:active.getAllKeys()) {
            var run=active.getCompound(id);
            if (!pending(id,run,now)) continue;
            var site=SITES.get(run.getInt("site"));
            if (!pos(site.crate()).equals(at)) continue;
            if (run.getBoolean("missing") || run.getBoolean("search")) continue;
            if (!state.isAir() && !state.is(Utopia.PINE.get())) return false;
            var hit=p.serverLevel().clip(new ClipContext(p.getEyePosition(),at.getCenter(),ClipContext.Block.OUTLINE,
                    ClipContext.Fluid.NONE,p));
            if (hit.getType()==HitResult.Type.MISS || hit.getBlockPos().equals(at)) receive(p,id,false);
            return true;
        }
        return false;
    }

    private static ItemStack medicine(String id,int quantity,CompoundTag run) {
        var stack=new ItemStack(item(id),quantity);
        stack.getOrCreateTag().putUUID(KEY,run.getUUID(KEY));
        Contracts.markFound(stack);
        return stack;
    }

    private static void receive(ServerPlayer p,String id,boolean farewell) {
        var next=PlayerWallet.journal(p).copy();
        var run=next.getCompound("active").getCompound(id);
        var job=Contracts.book.find(id);
        if (!available(job)) { hint(p,"Недоступен препарат Modern Damage Control"); return; }
        var plan=new InventoryPlan(p.getInventory());
        var goods=medicine(id,job.step(1).count(),run);
        if (!plan.add(goods)) { hint(p,"Освободите место для медикаментов"); return; }
        if (farewell) {
            var note=new ItemStack(QuestItem.COURIER_NOTE.item());
            note.getOrCreateTag().putBoolean("DocFarewell",true);
            if (!plan.add(note)) { hint(p,"Освободите место для посылки и записки"); return; }
        }
        run.putInt("step",1);
        String notice=job.title()+" • отнесите посылку Доку"+(farewell?" • прочтите записку по ПКМ":"");
        if (Contracts.commit(p,next,plan,notice)) FieldWork.sound(p,Utopia.NOTICE);
    }

    static Point pin(CompoundTag run,List<String> lines) {
        var site=SITES.get(run.getInt("site"));
        if (run.getBoolean("search")) {
            lines.set(0,"Найди красный дым и подойди к нему на 4 блока");
            return new Point(site.smoke().x(),site.smoke().z(),SEARCH);
        }
        lines.set(0,"Встреть курьера • проверь ящик или подожди 5 секунд у метки");
        return new Point(site.meeting().x(),site.meeting().z(),ARRIVAL);
    }

    private static long[] batch(ServerPlayer p) {
        var positions=LongStream.builder();
        for (int cx=-188>>4;cx<=-130>>4;cx++) for (int cz=-359>>4;cz<=-291>>4;cz++) {
            var chunk=p.serverLevel().getChunk(cx,cz);
            chunk.findBlocks(state->state.is(Utopia.PINE.get()),(pos,state)->{
                if (AREA.contains(pos.getX(),pos.getZ())) positions.add(pos.asLong());
            });
        }
        return positions.build().sorted().toArray();
    }

    private static void collect(ServerPlayer p,BlockPos at) {
        var next=PlayerWallet.journal(p).copy();
        var run=next.getCompound("active").getCompound(PHARMACY);
        var job=Contracts.book.find(PHARMACY);
        if (!available(job)) { hint(p,"Недоступны медикаменты Modern Damage Control"); return; }
        if (!run.hasUUID(KEY)) start(next,job,run);
        if (!run.contains("batch")) run.putLongArray("batch",batch(p));
        int index=Arrays.binarySearch(run.getLongArray("batch"),at.asLong());
        var seen=BitSet.valueOf(run.getLongArray("seen"));
        if (index<0 || seen.get(index)) { hint(p,"В этом ящике больше ничего нет"); return; }
        var plan=new InventoryPlan(p.getInventory());
        var needs=run.getCompound("meds");
        var amounts=loot(run.getLong("seed"),at.asLong(),MEDS.size());
        for (int i=0;i<amounts.length;i++) {
            if (amounts[i]==0) continue;
            var id=MEDS.get(i);
            if (!plan.add(medicine(id,amounts[i],run))) { hint(p,"Освободите место для медикаментов"); return; }
            needs.putInt(id,needs.getInt(id)+amounts[i]);
        }
        seen.set(index);
        run.putLongArray("seen",seen.toLongArray());
        run.put("meds",needs);
        run.putInt("count",seen.cardinality());
        run.putInt("step",1);
        Contracts.commit(p,next,plan,"Старая аптека • ящиков собрано: "+seen.cardinality()+" • можно вернуться к Доку");
    }

    static Payout result(CompoundTag run) {
        return payout(run.getInt("count"),run.getLongArray("batch").length);
    }

    static boolean belongs(CompoundTag tag,CompoundTag run) {
        return tag!=null && tag.hasUUID(KEY) && run.hasUUID(KEY) && run.getUUID(KEY).equals(tag.getUUID(KEY));
    }

    static boolean handIn(ServerPlayer p,CompoundTag run,InventoryPlan plan) {
        var needs=run.getCompound("meds").copy();
        if (needs.isEmpty()) return false;
        for (int i=0;i<p.getInventory().getContainerSize();i++) {
            var stack=p.getInventory().getItem(i);
            if (!belongs(stack.getTag(),run)) continue;
            var type=ForgeRegistries.ITEMS.getKey(stack.getItem());
            if (type==null || !type.getNamespace().equals("moderndamage")) continue;
            String id=type.getPath();
            int amount=Math.min(stack.getCount(),needs.getInt(id));
            if (amount<=0) continue;
            if (plan!=null) plan.set(i,amount==stack.getCount()?ItemStack.EMPTY:stack.copyWithCount(stack.getCount()-amount));
            if (amount==needs.getInt(id)) needs.remove(id);
            else needs.putInt(id,needs.getInt(id)-amount);
        }
        return needs.isEmpty();
    }

    static void cancel(ServerPlayer p,CompoundTag run,InventoryPlan plan) {
        if (!run.hasUUID(KEY)) return;
        for (int i=0;i<p.getInventory().getContainerSize();i++)
            if (belongs(p.getInventory().getItem(i).getTag(),run)) plan.set(i,ItemStack.EMPTY);
    }
}
