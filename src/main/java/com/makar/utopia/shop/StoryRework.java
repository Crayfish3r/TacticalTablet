package com.makar.utopia.shop;

import com.makar.utopia.Performance;

import com.makar.utopia.Utopia;
import com.makar.utopia.boundary.CityBoundaries;
import com.makar.utopia.crate.CrowbarItem;
import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.survival.Supplies;
import com.makar.utopia.tutorial.StoryRules;
import com.makar.utopia.tutorial.StoryRules.Phase;
import com.makar.utopia.tutorial.StoryRules.Point;
import com.makar.utopia.tutorial.TutorialRules.Step;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.util.*;

import static com.makar.utopia.shop.DeliveryRules.*;
import static com.makar.utopia.shop.Shop.Station.*;
import static com.makar.utopia.shop.ContractNetwork.*;
import static com.makar.utopia.tutorial.StoryRules.*;

/** Personal onboarding. The journal and inventory are the only authoritative reward state.
 * No global block, spawn, loot table, quota, entity, chunk ticket or second ledger is created. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class StoryRework {
    static final String KEY="story055", BOUND="UtopiaStory055", SAMPLE="UtopiaPortFinder";
    static final String TRAIN_ID="training055", RADIO_ID="spectre055";
    private static final UUID ZERO=new UUID(0,0);
    private static final Map<UUID,Runtime> runs=new HashMap<>();
    private static final class Runtime {
        long landTick, nextRadio, retryAt;
        Object level;
        StoryNetwork.Snapshot sent;
    }
    private StoryRework() {}
    private static CompoundTag data(CompoundTag journal) { return journal.getCompound(KEY); }
    static Phase phase(CompoundTag journal) {
        if (!journal.contains(KEY,Tag.TAG_COMPOUND)) return Phase.LEGACY;
        var d=data(journal);
        if (!d.contains("phase",Tag.TAG_INT) || !d.hasUUID("token")) return Phase.LEGACY;
        try { var phase=Phase.decode(d.getInt("phase")); return phase.persisted()?phase:Phase.LEGACY; }
        catch(IllegalArgumentException ex) { return Phase.LEGACY; }
    }
    static boolean enabled(CompoundTag j) { return phase(j)!=Phase.LEGACY; }
    static boolean active(CompoundTag j) { return phase(j).active(); }
    static int completed(CompoundTag j) {
        return switch(phase(j)) {
            case LEGACY -> -1;
            case INTRO -> Delivery.stage(j)==Stage.OFFER?1:0;
            case PORT_WAIT,PORT_FALLING,PORT_READY,PORT_OPEN,RETURN -> 1;
            case ROUTE,PARCEL -> 2;
            case TRAIN -> 3;
            case RADIO,WHISKEY_READY,WHISKEY_OPEN -> 4;
            case CHOICE -> 5;
            case DONE -> 6;
        };
    }
    /** Invalid saved state must fail closed rather than fall through to a legacy reward. */
    static boolean valid(CompoundTag j) {
        if (!j.contains(KEY)) return true;
        Phase phase=phase(j); var d=data(j);
        if (phase==Phase.LEGACY || !j.contains(Delivery.KEY) || ZERO.equals(d.getUUID("token"))) return false;
        Stage stage=Delivery.stage(j);
        boolean matches=switch(phase) {
            case INTRO -> stage==Stage.INTRO || stage==Stage.DOC || stage==Stage.OFFER;
            case PORT_WAIT,PORT_READY,PORT_OPEN -> stage==Stage.PORT;
            case RETURN -> stage==Stage.RETURN;
            case ROUTE -> stage==Stage.ROUTE;
            case PARCEL -> stage==Stage.MARKET;
            case TRAIN,RADIO,WHISKEY_READY,WHISKEY_OPEN -> stage==Stage.PICKUP;
            case CHOICE -> stage==Stage.CARRY;
            case DONE -> stage==Stage.END || stage==Stage.CACHE || stage==Stage.CACHE_OFFER;
            default -> false;
        };
        if (!matches || phase.opening() && (!d.contains("openAt",Tag.TAG_LONG) || d.getLong("openAt")<=0)
                || phase==Phase.RADIO && (!d.contains("radioAt",Tag.TAG_LONG) || d.getLong("radioAt")<=0)
                || (phase==Phase.PARCEL || phase==Phase.CHOICE) && !d.hasUUID(ContractItems.CARGO)) return false;
        if (phase==Phase.DONE) {
            try { Side.valueOf(j.getString("supplySide")); } catch(IllegalArgumentException ex) { return false; }
        } else if (j.contains("supplySide")) return false;
        return true;
    }
    private static void set(CompoundTag j,Phase phase) {
        if (!transition(phase(j),phase)) throw new IllegalStateException("Invalid story transition "+phase(j)+" -> "+phase);
        var d=data(j);
        d.putInt("phase",phase.ordinal()); d.putUUID("token",UUID.randomUUID());
        d.remove("openAt"); d.remove("radioAt");
        j.put(KEY,d);
        Stage stage=switch(phase) {
            case PORT_WAIT,PORT_READY,PORT_OPEN -> Stage.PORT;
            case RETURN -> Stage.RETURN;
            case ROUTE -> Stage.ROUTE;
            case PARCEL -> Stage.MARKET;
            case TRAIN,RADIO,WHISKEY_READY,WHISKEY_OPEN -> Stage.PICKUP;
            case CHOICE -> Stage.CARRY;
            case DONE -> Stage.END;
            default -> throw new IllegalArgumentException("Not a story transition: "+phase);
        };
        Delivery.move(j,stage);
        j.remove(Delivery.UNTIL); // Training after the medic has no timeout or repeated quest payout.
        if (phase==Phase.DONE || phase==Phase.ROUTE) j.remove("track");
        else j.putString("track",id(phase));
    }
    static boolean migrate(ServerPlayer p,CompoundTag old) {
        if (old.contains(KEY)) return true;
        var next=old.copy();
        return !mark(next) || PlayerWallet.commit(p,Map.of(),PlayerWallet.balance(p),next);
    }
    /** Legacy late chapters remain finishable on their original rules, never replay the paid route. */
    static boolean mark(CompoundTag j) {
        if (j.contains(KEY) || j.contains("supplySide")) return false;
        Stage stage=Delivery.stage(j);
        Phase first=switch(stage) {
            case INTRO,DOC,OFFER,PORT -> Phase.INTRO;
            case RETURN -> Phase.RETURN;
            case ROUTE -> Phase.ROUTE;
            default -> Phase.LEGACY;
        };
        if (first==Phase.LEGACY) return false;
        if (stage==Stage.PORT || stage==Stage.RETURN || stage==Stage.ROUTE) {
            var backup=new CompoundTag(); backup.putString("stage",stage.name());
            backup.putLong("until",j.getLong(Delivery.UNTIL)); backup.putString("track",j.getString("track"));
            j.put("beforeStory055",backup); if (stage==Stage.PORT) Delivery.move(j,Stage.OFFER);
        }
        if (first==Phase.INTRO) {
            var d=new CompoundTag(); d.putInt("phase",first.ordinal()); d.putUUID("token",UUID.randomUUID()); j.put(KEY,d);
        } else set(j,first);
        return true;
    }
    static void afterSale(CompoundTag j) { if (enabled(j) && phase(j)==Phase.RETURN) set(j,Phase.ROUTE); }
    private static boolean sample(ServerPlayer p,ItemStack stack) {
        var tag=stack.getTag(); return stack.is(Items.GUNPOWDER) && tag!=null && tag.contains(SAMPLE)
                && PlayerOwners.tagMatches(tag,SAMPLE,p);
    }
    static boolean portSale(ServerPlayer p,ItemStack stack) {
        if (phase(PlayerWallet.journal(p))!=Phase.RETURN) return false;
        if (sample(p,stack)) return true;
        // If a newcomer lost the one tutorial sample, a normal successful sale can finish the lesson.
        for (int i=0;i<36;i++) {
            var existing=p.getInventory().getItem(i);
            if (!sample(p,existing)) continue;
            var quote=Market.sale(HILL,existing);
            if (quote!=null && quote.quote().restriction()==ShopMenu.Result.NONE && !quote.totals().isEmpty()) return false;
        }
        var product=ShopCatalog.match(HILL,stack);
        return product!=null && !Market.tag(product) && !bound(stack);
    }
    private static String id(Phase phase) {
        return switch(phase) {
            case PORT_WAIT,PORT_FALLING,PORT_READY,PORT_OPEN,RETURN -> "beyond";
            case ROUTE,PARCEL -> "missing";
            case TRAIN -> TRAIN_ID;
            case RADIO,WHISKEY_READY,WHISKEY_OPEN -> RADIO_ID;
            case CHOICE -> "ties";
            default -> "";
        };
    }
    static boolean trackable(CompoundTag j,String id) {
        Phase phase=phase(j); return phase.active() && phase!=Phase.ROUTE && id(phase).equals(id);
    }
    private static Delivery.Scene say(String text,Delivery.Option... choices) { return new Delivery.Scene(text,List.of(choices)); }
    private static Delivery.Option option(String id,String text) { return new Delivery.Option(id,text); }
    static Delivery.Scene scene(CompoundTag j,Shop.Station station) {
        Phase phase=phase(j); Stage stage=Delivery.stage(j);
        if (phase==Phase.LEGACY || phase==Phase.DONE || phase==Phase.INTRO && stage!=Stage.OFFER) return null;
        if (station==HILL) {
            if (phase==Phase.INTRO) return say("Витя не напугал? В Порту скоро сбросят ящик с припасами. Дождись его на отмеченной площадке. Нужна монтировка; если своя есть, вторую не покупай.",option("story_port","[Взять] Схожу в Порт."));
            if (phase.port()) return say("Дождись сброса на метке, вскрой ящик монтировкой и забери находку. Если потерял инструмент, проверь магазин.",option("story_tool","Проверить монтировки."));
            if (phase==Phase.RETURN) return say("Вот теперь продай находку. За первую ходку $15 и +7 репутации. Потерял находку или склад заполнен — продай другой обычный товар.",option("sell","[Продать] Покажи, что купишь."),option("story_recover_sample","[Вернуть] Находка потеряна."));
            if (phase==Phase.ROUTE) return say("Есть тут один торгаш в зоне Чёрного рынка. Псевдоним — Спектр. Сходи к нему, отдай посылку, а заодно спроси, нет ли поблизости поставок для нашего Холма.",option("story_parcel","[Взять] Отнесу посылку Спектру."));
            if (phase==Phase.PARCEL) return say("Отнеси посылку Спектру и спроси про поставки. Если потерял её, скажи мне.",option("story_reissue","[Восстановить] Посылка потеряна."));
        }
        if (station==MARKET && phase==Phase.PARCEL)
            return say("От Бодяна? Давай посылку. Насчёт груза — ничего не знаю. Держи десять долларов, жетон тренера и три энергетика; с жетоном можешь заглянуть к Эдику.",option("story_deliver","[Передать] Посылка от Бодяна."));
        if (phase==Phase.CHOICE && station!=EDIK) {
            Side side=Side.valueOf(station.name());
            String speech=switch(station) {
                case HILL -> "Jack Daniels? Редкая вещь. Оставь мне бутылку — рассчитаюсь и подкину припасов.";
                case MEDICAL -> "Хорошая бутылка — ценная вещь для обмена. Если отдашь её мне, дам лекарства и деньги.";
                case MARKET -> "О, ты нашёл виски. Я выкуплю его. За хорошую работу будет и оплата, и доверие.";
                default -> "";
            };
            return say(speech+"\n"+side.terms()+". Решение окончательное.",
                    option("story_give_"+station.name(),"[Передать] Бутылка твоя."),
                    // The retired FREE/cache branch is readable in old saves, not offered.
                    option("story_recover_bottle","[Восстановить] Бутылка потеряна."));
        }
        return say(switch(station) {
            case HILL -> "Товар на полках. За работой загляни в контракты.";
            case MEDICAL -> "Как самочувствие? Припасы на столе.";
            case MARKET -> "Покупаешь или продаёшь?";
            default -> "Загляни на тренировку.";
        });
    }
    static String reaction(Shop.Station station,Side side) {
        if (side==Side.FREE) return "Решил оставить бутылку себе? Твоё дело. Здесь каждый сам выбирает, с кем работать.";
        if (station.name().equals(side.name())) return "Спасибо за бутылку. С тобой приятно иметь дело.";
        return "Слышал, ты отдал виски другому. Ладно, посмотрим, как дальше будем работать.";
    }
    private static final String TRAIN_TOKEN="UtopiaTrainingToken", TRAIN_TOOL="UtopiaTrainingTool";
    private static ItemStack starter(ItemStack stack) {
        stack.getOrCreateTag().putBoolean("UtopiaRespawnSupply",true); return stack;
    }
    static boolean giftLight(ServerPlayer p,InventoryPlan plan) {
        var items=net.minecraftforge.registries.ForgeRegistries.ITEMS;
        for (String id:List.of("flashieratmosphere:old_flashlight","flashlightmod:battery")) {
            var item=items.getValue(new net.minecraft.resources.ResourceLocation(id));
            // Optional compatibility: never block the story when the external mod is missing.
            if (item==null || item==Items.AIR) continue;
            var stack=new ItemStack(item);
            if (id.equals("flashlightmod:battery") && !TradeCondition.prepareNew(stack)) {
                Utopia.LOGGER.warn("Tutorial battery charge is empty or unsupported: {}",id);
                continue;
            }
            if (!plan.add(starter(stack))) return fail(p,"Освободи место для фонарика и батарейки");
        }
        return true;
    }
    static boolean validTrainingToken(CompoundTag j,ItemStack stack) {
        if (!stack.is(Utopia.TRAINER_TOKEN.get())) return false;
        var tag=stack.getTag();
        if (tag==null || !tag.contains(TRAIN_TOKEN)) return true;
        return phase(j)==Phase.TRAIN && tag.hasUUID(TRAIN_TOKEN) && data(j).hasUUID(TRAIN_TOKEN)
                && tag.getUUID(TRAIN_TOKEN).equals(data(j).getUUID(TRAIN_TOKEN));
    }
    static boolean issueTrainingToken(CompoundTag j,InventoryPlan plan) {
        UUID token=UUID.randomUUID();
        var stack=starter(new ItemStack(Utopia.TRAINER_TOKEN.get()));
        stack.getOrCreateTag().putUUID(TRAIN_TOKEN,token);
        if (!plan.add(stack)) return false;
        data(j).putUUID(TRAIN_TOKEN,token); return true;
    }
    public static boolean tutorialTool(ItemStack stack) {
        return stack.getTag()!=null && stack.getTag().contains(TRAIN_TOOL);
    }
    private static boolean validTool(CompoundTag j,ItemStack stack) {
        if (stack.isEmpty() || !stack.is(Utopia.CROWBAR.get())
                || stack.isDamageableItem() && stack.getDamageValue()>=stack.getMaxDamage()) return false;
        if (!tutorialTool(stack)) return true;
        return stack.getTag().hasUUID(TRAIN_TOOL) && data(j).hasUUID(TRAIN_TOOL)
                && stack.getTag().getUUID(TRAIN_TOOL).equals(data(j).getUUID(TRAIN_TOOL));
    }
    private static boolean crowbar(ServerPlayer p,CompoundTag j) {
        for (int i=0;i<p.getInventory().getContainerSize();i++) if (validTool(j,p.getInventory().getItem(i))) return true;
        return validTool(j,p.containerMenu.getCarried());
    }
    private static boolean affordableCrowbar(ServerPlayer p) {
        int rep=Contracts.reputation(p,HILL); boolean special="HILL".equals(Delivery.side(p));
        long balance=PlayerWallet.balance(p);
        for (var product:Market.catalog(HILL)) {
            if (!product.itemId().toString().equals("utopia:crowbar") || !Market.permitted(HILL,product,special)) continue;
            var offer=Market.offer(HILL,product,rep);
            if (offer.lots()>0 && offer.cents()>0 && offer.cents()<=balance) return true;
        }
        return Market.usedOffers(HILL,rep,special).stream().anyMatch(o->o.product().itemId().toString().equals("utopia:crowbar") && o.cents()<=balance);
    }
    private static boolean toolPhase(Phase phase) {
        return phase==Phase.INTRO || phase==Phase.PORT_WAIT || phase==Phase.PORT_READY || phase==Phase.WHISKEY_READY;
    }
    static boolean needsTool(ServerPlayer p,CompoundTag j) {
        Phase phase=phase(j);
        return !p.isCreative() && !p.isSpectator() && toolPhase(phase) && (phase!=Phase.INTRO || Delivery.stage(j)!=Stage.INTRO) && !crowbar(p,j);
    }
    static boolean welcomeToken(CompoundTag j,UUID token) {
        return token!=null && !ZERO.equals(token) && data(j).hasUUID("token") && token.equals(data(j).getUUID("token"));
    }
    private static boolean hasSample(ServerPlayer p) {
        for (int i=0;i<p.getInventory().getContainerSize();i++) if (sample(p,p.getInventory().getItem(i))) return true;
        return sample(p,p.containerMenu.getCarried());
    }
    private static ItemStack sampleStack(ServerPlayer p) {
        var item=new ItemStack(Items.GUNPOWDER);
        PlayerOwners.put(item.getOrCreateTag(),SAMPLE,p.getUUID()); Contracts.markFound(item); return item;
    }
    private static StoryNetwork.Guide guidance(ServerPlayer p,CompoundTag j) {
        if (!NewPlayerExperience.training(j) || NewPlayerExperience.welcome(j)) return StoryNetwork.Guide.NONE;
        Phase phase=phase(j);
        if (phase==Phase.INTRO) return switch(Delivery.stage(j)) {
            case DOC -> StoryNetwork.Guide.DOC;
            case OFFER -> needsTool(p,j)?StoryNetwork.Guide.TOOL:StoryNetwork.Guide.BODYAN;
            default -> StoryNetwork.Guide.BODYAN;
        };
        if (needsTool(p,j)) return StoryNetwork.Guide.TOOL;
        if (phase==Phase.PARCEL && !hasCargo(p,j,QuestItem.SPECIAL_CASE.item())) return StoryNetwork.Guide.PARCEL;
        if (phase==Phase.RETURN && !hasSample(p) && !data(j).getBoolean("sampleRecovery")) return StoryNetwork.Guide.SAMPLE;
        if (phase==Phase.CHOICE) return hasCargo(p,j,Supplies.JACK_DANIELS.get())?StoryNetwork.Guide.CHOICE:StoryNetwork.Guide.BOTTLE;
        if (phase==Phase.LEGACY && Delivery.stage(j)==Stage.CARRY) return StoryNetwork.Guide.CHOICE;
        return StoryNetwork.Guide.NONE;
    }
    /** Project the authoritative tutorial objective onto its current card, even before accepting a dialogue. */
    static void guideCards(ServerPlayer p,CompoundTag j,List<Card> cards) {
        if (!NewPlayerExperience.training(j) || NewPlayerExperience.welcome(j)) return;
        var guide=guidance(p,j);
        for (int i=0;i<cards.size();i++) {
            var card=cards.get(i);
            if (card.chapter()<=0 || card.status()==Status.DONE) continue;
            var at=guide==StoryNetwork.Guide.NONE?null:station(guide==StoryNetwork.Guide.DOC?MEDICAL:HILL);
            int x=at==null?card.x():at.x(),z=at==null?card.z():at.z(),radius=at==null?card.radius():4;
            cards.set(i,new Card(card.id(),card.trader(),card.title(),card.brief(),card.chapter(),card.status(),card.step(),
                    card.lines(),card.reward(),card.expires(),radius>0,x,z,radius,card.attempt(),card.cancellation()));
            break;
        }
    }
    private static boolean needsGift(ServerPlayer p,CompoundTag j) {
        return !crowbar(p,j) && (data(j).getBoolean("toolGiven") || !affordableCrowbar(p));
    }
    private static boolean giveTool(CompoundTag j,InventoryPlan plan) {
        var stack=starter(new ItemStack(Utopia.CROWBAR.get())); UUID token=UUID.randomUUID();
        stack.getOrCreateTag().putUUID(TRAIN_TOOL,token);
        if (!plan.add(stack)) return false;
        data(j).putUUID(TRAIN_TOOL,token); data(j).putBoolean("toolGiven",true); return true;
    }
    /** The same inventory-aware choices are used for rendering and accepting dialogue actions. */
    static Delivery.Scene recoveryOptions(ServerPlayer p,CompoundTag j,Shop.Station station,Delivery.Scene scene) {
        Phase phase=phase(j); var list=new ArrayList<Delivery.Option>();
        boolean missingParcel=phase==Phase.PARCEL && !hasCargo(p,j,QuestItem.SPECIAL_CASE.item());
        boolean missingBottle=phase==Phase.CHOICE && !hasCargo(p,j,Supplies.JACK_DANIELS.get());
        for (var o:scene.options()) {
            switch(o.id()) {
                case "story_tool" -> { /* added below only while a tool is needed */ }
                case "story_reissue" -> { if (missingParcel) list.add(option(o.id(),"[Вернуть] Посылка потеряна")); }
                case "story_recover_bottle" -> { if (missingBottle) list.add(option(o.id(),"[Вернуть] Бутылка потеряна")); }
                case "story_keep" -> { /* retired */ }
                case "story_recover_sample" -> {
                    if (station==HILL && phase==Phase.RETURN && !hasSample(p) && !data(j).getBoolean("sampleRecovery")) list.add(o);
                }
                case "story_deliver" -> { if (!missingParcel) list.add(o); }
                default -> { if (!o.id().startsWith("story_give_") || !missingBottle) list.add(o); }
            }
        }
        if (station==HILL && needsTool(p,j))
            list.add(option("story_tool",needsGift(p,j)?"[Вернуть] Нужна монтировка":"Купить монтировку"));
        String speech=scene.text();
        if (missingParcel && station==MARKET) speech="Посылки нет. Вернись к Бодяну — он выдаст новую.";
        if (missingBottle && station!=EDIK) speech="Бутылка потеряна. Восстанови задание и забери её из личного ящика.";
        return new Delivery.Scene(speech,List.copyOf(list));
    }
    private static boolean hasCargo(ServerPlayer p,CompoundTag j,net.minecraft.world.item.Item item) {
        var carried=p.containerMenu.getCarried();
        return cargoSlot(p,j,item)>=0 || carried.is(item) && bound(carried) && ContractItems.matches(carried,data(j));
    }
    private static boolean save(ServerPlayer p,CompoundTag j,InventoryPlan plan,long cents,String notice) {
        boolean ok=Contracts.save(p,j,plan,cents,notice);
        if (ok) { sync(p,false); TutorialService.sync(p); }
        return ok;
    }
    private static boolean save(ServerPlayer p,CompoundTag j,InventoryPlan plan,String notice) { return save(p,j,plan,PlayerWallet.balance(p),notice); }
    private static boolean fail(ServerPlayer p,String text) { p.displayClientMessage(Component.literal(text),true); return false; }
    private static boolean issue(ServerPlayer p,CompoundTag j,InventoryPlan plan,ItemStack item) {
        item.getOrCreateTag().putBoolean(BOUND,true);
        var d=data(j); if (!ContractItems.issue(plan,d,item)) return fail(p,"Освободи место в рюкзаке для сюжетного предмета");
        j.put(KEY,d); return true;
    }
    private static int cargoSlot(ServerPlayer p,CompoundTag j,net.minecraft.world.item.Item item) {
        var d=data(j);
        for (int i=0;i<p.getInventory().getContainerSize();i++) {
            var stack=p.getInventory().getItem(i);
            if (stack.is(item) && bound(stack) && ContractItems.matches(stack,d)) return i;
        }
        return -1;
    }
    static boolean bound(ItemStack stack) { var tag=stack.getTag(); return tag!=null && tag.getBoolean(BOUND); }
    @SubscribeEvent public static void preventUse(LivingEntityUseItemEvent.Start e) {
        if (bound(e.getItem())) e.setCanceled(true);
    }
    static boolean choose(ServerPlayer p,CompoundTag j,Shop.Station station,String action) {
        Phase phase=phase(j); var plan=new InventoryPlan(p.getInventory());
        switch(action) {
            case "story_port","story_tool" -> {
                boolean start=phase==Phase.INTRO && Delivery.stage(j)==Stage.OFFER && action.equals("story_port");
                if (station!=HILL || !start && (!action.equals("story_tool") || !needsTool(p,j))) return false;
                boolean gift=needsGift(p,j);
                if (!start && !gift) {
                    if (p.containerMenu instanceof ShopMenu menu) menu.refreshConversation();
                    return true;
                }
                if (gift && !giveTool(j,plan)) return fail(p,"Освободи место под монтировку");
                if (start) set(j,Phase.PORT_WAIT);
                if (!save(p,j,plan,gift?"Бодян • Учебная монтировка выдана":"Первая ходка • Дождись сброса в Порту")) return false;
                if (gift && p.containerMenu instanceof ShopMenu menu)
                    menu.epilogue(HILL,List.of(new Conversation.Line("Не хватает денег или нет инструмента? Держи мою учебную монтировку. Она нужна для твоих сюжетных ящиков.","Спасибо, выдвигаюсь.")));
                return true;
            }
            case "story_parcel","story_reissue" -> {
                if (station!=HILL || !(phase==Phase.ROUTE && action.equals("story_parcel") || phase==Phase.PARCEL && action.equals("story_reissue"))) return false;
                if (phase==Phase.PARCEL && hasCargo(p,j,QuestItem.SPECIAL_CASE.item())) return fail(p,"Посылка уже у тебя.");
                set(j,Phase.PARCEL);
                if (!issue(p,j,plan,new ItemStack(QuestItem.SPECIAL_CASE.item()))) return false;
                return save(p,j,plan,"Новый рейс • Доставь посылку Спектру");
            }
            case "story_deliver" -> {
                if (station!=MARKET || phase!=Phase.PARCEL) return false;
                int slot=cargoSlot(p,j,QuestItem.SPECIAL_CASE.item());
                if (slot<0) return fail(p,"Нужна посылка Бодяна. Потерял — вернись к нему.");
                plan.set(slot,ItemStack.EMPTY);
                data(j).remove(ContractItems.CARGO); set(j,Phase.TRAIN);
                if (!issueTrainingToken(j,plan) || !plan.add(new ItemStack(Supplies.ENERGY_DRINK.get(),ENERGY_COUNT)))
                    return fail(p,"Освободи место для жетона и энергетиков");
                long balance=PlayerWallet.balance(p); if (balance>Long.MAX_VALUE-PARCEL_CENTS) return fail(p,"Кошелёк переполнен");
                if (!save(p,j,plan,balance+PARCEL_CENTS,"Новый рейс • $10, жетон и 3 энергетика. Теперь к Эдику")) return false;
                if (p.containerMenu instanceof ShopMenu menu) menu.epilogue(MARKET,List.of(new Conversation.Line("Спасибо, посылку получил. А про поставки для Холма — ничего не слышал. Держи десять долларов, жетон тренера и три энергетика. Загляни к Эдику, он научит тебя полезному приёму.","Ладно, найду Эдика.")));
                return true;
            }
            case "story_keep" -> { return false; }
            case "story_recover_sample" -> {
                if (station!=HILL || phase!=Phase.RETURN || hasSample(p) || data(j).getBoolean("sampleRecovery")) return false;
                if (!plan.add(sampleStack(p))) return fail(p,"Освободи место под учебный образец");
                data(j).putBoolean("sampleRecovery",true);
                return save(p,j,plan,"Учебный образец восстановлен • Продай его Бодяну");
            }
            case "story_recover_bottle" -> {
                if (phase!=Phase.CHOICE || station==EDIK || hasCargo(p,j,Supplies.JACK_DANIELS.get())) return fail(p,"Бутылка уже у тебя.");
                data(j).remove(ContractItems.CARGO); set(j,Phase.WHISKEY_READY);
                return save(p,j,plan,"Вернись к ящику Спектра за бутылкой");
            }
            default -> {
                if (!action.equals("story_give_"+station.name()) || station==EDIK) return false;
                return finish(p,j,Side.valueOf(station.name()));
            }
        }
    }
    private static boolean finish(ServerPlayer p,CompoundTag j,Side side) {
        if (side==Side.FREE || phase(j)!=Phase.CHOICE || j.contains("supplySide")) return false;
        int slot=cargoSlot(p,j,Supplies.JACK_DANIELS.get());
        if (slot<0) return fail(p,"Нужна бутылка из ящика Спектра.");
        var plan=new InventoryPlan(p.getInventory());
        plan.set(slot,ItemStack.EMPTY);
        data(j).remove(ContractItems.CARGO);
        for (int i=0;i<p.getInventory().getContainerSize();i++) {
            var stack=p.getInventory().getItem(i);
            if (tutorialTool(stack) && validTool(j,stack)) {
                var keep=stack.copy(); keep.removeTagKey(TRAIN_TOOL); plan.set(i,keep);
            }
        }
        data(j).remove(TRAIN_TOOL); data(j).remove(TRAIN_TOKEN);
        j.putString("supplySide",side.name());
        for (int i=0;i<3;i++) TransactionService.reputation(j,ContractBook.TRADERS.get(i),side.rep.get(i));
        set(j,Phase.DONE);
        // Preserve the established side rewards and unlocks. Keeping the bottle replaces the old reserve delivery.
        switch(side) {
            case HILL -> { Delivery.reward(j,"utopia:canned_salo",2); Delivery.reward(j,"utopia:energy_drink",1); }
            case MEDICAL -> { Delivery.reward(j,"moderndamage:israeli_bandage",4); Delivery.reward(j,"moderndamage:nar_mfak_kit",1); }
            case MARKET -> Delivery.reward(j,"utopia:energy_drink",1);
            case FREE -> throw new IllegalStateException("Retired choice");
        }
        NewPlayerExperience.markCompletion(j);
        int cash=NewPlayerExperience.finalReward(j,side.cash);
        // Money, completion, consumed bottle and deferred items use the same WAL commit.
        if (!Delivery.grant(p,j,cash,"Обучение завершено • Стартовый капитал $200 • "+side.title,plan)) return false;
        sync(p,false); TutorialService.sync(p); Waypoints.sync(p); return true;
    }
    /** Called inside the existing Edik skill purchase before its one and only commit. */
    static boolean trained(CompoundTag j) {
        if (phase(j)!=Phase.TRAIN) return false;
        data(j).remove(TRAIN_TOKEN);
        set(j,Phase.RADIO); data(j).putLong("radioAt",System.currentTimeMillis()+RADIO_MS); return true;
    }
    static void alreadyTrained(ServerPlayer p,int supported) {
        var j=PlayerWallet.journal(p);
        if (phase(j)!=Phase.TRAIN) return;
        // Assume one token when checking the skill tree: merely losing a token must NOT skip training.
        for (var skill:TrainingSkill.values()) if ((supported&(1<<skill.ordinal()))!=0
                && skill.canLearn(s->TrainingProgress.learned(j,s),1)) return;
        var next=j.copy(); var plan=new InventoryPlan(p.getInventory());
        // Unsupported or fully learned tree: finish the lesson without granting a fictitious skill.
        for (int i=0;i<p.getInventory().getContainerSize();i++) {
            var item=p.getInventory().getItem(i);
            if (item.hasTag() && item.getTag().contains(TRAIN_TOKEN) && validTrainingToken(j,item)) plan.set(i,ItemStack.EMPTY);
        }
        if (trained(next)) save(p,next,plan,"Эдик • Нет доступных новых приёмов. Продолжай сюжет, жди радиовызов.");
    }
    private static BlockPos pos(Point point) { return new BlockPos(point.x(),point.y(),point.z()); }
    private static Point crate(Phase phase) { return phase.port()?PORT:WHISKEY; }
    private static boolean site(ServerPlayer p,Point point) {
        var level=p.serverLevel(); var at=pos(point);
        if (!level.hasChunkAt(at) || !level.getWorldBorder().isWithinBounds(at) || level.isOutsideBuildHeight(at)) return false;
        return level.getBlockState(at).is(Utopia.INDUSTRIAL_CRATE.get())
                || level.isEmptyBlock(at) && Block.canSupportCenter(level,at.below(),Direction.UP);
    }
    private static boolean canReach(ServerPlayer p,Point point) {
        if (!site(p,point) || !near(p.getX(),p.getEyeY(),p.getZ(),point,5)) return false;
        var eye=p.getEyePosition(); var target=Vec3.atCenterOf(pos(point));
        var box=new AABB(point.x(),point.y(),point.z(),point.x()+1,point.y()+1,point.z()+1).inflate(.35);
        if (!box.contains(eye) && box.clip(eye,eye.add(p.getViewVector(1).scale(5.5))).isEmpty()) return false;
        var hit=p.serverLevel().clip(new ClipContext(eye,target,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
        return hit.getType()==HitResult.Type.MISS || hit.getBlockPos().equals(pos(point));
    }
    static void use(ServerPlayer p,Phase requested,UUID token) {
        if (!Contracts.eligible(p) || p.isCreative() || !PlayerWallet.ready(p) || p.containerMenu!=p.inventoryMenu
                || !p.inventoryMenu.getCarried().isEmpty()) return;
        var current=PlayerWallet.journal(p); var live=phase(current);
        if (!live.crate() || !data(current).hasUUID("token") || !interaction(live,requested,data(current).getUUID("token").equals(token),true,canReach(p,crate(live)))) return;
        if (live.opening()) return; // A second click cannot collect or wear the tool again.
        var j=current.copy(); var plan=new InventoryPlan(p.getInventory());
        {
            var stack=p.getMainHandItem();
            if (!validTool(j,stack)) { fail(p,"Нужна действующая монтировка в основной руке. Потерял — к Бодяну."); return; }
            plan.set(p.getInventory().selected,CrowbarItem.plannedOpening(stack));
            set(j,live.opened()); data(j).putLong("openAt",System.currentTimeMillis()+OPEN_MS);
            TutorialService.observeServer(j,Step.CROWBAR);
            if (save(p,j,plan,"Ящик открывается • Добыча поступит автоматически")) FieldWork.sound(p,Utopia.CRATE_OPEN_1);
        }
    }
    private static boolean collectOpened(ServerPlayer p,CompoundTag current,Phase live,long now) {
        if (!live.opening() || !com.makar.utopia.tutorial.FirstImpressionRules.rewardDue(now,data(current).getLong("openAt"),
                p.containerMenu==p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty())) return false;
        var j=current.copy(); var plan=new InventoryPlan(p.getInventory());
        // Persisted OPEN phase is the one-use claim. The tool was paid at the first click.
        // A failed/full inventory plan leaves OPEN intact; neither wear nor loot is duplicated.
        if (live==Phase.PORT_OPEN) {
            if (!plan.add(sampleStack(p))) return fail(p,"Освободи место для находки • Ящик уже открыт");
            j.putBoolean("trainingFound",true); set(j,Phase.RETURN);
            return save(p,j,plan,"Первая ходка • Продай находку Бодяну");
        }
        set(j,Phase.CHOICE);
        if (!issue(p,j,plan,new ItemStack(Supplies.JACK_DANIELS.get()))) return false;
        return save(p,j,plan,"Jack Daniels • Отдай одному из трёх торговцев");
    }
    private static Runtime runtime(ServerPlayer p) {
        var r=runs.computeIfAbsent(p.getUUID(),id->new Runtime());
        if (r.level!=p.level()) { r.level=p.level();r.landTick=r.nextRadio=r.retryAt=0;r.sent=null; }
        return r;
    }
    static void leave(ServerPlayer p) { runs.remove(p.getUUID()); }
    static void stop() { runs.clear(); }
    @SubscribeEvent public static void dimension(net.minecraftforge.event.entity.player.PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) leave(p);
    }
    static void sync(ServerPlayer p,boolean force) {
        if (!Contracts.eligible(p) || !PlayerWallet.ready(p)) return;
        var j=PlayerWallet.journal(p); Phase phase=phase(j);
        var r=runtime(p); int remaining=0;
        if (phase==Phase.PORT_WAIT && r.landTick!=0) {
            phase=Phase.PORT_FALLING;
            remaining=(int)Math.max(0,Math.min(DROP_TICKS,r.landTick-p.serverLevel().getGameTime()))*50;
        } else if (phase.opening()) remaining=StoryRules.remaining(System.currentTimeMillis(),data(j).getLong("openAt"),OPEN_MS);
        UUID token=data(j).hasUUID("token")?data(j).getUUID("token"):ZERO;
        var packet=new StoryNetwork.Snapshot(p.level().dimension().location().toString(),phase,token,remaining,data(j).getBoolean("bandits"),
                NewPlayerExperience.training(j),NewPlayerExperience.completion(j),NewPlayerExperience.welcome(j),
                j.getBoolean(NewPlayerExperience.CAPITAL),guidance(p,j));
        Performance.Snapshot.STORY.built();
        var old=r.sent;
        // Timer changes alone never produce traffic; on reconnect/request send remaining time.
        if (force || old==null || old.phase()!=packet.phase() || !old.token().equals(packet.token()) || old.warned()!=packet.warned()
                || old.onboarding()!=packet.onboarding() || !old.completion().equals(packet.completion())
                || old.welcome()!=packet.welcome() || old.capital()!=packet.capital() || old.guide()!=packet.guide()
                || !old.dimension().equals(packet.dimension())) {
            StoryNetwork.send(p,packet); r.sent=packet;
            if (old!=null && old.guide()!=packet.guide()) Contracts.refresh(p);
        }
    }
    static void tick(ServerPlayer p,long now) {
        var j=PlayerWallet.journal(p); Phase phase=phase(j);
        if (p.isCreative() || !PlayerWallet.ready(p)) return;
        if (NewPlayerExperience.training(j)) sync(p,false); // inventory loss can change the guide without a transaction
        if (!phase.active()) return;
        var r=runtime(p); if (now<r.retryAt) return;
        if (phase.opening()) {
            if (reached(now,data(j).getLong("openAt")) && p.containerMenu==p.inventoryMenu
                    && p.inventoryMenu.getCarried().isEmpty() && !collectOpened(p,j,phase,now)) r.retryAt=now+2000;
            return;
        }
        if (phase==Phase.PORT_WAIT) {
            if (needsTool(p,j)) {
                if (r.landTick!=0) { r.landTick=0; sync(p,false); }
                return;
            }
            if (!site(p,PORT)) {
                if (near(p.getX(),p.getY(),p.getZ(),WATCH,12) && p.tickCount%100==0) fail(p,"Площадка сброса недоступна: проверь 83 70 178");
                if (r.landTick!=0) { r.landTick=0; sync(p,false); }
                return;
            }
            if (r.landTick==0) {
                if (near(p.getX(),p.getY(),p.getZ(),WATCH,5) && p.containerMenu==p.inventoryMenu) {
                    r.landTick=p.serverLevel().getGameTime()+DROP_TICKS; sync(p,false); FieldWork.sound(p,Utopia.BEEP);
                }
            } else if (p.serverLevel().getGameTime()>=r.landTick) {
                var next=j.copy(); set(next,Phase.PORT_READY);
                if (save(p,next,new InventoryPlan(p.getInventory()),"Груз приземлился • Вскрой ящик монтировкой")) r.landTick=0;
                else r.retryAt=now+10000;
            }
        } else if (phase.crate() && p.tickCount%100==0 && near(p.getX(),p.getY(),p.getZ(),crate(phase),12) && !site(p,crate(phase))) {
            fail(p,"Учебный ящик: площадка недоступна, проверь координаты и опору");
        } else if (phase==Phase.PARCEL && !data(j).getBoolean("bandits")) {
            String area=CityBoundaries.contractArea(p.serverLevel(),p.getX(),p.getZ());
            if (area.equals("NEUTRAL") || area.equals("MARKET")) {
                var next=j.copy(); data(next).putBoolean("bandits",true);
                if (!save(p,next,new InventoryPlan(p.getInventory()),"Нейтральная зона • Здесь могут встретиться агрессивные бандиты")) r.retryAt=now+10000;
            }
        } else if (phase==Phase.RADIO && reached(now,data(j).getLong("radioAt")) && now>=r.nextRadio
                && p.containerMenu==p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty()) {
            r.nextRadio=now+5000;
            ShopNetwork.sendStory(p,new Conversation.Page(data(j).getUUID("token"),ShopNetwork.STORY_RADIO_REVISION,"Спектр","Рация • Новый груз",
                    "Слушай, всё-таки есть один груз. Совсем недалеко от тебя. Хочешь забрать? Скину координаты, как согласишься.",
                    List.of(new Conversation.Answer("[Принять] Заберу груз.","",false)),true,Conversation.View.RADIO));
        }
    }
    static boolean radio(ServerPlayer p,Conversation.Selection selection) {
        if (selection.revision()!=ShopNetwork.STORY_RADIO_REVISION) return false;
        if (!Contracts.eligible(p) || p.isCreative() || !PlayerWallet.ready(p) || selection.menu()!=-1 || selection.answer()!=0
                || p.containerMenu!=p.inventoryMenu || !p.inventoryMenu.getCarried().isEmpty()) return true;
        var j=PlayerWallet.journal(p).copy();
        if (phase(j)!=Phase.RADIO || !data(j).getUUID("token").equals(selection.session()) || !reached(System.currentTimeMillis(),data(j).getLong("radioAt"))) return true;
        set(j,Phase.WHISKEY_READY); save(p,j,new InventoryPlan(p.getInventory()),"Спектр • Координаты груза в планшете"); return true;
    }
    private static Point station(Shop.Station station) { var p=station.position(); return new Point(p.getX(),p.getY(),p.getZ()); }
    private static void card(CompoundTag j,List<Card> out,String id,int chapter,int trader,String title,String brief,List<String> lines,String reward,
                             int step,Status status,Point at,int radius,long until) {
        out.add(new Card(id,trader,title,brief,chapter,status,status==Status.DONE?lines.size():step,lines,reward,until,
                status!=Status.DONE && id.equals(j.getString("track")),at.x(),at.z(),radius));
    }
    static boolean cards(CompoundTag j,List<Card> out) {
        Phase phase=phase(j); Stage stage=Delivery.stage(j);
        if (phase==Phase.LEGACY || phase==Phase.INTRO && stage!=Stage.OFFER) return false;
        var hill=station(HILL); var market=station(MARKET);
        card(j,out,"welcome",1,0,"Новенький","Знакомство с Холмом",List.of("Поговорить с Бодяном","Забрать бандажи у Дока"),"2 бандажа • +5 Бодяну и Доку",2,Status.DONE,hill,4,0);
        Status port=phase==Phase.INTRO?Status.OFFER:phase.port()||phase==Phase.RETURN?Status.ACTIVE:Status.DONE;
        card(j,out,"beyond",2,0,"Первая ходка","Дождись сброса, вскрой ящик монтировкой и продай находку.",
                List.of("Взять работу у Бодяна","Дождаться груза и собрать добычу","Продать находку Бодяну"),"$15 • +7 реп. за продажу",phase==Phase.RETURN?2:phase==Phase.INTRO?0:1,port,phase==Phase.PORT_WAIT?WATCH:phase.port()?PORT:hill,4,0);
        if (phase.ordinal()<Phase.ROUTE.ordinal()) return true;
        Status parcel=phase==Phase.ROUTE?Status.OFFER:phase==Phase.PARCEL?Status.ACTIVE:Status.DONE;
        card(j,out,"missing",3,phase==Phase.PARCEL?2:0,"Новый рейс","Доставь посылку Спектру и спроси про поставки для Холма.",
                List.of("Получить посылку у Бодяна","Передать посылку Спектру"),"$10 • жетон тренера • 3 энергетика",phase==Phase.ROUTE?0:1,parcel,phase==Phase.ROUTE?hill:market,4,0);
        if (phase.ordinal()<Phase.TRAIN.ordinal()) return true;
        card(j,out,TRAIN_ID,4,2,"Тренировка","Выбери доступный приём у Эдика. Используй жетон от Спектра.",List.of("Найти Эдика и изучить один новый приём"),"Новый навык паркура",0,phase==Phase.TRAIN?Status.ACTIVE:Status.DONE,station(EDIK),4,0);
        if (phase.ordinal()<Phase.RADIO.ordinal()) return true;
        card(j,out,RADIO_ID,5,2,"Груз Спектра","Прими вызов по рации. Найди и вскрой личный ящик монтировкой.",List.of("Принять вызов Спектра","Вскрыть ящик и забрать Jack Daniels"),"Jack Daniels",phase==Phase.RADIO?0:1,phase.ordinal()<Phase.CHOICE.ordinal()?Status.ACTIVE:Status.DONE,WHISKEY,phase==Phase.RADIO?0:3,0);
        if (phase.ordinal()<Phase.CHOICE.ordinal()) return true;
        boolean done=phase==Phase.DONE;
        card(j,out,"ties",6,0,"Цена выживания",done?"Выбор сохранён. Вступительная история завершена.":"Передай бутылку одному из трёх торговцев. После выбора получишь $200 стартового капитала.",
                done?List.of(Side.valueOf(j.getString("supplySide")).title):List.of("Бодян • $32, еда • +22 / −3 / −2","Док • $28, медицина • −4 / +24 / −3","Спектр • $40, энергетик • −5 / −4 / +22"),
                done?Side.valueOf(j.getString("supplySide")).title:"Один окончательный выбор • +$200",0,done?Status.DONE:Status.ACTIVE,hill,4,0);
        return true;
    }
}
