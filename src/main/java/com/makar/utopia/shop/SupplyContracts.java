package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.CityBoundaries;
import com.makar.utopia.boundary.HospitalBandits;
import com.makar.utopia.crate.CrowbarItem;
import com.makar.utopia.crate.IndustrialCrateBlock;
import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.shop.ContractBook.*;
import com.makar.utopia.shop.ContractNetwork.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** Contract rework 02. All grants, debits and outcome records use the existing wallet transaction. */
public final class SupplyContracts {
    static final String VERSION="supplyRework02", BOUND="UtopiaSupply02", DEBT="hospitalKeyDebt", IGNORE="hillIgnoreUntil";
    static final String RECEIPT="hillSupplyReceipt", SKU="sku", DELIVERED="delivered";
    static final BlockPos DOOR=new BlockPos(220,72,-261), MED_BOX=new BlockPos(223,73,-262);
    static final List<BlockPos> PATIENT_BOXES=List.of(new BlockPos(221,69,-151),new BlockPos(229,69,-151),new BlockPos(221,69,-184),new BlockPos(229,69,-184));
    private static final List<String> MEDS=List.of("sterile_gauze","israeli_bandage","pfizer_ibuprofen","saline_iv_500ml","cat7_tourniquet","dr_stitch_suture");
    private static final String PARCEL="parcel", SUPPLY="delivery_hill", MED="med_box", PATIENTS="patients";
    private SupplyContracts() {}
    static boolean supports(Job job) {
        return job!=null && !job.story() && switch(job.id()) {
            case PARCEL,SUPPLY -> job.trader().equals("HILL");
            case MED,PATIENTS -> job.trader().equals("MEDICAL");
            default -> false;
        };
    }
    static boolean active(CompoundTag run) { return run.getInt(VERSION)==1; }
    static CompoundTag run(CompoundTag journal,String id) { return journal.getCompound("active").getCompound(id); }
    private static boolean live(String id,CompoundTag run,long now) {
        return active(run) && run.hasUUID(ContractAttempt.KEY) && supports(Contracts.book.find(id)) && !Contracts.expired(Contracts.book.find(id),run,now);
    }
    private static boolean live(ServerPlayer p,String id,CompoundTag run,long now) { return Contracts.eligible(p) && live(id,run,now); }
    static int stepCount(Job job,CompoundTag run) { return active(run) && supports(job)?(job.id().equals(MED)?2:1):HillContracts.stepCount(job,run); }
    private static void hint(ServerPlayer p,String text) { p.displayClientMessage(Component.literal(text),true); }
    private static void say(ServerPlayer p,String text) { p.sendSystemMessage(Component.literal(text)); }
    private static ItemStack medicine(String id,int n) {
        var item=ForgeRegistries.ITEMS.getValue(ResourceLocation.fromNamespaceAndPath("moderndamage",id));
        return item==null || item==Items.AIR?ItemStack.EMPTY:new ItemStack(item,n);
    }
    private static ItemStack bind(ItemStack item,CompoundTag run,String id) {
        item.getOrCreateTag().putUUID(BOUND,run.getUUID(ContractAttempt.KEY));
        item.getOrCreateTag().putString("SupplyJob",id);
        return item;
    }
    public static boolean bound(ItemStack item) { return item.hasTag() && item.getTag().hasUUID(BOUND); }
    private static boolean belongs(ItemStack item,CompoundTag run) {
        return bound(item) && run.hasUUID(ContractAttempt.KEY) && item.getTag().getUUID(BOUND).equals(run.getUUID(ContractAttempt.KEY));
    }
    private static boolean key(ServerPlayer p,CompoundTag run) { return count(p,run,new ItemStack(QuestItem.MASTER_KEY.item()),true)>=1; }
    static boolean medicalKeyOnCursor(ServerPlayer p,CompoundTag run) {
        var cursor=p.containerMenu.getCarried();
        return active(run) && cursor.is(QuestItem.MASTER_KEY.item()) && belongs(cursor,run);
    }
    private static int count(ServerPlayer p,CompoundTag run,ItemStack wanted,boolean tagged) {
        if (wanted.isEmpty()) return 0;
        int n=0;
        for (int i=0;i<(tagged?p.getInventory().getContainerSize():36);i++) {
            var stack=p.getInventory().getItem(i);
            if (matches(stack,wanted,run,tagged)) n+=stack.getCount();
        }
        return n;
    }
    private static boolean matches(ItemStack stack,ItemStack wanted,CompoundTag run,boolean tagged) {
        if (stack.isEmpty() || wanted.isEmpty() || !stack.is(wanted.getItem())) return false;
        if (tagged) return belongs(stack,run);
        if (bound(stack) || UsedItems.bound(stack) || HillContracts.bound(stack) || StoryRework.bound(stack)) return false;
        var copy=stack.copyWithCount(1); var tag=copy.getTag();
        if (tag!=null) { tag.remove(ContractItems.FOUND); if (tag.isEmpty()) copy.setTag(null); }
        return ItemStack.isSameItemSameTags(copy,wanted.copyWithCount(1));
    }
    private static boolean take(ServerPlayer p,CompoundTag run,ItemStack wanted,int n,boolean tagged,InventoryPlan plan) {
        if (count(p,run,wanted,tagged)<n) return false;
        for (int i=0;i<(tagged?p.getInventory().getContainerSize():36) && n>0;i++) {
            var stack=p.getInventory().getItem(i);
            if (!matches(stack,wanted,run,tagged)) continue;
            int k=Math.min(n,stack.getCount()); n-=k;
            plan.set(i,k==stack.getCount()?ItemStack.EMPTY:stack.copyWithCount(stack.getCount()-k));
        }
        return n==0;
    }
    private static void discard(ServerPlayer p,CompoundTag run,InventoryPlan plan) {
        for (int i=0;i<p.getInventory().getContainerSize();i++) if (belongs(p.getInventory().getItem(i),run)) plan.set(i,ItemStack.EMPTY);
    }
    static boolean offerAvailable(CompoundTag journal,Job job) {
        if (!supports(job)) return true;
        return switch(job.id()) {
            case SUPPLY -> Market.hasDeficitOrder();
            case MED -> !journal.getBoolean(DEBT) && HospitalBandits.available()
                    && MEDS.stream().noneMatch(id->medicine(id,1).isEmpty());
            default -> true;
        };
    }
    static boolean issue(ServerPlayer p,CompoundTag journal,Job job,InventoryPlan plan,long now) {
        if (!supports(job)) return true;
        var r=run(journal,job.id()); var rng=ThreadLocalRandom.current();
        r.putInt(VERSION,1);
        journal.remove("supply02Outcome_"+job.id());
        switch(job.id()) {
            case PARCEL -> {
                r.putBoolean("training",rng.nextInt(10)<4);
                if (!plan.add(bind(new ItemStack(QuestItem.SPECIAL_CASE.item()),r,PARCEL))) return fail(p,"Освободите место для кейса");
            }
            case SUPPLY -> {
                var order=Market.deficitOrder(rng.nextInt(10)==0);
                if (order==null) return fail(p,"Сейчас нет подходящего дефицита Бодяна");
                r.putString(SKU,order.sku()); r.put("goods",order.stack().save(new CompoundTag()));
                r.putInt("total",order.units()); r.putInt("boxes",Math.min(3,order.units()));
                r.putString("area",rng.nextBoolean()?"PORT":"TISHINA");
            }
            case MED -> {
                if (!HospitalBandits.available() || MEDS.stream().anyMatch(id->medicine(id,1).isEmpty())) return fail(p,"Нужны Tactical NPC, TaCZ и Modern Damage Control");
                if (journal.getBoolean(DEBT)) return fail(p,"Сначала верните долг Доку");
                var amounts=new int[MEDS.size()];
                for (int i=0;i<amounts.length;i++) amounts[i]=rng.nextInt(1,4);
                r.putIntArray("meds",amounts); r.putLong("raidPeriod",ContractBook.rotationAt(now));
                if (!plan.add(bind(new ItemStack(QuestItem.MASTER_KEY.item()),r,MED))) return fail(p,"Освободите место для ключа");
                if (job.minutes()==0) r.putLong("until",now+60*ContractBook.MINUTE);
            }
            case PATIENTS -> {
                r.putInt("site",rng.nextInt(PATIENT_BOXES.size()));
                r.putLong("bonusUntil",now+5*ContractBook.MINUTE);
                if (job.minutes()==0) r.putLong("until",now+15*ContractBook.MINUTE);
            }
        }
        return true;
    }
    private static boolean fail(ServerPlayer p,String message) { Contracts.error(p,message); return false; }
    static Set<BlockPos> required(ServerPlayer p,long now) {
        var out=new HashSet<BlockPos>(); var j=PlayerWallet.journal(p); var med=run(j,MED);
        if (live(MED,med,now)) { out.add(DOOR);out.add(DOOR.above());if (med.getInt("step")<2) out.add(MED_BOX); }
        var patients=run(j,PATIENTS); int site=patients.getInt("site");
        if (live(PATIENTS,patients,now) && patients.getInt("step")==0 && site>=0 && site<PATIENT_BOXES.size()) out.add(PATIENT_BOXES.get(site));
        return out;
    }
    static boolean openDoor(ServerPlayer p,long now) {
        var r=run(PlayerWallet.journal(p),MED);
        return live(MED,r,now) && r.getInt("step")>=1;
    }
    static boolean use(ServerPlayer p,BlockPos pos) {
        if (!Contracts.eligible(p) || p.containerMenu!=p.inventoryMenu || !p.inventoryMenu.getCarried().isEmpty() || !pos.closerToCenterThan(p.position(),6)) return false;
        if (!pos.equals(DOOR) && !pos.equals(DOOR.above()) && !pos.equals(MED_BOX) && !PATIENT_BOXES.contains(pos)) return false;
        var next=TransactionService.journal(p); long now=System.currentTimeMillis(); var med=run(next,MED);
        if (pos.equals(DOOR)||pos.equals(DOOR.above())) {
            if (!live(MED,med,now) || med.getInt("step")>=2) return false;
            var hand=p.getMainHandItem();
            if (!hand.is(QuestItem.MASTER_KEY.item()) || !belongs(hand,med)) { hint(p,"Нужен ключ Дока в основной руке"); return true; }
            if (!HillContractBlocks.owned(p.serverLevel(),DOOR)||!HillContractBlocks.owned(p.serverLevel(),DOOR.above())) { hint(p,"Дверь ещё недоступна"); return true; }
            if (med.getInt("step")==0) {
                med.putInt("step",1);
                if (Contracts.commit(p,next,new InventoryPlan(p.getInventory()),"Дверь открыта • заберите медицинский груз")) {
                    HillContractBlocks.reconcile(p.serverLevel()); hint(p,"бля...");
                }
            } else HillContractBlocks.reconcile(p.serverLevel());
            return true;
        }
        if (pos.equals(MED_BOX)) {
            if (!live(MED,med,now)||med.getInt("step")!=1||!key(p,med)) { hint(p,"Сначала откройте дверь ключом Дока"); return true; }
            if (!p.getMainHandItem().isEmpty() || p.isShiftKeyDown()) { hint(p,"ПКМ пустой рукой • забрать медикаменты"); return true; }
            var plan=new InventoryPlan(p.getInventory()); var amounts=med.getIntArray("meds");
            if (amounts.length!=MEDS.size()) return true;
            for (int i=0;i<amounts.length;i++) {
                var stack=medicine(MEDS.get(i),amounts[i]);
                if (stack.isEmpty()||!plan.add(bind(stack,med,MED))) { hint(p,"Освободите место для медикаментов");return true; }
            }
            if (!plan.add(bind(new ItemStack(QuestItem.MEDICAL_CASE.item()),med,MED))) { hint(p,"Освободите место для кейса");return true; }
            med.putInt("step",2);
            if (Contracts.commit(p,next,plan,"Груз получен • вернитесь к Доку с ключом")) HillContractBlocks.reconcile(p.serverLevel());
            return true;
        }
        var patients=run(next,PATIENTS); int site=patients.getInt("site");
        if (site>=0 && site<PATIENT_BOXES.size() && pos.equals(PATIENT_BOXES.get(site)) && live(PATIENTS,patients,now) && patients.getInt("step")==0) {
            if (!p.getMainHandItem().isEmpty() || p.isShiftKeyDown()) { hint(p,"ПКМ пустой рукой • взять находку");return true; }
            var plan=new InventoryPlan(p.getInventory());
            if (!plan.add(bind(new ItemStack(Utopia.CANNABIS.get(),32),patients,PATIENTS))) { hint(p,"Освободите место");return true; }
            patients.putInt("step",1);
            if (Contracts.commit(p,next,plan,"Тайник найден • вернитесь к Доку")) HillContractBlocks.reconcile(p.serverLevel());
            return true;
        }
        return false;
    }
    private static ItemStack goods(CompoundTag r) { return ItemStack.of(r.getCompound("goods")); }
    public static boolean openCrate(ServerPlayer p,BlockPos pos) {
        if (!Contracts.eligible(p)||p.containerMenu!=p.inventoryMenu||!p.inventoryMenu.getCarried().isEmpty()||!pos.closerToCenterThan(p.position(),6)
                || !p.getMainHandItem().is(Utopia.CROWBAR.get()) || PortStore.at(p.serverLevel(),pos)
                || !HillContractBlocks.fallen(p.serverLevel(),pos)) return false;
        var next=TransactionService.journal(p); var r=run(next,SUPPLY); long now=System.currentTimeMillis();
        if (!live(SUPPLY,r,now)||r.getInt("step")!=0 || !r.getString("area").equals(CityBoundaries.contractArea(p.serverLevel(),pos.getX()+0.5,pos.getZ()+0.5))) return false;
        var seen=r.getLongArray("seen");
        for (long prior:seen) if (prior==pos.asLong()) { hint(p,"Этот ящик уже учтён в заказе");return true; }
        if (!Market.supplyClaimAvailable(p.serverLevel(),pos,HillContractBlocks.generation(p.serverLevel(),pos))) {
            hint(p,"Ящик уже учтён или журнал ящиков заполнен • обратитесь к администратору");return true;
        }
        int boxes=r.getInt("boxes"),total=r.getInt("total"),n=seen.length;
        var template=goods(r);
        if (template.isEmpty()||boxes<1||boxes>3||n>=boxes||total<boxes) return true;
        int amount=total/boxes+(n<total%boxes?1:0);
        var plan=new InventoryPlan(p.getInventory());
        if (!plan.add(template.copyWithCount(amount))) { hint(p,"Освободите место для груза");return true; }
        if (!p.isCreative()) plan.set(p.getInventory().selected,CrowbarItem.plannedOpening(p.getMainHandItem()));
        var updated=Arrays.copyOf(seen,n+1);updated[n]=pos.asLong();r.putLongArray("seen",updated);
        r.putInt("received",r.getInt("received")+amount);
        if (n+1==boxes) {r.putInt("step",1);r.remove("count");} else r.putInt("count",n+1);
        PlayerStatistics.record(next,com.makar.utopia.persistence.player.PlayerStatisticsData.Key.CRATES,1);
        if (Contracts.commit(p,next,plan,"Дефицитный груз • "+(n+1)+"/"+boxes)) {
            HillContractBlocks.reconcileSupplyClaim(p.serverLevel(),pos);
            Contracts.openCrate(p,pos);
        }
        return true;
    }
    static Card card(ServerPlayer p,CompoundTag j,Job job,boolean done,boolean running,long now) {
        var r=run(j,job.id()); var id=job.id(); var lines=new ArrayList<String>();
        int step=running?r.getInt("step"):done?(id.equals(MED)?2:1):0; boolean ready=false;
        String title=job.title(),brief; Point pin=null; String reward="$"+job.dollars()+" • +"+job.reputation()+" реп.";
        switch(id) {
            case PARCEL -> {title="Доставка";brief="Срочно доставь особый кейс Эдику в спортзал. Оплата на месте; иногда Эдик даёт возможность изучить навык.";
                lines.add("Передать кейс Эдику (ПКМ по Эдику)");var pos=Shop.Station.EDIK.position();pin=new Point(pos.getX(),pos.getZ(),8);reward+=" • 40% жетон тренера";}
            case SUPPLY -> {title="Запас на завтра";brief="Бодяну не хватает товара. Вскрой обычные упавшие ящики в указанном районе. Верни груз или оставь себе.";
                var item=goods(r);int boxes=running?r.getInt("boxes"):3;
                lines.add("Вскрыть монтировкой ящики "+(running?r.getLongArray("seen").length+"/"+boxes:"до "+boxes));
                if (running) {brief="Дефицит: "+item.getHoverName().getString()+" ×"+r.getInt("total")+" • "+(r.getString("area").equals("PORT")?"Порт":"ЖК Тишина")+". Верни всё, часть или оставь себе.";
                    ready=step==1;pin=ready?Contracts.location("HILL"):Contracts.location(r.getString("area"));}
                reward+=" • зависит от возвращённого груза";}
            case MED -> {title="Медицинский груз";brief="Док дал ключ от госпиталя. Открой решётку, забери медикаменты и кейс. За невозврат ключа — $150.";
                lines.add("Открыть решётку ключом Дока");lines.add("Забрать ящик; вернуть всё вместе с ключом");
                ready=running && step==2 && medReady(p,r);pin=ready?Contracts.location("MEDICAL"):new Point(217,-225,50);}
            case PATIENTS -> {title="Помогите Доку!";brief="В Совете спрятана заначка. Найди ящик и принеси Доку 32 марихуаны. Вернёшься за 5 минут — получишь одну в подарок.";
                lines.add("Найти тайник и вернуть Доку 32 предмета");ready=running && step==1 && count(p,r,new ItemStack(Utopia.CANNABIS.get()),true)>=32;
                pin=ready?Contracts.location("MEDICAL"):new Point(225,-168,26);
                if (running) reward+=now<=r.getLong("bonusUntil")?" • бонус до "+Math.max(0,(r.getLong("bonusUntil")-now+59999)/60000)+" мин":" • время бонуса истекло";}
            default -> {return null;}
        }
        if (brief.length()>180) brief=brief.substring(0,179)+"…";
        if (done) {pin=null;if(j.contains("supply02Outcome_"+id))reward=j.getString("supply02Outcome_"+id);}
        return new Card(id,ContractBook.TRADERS.indexOf(job.trader()),title,brief,job.chapter(),done?Status.DONE:ready?Status.READY:running?Status.ACTIVE:Status.OFFER,
                step,lines,reward,done?0:running?r.getLong("until"):ContractBook.rotationEnd(ContractBook.rotationAt(now)),id.equals(j.getString("track")),pin==null?0:pin.x(),pin==null?0:pin.z(),pin==null?0:pin.radius());
    }
    private static boolean medReady(ServerPlayer p,CompoundTag r) {
        if (!key(p,r)||count(p,r,new ItemStack(QuestItem.MEDICAL_CASE.item()),true)<1) return false;
        var a=r.getIntArray("meds");if(a.length!=MEDS.size())return false;
        for(int i=0;i<a.length;i++)if(a[i]<1||count(p,r,medicine(MEDS.get(i),1),true)<a[i])return false;
        return true;
    }
    static boolean claim(ServerPlayer p,CompoundTag j,Job job,CompoundTag r,InventoryPlan plan,long now) {
        if (!active(r)) return false;
        if (!live(p,job.id(),r,now)) return true;
        switch(job.id()) {
            case PARCEL -> hint(p,"Кейс принимает только Эдик");
            case SUPPLY -> {if (r.getInt("step")==1 && p.containerMenu instanceof ShopMenu menu) menu.supplyReport(p,r.getUUID(ContractAttempt.KEY));else hint(p,"Сначала соберите груз");}
            case MED -> {
                if (r.getInt("step")!=2 || !medReady(p,r)) {hint(p,"Нужно вернуть все медикаменты, кейс и ключ");return true;}
                discard(p,r,plan); finish(p,j,job,plan,now,job.dollars(),job.reputation(),ContractOutcome.DELIVERY,"Док: Всё на месте. Ключ тоже.");
            }
            case PATIENTS -> {
                if (r.getInt("step")!=1 || !take(p,r,new ItemStack(Utopia.CANNABIS.get()),32,true,plan)) {hint(p,"Принесите 32 предмета из тайника");return true;}
                boolean bonus=now<=r.getLong("bonusUntil");
                if (bonus) {var item=new ItemStack(Utopia.CANNABIS.get());item.setHoverName(Component.literal("Трофейная травка от Дока"));
                    if (!plan.add(item)) {hint(p,"Освободите место для подарка");return true;}}
                finish(p,j,job,plan,now,job.dollars(),job.reputation(),ContractOutcome.DELIVERY,bonus?"Док: Успел! Вот твоя доля.":"Док: Спасибо. Но на подарок ты опоздал.");
            }
        }
        return true;
    }
    static boolean edik(ServerPlayer p) {
        if (!Contracts.eligible(p)) return false;
        var j=TransactionService.journal(p);var r=run(j,PARCEL);long now=System.currentTimeMillis();
        if (!live(PARCEL,r,now)) return false;
        var plan=new InventoryPlan(p.getInventory());
        if (!take(p,r,new ItemStack(QuestItem.SPECIAL_CASE.item()),1,true,plan)) {hint(p,"Эдик: Где кейс?");return false;}
        boolean training=r.getBoolean("training");
        if (training && !plan.add(new ItemStack(Utopia.TRAINER_TOKEN.get()))) {hint(p,"Освободите место для жетона");return true;}
        var job=Contracts.book.find(PARCEL);
        finish(p,j,job,plan,now,job.dollars(),job.reputation(),ContractOutcome.DELIVERY,training?"Эдик: Держи жетон. Выбирай приём, который хочешь изучить.":"Эдик: Товар получил, оплату перевёл.");
        return true;
    }
    private static boolean finish(ServerPlayer p,CompoundTag j,Job job,InventoryPlan plan,long now,int dollars,int reputation,ContractOutcome outcome,String reply) {
        long balance=PlayerWallet.balance(p),pay=100L*dollars;if(Long.MAX_VALUE-balance<pay)return fail(p,"Кошелёк переполнен");
        int before=j.getInt("rep_"+job.trader()),after=TransactionService.reputation(j,job.trader(),reputation);
        String notice="$"+dollars+" • "+(after>=before?"+":"")+(after-before)+" реп.";
        j.putString("supply02Outcome_"+job.id(),notice);
        if (!TransactionService.finish(p,j,plan,balance+pay,job.id(),outcome,now,notice).ok())return false;
        HillContractBlocks.reconcile(p.serverLevel());
        if (p.containerMenu instanceof ShopMenu menu && menu.stillValid(p)) menu.report(reply+"\n"+notice); else say(p,reply+" • "+notice);
        return true;
    }
    static boolean reportReady(ServerPlayer p,UUID attempt) {
        if (!Contracts.eligible(p))return false;var r=run(PlayerWallet.journal(p),SUPPLY);
        return live(SUPPLY,r,System.currentTimeMillis()) && ContractAttempt.matches(r,attempt) && r.getInt("step")==1;
    }
    static Delivery.Scene reportScene(ServerPlayer p) {
        var r=run(PlayerWallet.journal(p),SUPPLY);int have=count(p,r,goods(r),false),total=r.getInt("total");
        return new Delivery.Scene("Бодян: Ну что, сколько привёз? У тебя "+Math.min(have,total)+" из "+total+" единиц заказа.",List.of(
                new Delivery.Option("supply02_all","Отдать всё, что принёс"),new Delivery.Option("supply02_half","Отдать половину"),new Delivery.Option("supply02_keep","Оставить всё себе")));
    }
    static void answer(ServerPlayer p,ShopMenu menu,UUID attempt,String answer) {
        if (!menu.stillValid(p)||menu.trader().shop()!=Shop.Station.HILL||!reportReady(p,attempt))return;
        var j=TransactionService.journal(p);var r=run(j,SUPPLY);var job=Contracts.book.find(SUPPLY);long now=System.currentTimeMillis();
        int total=r.getInt("total");if(total<=0||r.getInt("received")!=total)return;
        var item=goods(r);int have=Math.min(total,count(p,r,item,false));
        int n=switch(answer){case "supply02_all" -> have;case "supply02_half" -> Math.min(have,total/2);case "supply02_keep" -> 0;default -> -1;};
        if(n<0)return;
        var plan=new InventoryPlan(p.getInventory());if(!take(p,r,item,n,false,plan))return;
        var receipt=new CompoundTag();receipt.putUUID("attempt",attempt);receipt.putString(SKU,r.getString(SKU));receipt.putInt(DELIVERED,n);j.put(RECEIPT,receipt);
        if(n==0)j.putLong(IGNORE,now+10*ContractBook.MINUTE);
        finish(p,j,job,plan,now,n==total?job.dollars():0,n==total?job.reputation():n==0?0:-job.reputation(),
                n==total?ContractOutcome.DELIVERY:n==0?ContractOutcome.BETRAYAL:ContractOutcome.ALTERNATIVE,
                n==total?"Бодян: Отлично, весь товар на месте.":n==0?"Бодян: Да пошёл ты. Десять минут не подходи.":"Бодян: Не весь груз? Ладно. Но больше так не делай.");
    }
    static boolean blocked(ServerPlayer p,Shop.Station station) {
        var j=PlayerWallet.journal(p);if(station==Shop.Station.HILL)return j.getLong(IGNORE)>System.currentTimeMillis();
        if(station!=Shop.Station.MEDICAL)return false;
        var r=run(j,MED);return active(r)&&!key(p,r);
    }
    static boolean beforeTalk(ServerPlayer p,Shop.Station station) {
        if(station==Shop.Station.HILL){if(!blocked(p,station))return false;hint(p,"Бодян игнорирует вас");return true;}
        if(station!=Shop.Station.MEDICAL)return false;
        var j=TransactionService.journal(p);var r=run(j,MED);long now=System.currentTimeMillis();var plan=new InventoryPlan(p.getInventory());
        if(active(r)&&!key(p,r)) {
            if(medicalKeyOnCursor(p,r)){hint(p,"Верните ключ в инвентарь");return true;}
            discard(p,r,plan);j.putBoolean(DEBT,true);ContractOutcome.CANCELLED.apply(j,MED,now);
            if(!Contracts.commit(p,j,plan,"Ключ потерян • долг Доку $150"))return true;
            say(p,"Док: Ключ потерял? $150. Shift + ПКМ, чтобы оплатить.");return true;
        }
        if (!j.getBoolean(DEBT))return false;
        if (!p.isShiftKeyDown()){hint(p,"Док: Долг $150 • Shift + ПКМ — оплатить. Торговля доступна.");return false;}
        long balance=PlayerWallet.balance(p);if(balance<15000){hint(p,"Долг Доку $150 • торговля доступна до погашения");return false;}
        j.remove(DEBT);Contracts.save(p,j,plan,balance-15000,"Долг Доку погашен −$150");return true;
    }
    static void cancel(ServerPlayer p,CompoundTag j,String id,CompoundTag r,InventoryPlan plan,boolean expiry,boolean admin) {
        if(!active(r))return;
        if(id.equals(MED)&&ReliabilityRules.medicalDebt(admin,key(p,r)))j.putBoolean(DEBT,true);
        discard(p,r,plan);
        if(id.equals(SUPPLY)&&!admin&&r.getInt("received")>0) {
            j.putLong(IGNORE,System.currentTimeMillis()+10*ContractBook.MINUTE);
            Contracts.recordCompletion(j,id,r,System.currentTimeMillis());j.putBoolean("kept_"+id,true);j.putString("supply02Outcome_"+id,"Груз оставлен • без выплаты");
        }
    }
    static String cancellation(CompoundTag r,String id) {
        if(!active(r))return "";
        if(id.equals(MED))return " Верните ключ; за потерю долг $150. Квестовый груз будет изъят.";
        if(id.equals(SUPPLY)&&r.getInt("received")>0)return " Груз останется у вас; Бодян игнорирует 10 мин.";
        return " Квестовые предметы будут изъяты.";
    }
    public static UUID hospitalAttempt(ServerPlayer p) {
        if(!Contracts.eligible(p))return null;var r=run(PlayerWallet.journal(p),MED);
        return live(MED,r,System.currentTimeMillis())&&r.getInt("step")>=1?r.getUUID(ContractAttempt.KEY):null;
    }
    public static int hospitalMask(ServerPlayer p,UUID attempt) {
        if(!Objects.equals(hospitalAttempt(p),attempt))return 7;var j=PlayerWallet.journal(p);var r=run(j,MED);
        return j.contains("hospitalRaidPeriod")&&j.getLong("hospitalRaidPeriod")==r.getLong("raidPeriod")?j.getInt("hospitalRaidMask")&7:0;
    }
    public static boolean hospitalSpawned(ServerPlayer p,UUID attempt,int site) {
        if(site<0||site>=3||!Objects.equals(hospitalAttempt(p),attempt)||(hospitalMask(p,attempt)&(1<<site))!=0)return false;
        var j=TransactionService.journal(p);var r=run(j,MED);j.putLong("hospitalRaidPeriod",r.getLong("raidPeriod"));j.putInt("hospitalRaidMask",hospitalMask(p,attempt)|(1<<site));
        return TransactionService.progress(p,j,new InventoryPlan(p.getInventory()),"").ok();
    }
}
