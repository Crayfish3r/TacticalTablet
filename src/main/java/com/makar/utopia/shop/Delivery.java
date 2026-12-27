package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.inventory.InventoryPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.*;

import static com.makar.utopia.shop.DeliveryRules.*;
import static com.makar.utopia.shop.ContractNetwork.*;
import static com.makar.utopia.shop.Shop.Station.*;

/** Only server-owned transitions may change a shipment. No transferable cargo token. */
final class Delivery {
    static final String KEY="delivery31";
    static final String UNTIL="deliveryUntil";
    private static final String BAND="moderndamage:israeli_bandage", CAN="utopia:canned_salo",
            ENERGY="utopia:energy_drink", KIT="moderndamage:nar_mfak_kit";
    private static final String FOUND="UtopiaPortFinder";
    private Delivery() {}

    static Stage stage(CompoundTag j) {
        return j.contains(KEY) ? Stage.valueOf(j.getString(KEY)) : Stage.INTRO;
    }

    static void move(CompoundTag j,Stage next) {
        var old=stage(j);
        j.putString(KEY,next.name());
        if (!next.timed()) j.remove(UNTIL);
        else if (!old.id().equals(next.id()) || !old.timed() || !j.contains(UNTIL))
            j.putLong(UNTIL,System.currentTimeMillis()+next.minutes()*ContractBook.MINUTE);
        if (next.offer() || next==Stage.END) {
            if (IDS.contains(j.getString("track")) || j.getString("track").equals("personal_cache")) j.remove("track");
        } else j.putString("track",next.id());
    }

    static boolean expired(CompoundTag j,long now) {
        return !StoryRework.active(j) && stage(j).timed() && ContractBook.deadlinePassed(j.getLong(UNTIL),now);
    }

    static void restart(CompoundTag j) {
        var current=stage(j);
        if (current==Stage.RETURN) j.putBoolean("trainingFound",true);
        move(j,current.restart());
    }

    static boolean migrate(ServerPlayer p) {
        var old=PlayerWallet.journal(p);
        if (old.contains(KEY)) return StoryRework.migrate(p,old);
        var j=old.copy();
        int completed=0,active=0,step=0;
        var runs=j.getCompound("active");
        for (int i=0;i<IDS.size();i++) {
            String id=IDS.get(i);
            if (j.contains("done_"+id)) completed=i+1;
            if (runs.contains(id)) {
                active=i+1;
                step=runs.getCompound(id).getInt("step");
                runs.remove(id);
            }
        }
        if (!old.isEmpty()) j.put("beforeDelivery31",old.copy());
        Stage start=DeliveryRules.migrate(completed,active,step);
        move(j,start);
        StoryRework.mark(j);
        return PlayerWallet.initialize(p) && PlayerWallet.commit(p,Map.of(),PlayerWallet.balance(p),j);
    }

    static String side(ServerPlayer p) { return PlayerWallet.journal(p).getString("supplySide"); }

    private static void rep(CompoundTag j,Shop.Station station,int amount) {
        TransactionService.reputation(j,station.name(),amount);
    }

    static void reward(CompoundTag j,String item,int count) {
        var pending=j.getCompound("deliveryPending");
        pending.putInt(item,pending.getInt(item)+count);
        j.put("deliveryPending",pending);
    }

    private static boolean grant(ServerPlayer p,CompoundTag j,int dollars,String message) {
        return grant(p,j,dollars,message,new InventoryPlan(p.getInventory()));
    }

    static boolean grant(ServerPlayer p,CompoundTag j,int dollars,String message,InventoryPlan plan) {
        var pending=j.getCompound("deliveryPending");
        long cents=dollars*100L;
        for (var id : List.copyOf(pending.getAllKeys())) {
            int amount=pending.getInt(id);
            var reward=TransactionService.reward(plan,id,amount);
            if (reward==TransactionService.Reward.MISSING_ITEM) {
                if (!id.equals(BAND) && !id.equals(KIT)) continue;
                cents+=(id.equals(BAND)?100L:800L)*amount;
                message="Нет предметов MDC • вместо них зачислена стоимость";
            } else if (reward!=TransactionService.Reward.PLANNED) continue;
            pending.remove(id);
        }
        if (!pending.isEmpty()) message+=" • Остаток у торговцев";
        if (PlayerWallet.balance(p)>Long.MAX_VALUE-cents) {
            p.displayClientMessage(Component.literal("Достигнут предел баланса"),true);
            return false;
        }
        return Contracts.save(p,j,plan,PlayerWallet.balance(p)+cents,message);
    }

    record Option(String id,String label) {}
    record Scene(String text,List<Option> options) {}
    private static Option line(String id,String label) { return new Option(id,label); }
    private static Scene say(String text,Option... options) { return new Scene(text,List.of(options)); }

    static Scene scene(CompoundTag j,Shop.Station t) {
        var reworked=StoryRework.scene(j,t);
        if (reworked!=null) return reworked;
        var s=stage(j);
        if (s==Stage.RECOVER && t==MARKET)
            return say("На этот раз постарайся довезти партию вовремя.",line("recover_run","[Взять] Попробую ещё раз."));
        if (s==Stage.CACHE_OFFER && t==HILL)
            return say("Могу снова открыть тебе доступ к запасу.",line("cache_retry","[Взять] Заберу припасы."));
        if (s==Stage.CARRY) {
            var side=Side.valueOf(t.name());
            String pitch=switch(t) {
                case HILL -> "Я внёс аванс. Еду выставлю на полки, лекарства Вите отдам по себестоимости. Мне ещё сына искать, а это тоже денег стоит.";
                case MEDICAL -> "Если лекарства выставят на продажу, половине моих пациентов они не достанутся. Долг за партию возьму на себя.";
                case MARKET -> "Я оплачу дорогу, товар уйдёт на рынок. Тогда есть шанс, что на следующей неделе сюда опять пойдёт машина.";
                case EDIK -> throw new IllegalArgumentException("Edik has a separate training dialogue");
            };
            return say(pitch+"\n"+side.terms()+". Решение окончательное.",
                    line("give_"+t.name(),switch(t) {
                        case HILL -> "[Передать] Груз твой. Ты внёс аванс.";
                        case MEDICAL -> "[Передать] Оставлю припасы в медпункте.";
                        case MARKET -> "[Передать] Забирай. Рассчитываемся.";
                        case EDIK -> throw new IllegalArgumentException("Edik does not receive shipments");
                    }));
        }
        if (t==HILL) {
            if (s==Stage.INTRO) {
                if (j.getString("origin").isEmpty())
                    return say("Новенький? Я Бодян. Здесь без работы долго не протянешь. Чего ищешь?\nПричину приезда запомнят.",
                        line("work","Работу. Есть что предложить?"),line("family","Родных ищу."),line("road","Просто хочу выжить."));
                String reply=switch(j.getString("origin")) {
                    case "family" -> "Сам ищу. Пока ищешь, надо на что-то жить.";
                    case "work" -> "Есть дело в Порту.";
                    default -> "Уже неплохой план.";
                };
                return say(reply+" На складах пригодится монтировка. Есть своя — вторую не бери. Дам фонарик с батарейкой, если они есть в сборке. За стеной Док, я оплатил тебе два бандажа.",
                        line("start","[Взять] Загляну к Доку. Покажи товар."));
            }
            if (s==Stage.DOC) return say("Док за стеной. Забери у него два бандажа, потом поговорим о Порте.");
            if (s==Stage.OFFER) return say("Витя не напугал? Открой карту. В Порту ищи промышленные ящики. Для вскрытия нужна монтировка.",
                    line("port","[Взять] Схожу за припасами."));
            if (s==Stage.PORT) return say("В Порту открой промышленный ящик монтировкой. Места в рюкзаке хватит?");
            if (s==Stage.RETURN) return say("Вернулся. За ходку $15. Продай мне вещь с меткой «Порт» — получишь ещё выручку и +7 репутации. Потерял? Подойдёт находка из следующего промышленного ящика в Порту.",
                    line("sell","[Продать] Покажи, что купишь."),line("keep","[Оставить] Обойдёмся без продажи."));
            if (s==Stage.ROUTE) return say("Внёс аванс за еду и лекарства. Спектр говорит, машина застряла у «Тишины». Сходишь на рынок? Ты пока никому ничего не должен.",
                    line("direct","[Взять] Узнаю, как вернуть груз."),line("prepare","[Взять] Сначала уточню, что нужно Доку."));
            if (s==Stage.MARKET) return say("Спектр на Чёрном рынке. Вытащишь партию — привози мне, я за неё заплатил.");
        }
        if (t==MEDICAL) {
            if (s==Stage.INTRO) return say("Я Витя, здесь зовут Доком. За работой зайди к Бодяну за стену. Медикаменты могу продать и сейчас.");
            if (s==Stage.DOC) return say("Бодян прислал? Руки покажи. Целые? Тогда не будем тратить бинты зря. При кровотечении бери израильский бандаж и удерживай ПКМ. Перед вылазкой проверь лекарства: читай описания, подбирай средство под травму.",
                    line("pair","[Получить] Бодян оплатил пару бандажей."),line("ask_med","[Получить] Часто раненых приносят?"));
            if (canPrepare(j)) return say("Там лекарства. Десять лет назад сестра Богдана отдала нашу поставку за проход для семей. У меня осталось девятнадцать пациентов. Возьми ещё один бандаж.",
                    line("help","[Получить] Найду партию — решу на месте."));
        }
        if (t==MARKET && s==Stage.MARKET) {
            var take=line("locate","[Взять груз] Где искать?");
            String hint="Партия в «Тишине». Я оплатил дорогу. Уйду в минус — следующей машины может не быть. Платим я, Бодян или Док. Не доверяешь никому — есть общий запас у Холма, там денег не дадут.";
            if (j.getBoolean("askedMarket")) return say(hint,take);
            return say(hint+" Мы уже однажды спорили из-за больничного груза.",take,line("past","Давно вы не ладите?"));
        }
        if (s==Stage.PICKUP) return say("Забери партию у бочек в «Тишине». Посмотри метку в планшете. Решай сам, кому везти.");
        return say(j.getInt("rep_"+t.name())>=100 ? "Своим всегда рад. Что сегодня нужно?" :
                switch(t) { case HILL -> "Товар на полках. За работой загляни в контракты.";
                    case MEDICAL -> "Как самочувствие? Припасы на столе.";
                    case MARKET -> "Я Спектр. Покупаешь или продаёшь?";
                    case EDIK -> throw new IllegalArgumentException("Edik has a separate training dialogue"); });
    }

    private static boolean canPrepare(CompoundTag j) {
        return stage(j)==Stage.MARKET && j.getBoolean("prepare") && !j.getBoolean("help");
    }

    static String reaction(ServerPlayer p,Shop.Station t) {
        var j=PlayerWallet.journal(p).copy();
        String flag="reacted31_"+t.name();
        if (side(p).isEmpty() || j.getBoolean(flag)) return "";
        j.putBoolean(flag,true);
        return PlayerWallet.commit(p,Map.of(),PlayerWallet.balance(p),j)
                ? (StoryRework.enabled(j)?StoryRework.reaction(t,Side.valueOf(side(p))):Side.valueOf(side(p)).replies.get(ContractBook.TRADERS.indexOf(t.name()))) : "";
    }

    static Scene options(CompoundTag j,Shop.Station t) {
        var base=scene(j,t);
        var list=new ArrayList<>(base.options());
        if (!j.getCompound("deliveryPending").isEmpty()) list.add(line("collect","[Забрать] Отложенные припасы"));
        var s=stage(j);
        if (!StoryRework.active(j) && s.timed() && s.owner().equals(t.name())) list.add(line("cancel_training","[Отказ] Прервать поручение (−2 реп.)"));
        return new Scene(base.text(),List.copyOf(list));
    }

    static Scene options(ServerPlayer p,CompoundTag j,Shop.Station t) {
        return StoryRework.recoveryOptions(p,j,t,options(j,t));
    }

    static boolean choose(ServerPlayer p,Shop.Station t,String action) {
        var j=PlayerWallet.journal(p).copy();
        if (!j.contains(KEY) || options(p,j,t).options().stream().noneMatch(o->o.id().equals(action))) return false;
        if (expired(j,System.currentTimeMillis())) return false;
        if (action.startsWith("story_")) return StoryRework.choose(p,j,t,action);
        if (action.equals("cancel_training")) {
            restart(j);
            return Contracts.save(p,j,new InventoryPlan(p.getInventory()),PlayerWallet.balance(p),
                    "Поручение отменено"+Contracts.penalty(j,t,Contracts.CANCEL_REPUTATION));
        }
        if (action.startsWith("give_")) return finish(p,Side.valueOf(t.name()));
        if (action.equals("collect")) return grant(p,j,0,"Выдача припасов");
        int cash=0;
        String note="";
        boolean learnedMedical=false;
        var plan=new InventoryPlan(p.getInventory());
        boolean first=!j.getBoolean("reply31_"+action);
        j.putBoolean("reply31_"+action,true);
        switch(action) {
            case "work","family","road" -> j.putString("origin",action);
            case "start" -> {
                if (!StoryRework.giftLight(p,plan)) return false;
                move(j,Stage.DOC);
                note="Новенький • Бандажи у Дока за стеной";
            }
            case "pair","ask_med" -> {
                reward(j,BAND,2);
                rep(j,HILL,5); rep(j,MEDICAL,5);
                move(j,Stage.OFFER);
                learnedMedical=TutorialService.available(p) && TutorialService.observeServer(j,com.makar.utopia.tutorial.TutorialRules.Step.DOC);
                note="Док • Бандаж от кровотечения — удерживай ПКМ. За работой к Бодяну";
            }
            case "port" -> {
                boolean found=j.getBoolean("trainingFound");
                move(j,found?Stage.RETURN:Stage.PORT);
                note=found?"Первая ходка • Вернись к Бодяну":"Первая ходка • Открой карту, найди ящик в Порту";
            }
            case "keep" -> {
                move(j,Stage.ROUTE);
                cash=RUN_PAY;
                note="Бодян • За ходку $"+cash+". Есть ещё дело";
            }
            case "direct","prepare" -> {
                j.putBoolean("prepare",action.equals("prepare"));
                move(j,Stage.MARKET);
                note="Новый рейс • Найди Спектра на Чёрном рынке";
            }
            case "help" -> {
                j.putBoolean("help",true); reward(j,BAND,1); rep(j,MEDICAL,4);
                note="Док • +4 реп. • Теперь к Спектру";
            }
            case "past" -> j.putBoolean("askedMarket",true);
            case "locate" -> {
                if (first && !j.getBoolean("prepare")) rep(j,HILL,4);
                move(j,Stage.PICKUP);
                note="Партия в «Тишине» • ПКМ по отмеченной бочке";
            }
            case "recover_run" -> move(j,Stage.CARRY);
            case "cache_retry" -> move(j,Stage.CACHE);
            default -> { return false; }
        }
        boolean granted=grant(p,j,cash,note,plan);
        if (granted && learnedMedical) TutorialService.sync(p);
        return granted;
    }

    private static boolean finish(ServerPlayer p,Side side) {
        var j=PlayerWallet.journal(p).copy();
        if (stage(j)!=Stage.CARRY || j.contains("supplySide") || expired(j,System.currentTimeMillis())) return false;
        j.putString("supplySide",side.name());
        for (int i=0;i<3;i++) rep(j,Shop.Station.valueOf(ContractBook.TRADERS.get(i)),side.rep.get(i));
        move(j,side==Side.FREE ? Stage.CACHE : Stage.END);
        switch(side) {
            case HILL -> { reward(j,CAN,2); reward(j,ENERGY,1); }
            case MEDICAL -> { reward(j,BAND,4); reward(j,KIT,1); }
            case MARKET -> reward(j,ENERGY,1);
            case FREE -> { }
        }
        NewPlayerExperience.markCompletion(j);
        return grant(p,j,side.cash,side.title+" • "+side.terms());
    }

    static boolean portSale(ServerPlayer p,ItemStack sold) {
        if (StoryRework.enabled(PlayerWallet.journal(p))) return StoryRework.portSale(p,sold);
        var tag=sold.getTag();
        return tag!=null && tag.hasUUID(FOUND) && p.getUUID().equals(tag.getUUID(FOUND))
                && stage(PlayerWallet.journal(p))==Stage.RETURN
                && !expired(PlayerWallet.journal(p),System.currentTimeMillis());
    }

    static boolean sale(ServerPlayer p,Shop.Station station,int slot,ItemStack sold,ItemStack rest,long balance) {
        return sale(p,station,slot,sold,rest,balance,-1);
    }
    static boolean sale(ServerPlayer p,Shop.Station station,int slot,ItemStack sold,ItemStack rest,long balance,int expectedStock) {
        if (Market.tag(ShopCatalog.match(station,sold)))
            return Market.commitRedemption(p,Map.of(slot,rest),balance,"trophy").ok();
        var trade=new Market.Change(station,ShopCatalog.match(station,sold),sold.getCount()-rest.getCount(),expectedStock,sold,null,
                balance-PlayerWallet.balance(p));
        if (station!=HILL || !portSale(p,sold))
            return TransactionService.commit(p,Map.of(slot,rest),balance,null,trade).ok();
        var j=PlayerWallet.journal(p).copy();
        if (balance>Long.MAX_VALUE-RUN_PAY*100L) return false;
        applyPortSale(j);
        var plan=new InventoryPlan(p.getInventory());
        plan.set(slot,rest);
        if (!TransactionService.commit(p,plan.changes(),balance+RUN_PAY*100L,j,trade).ok()) return false;
        notifyPortSale(p);
        return true;
    }

    static long applyPortSale(CompoundTag j) {
        rep(j,HILL,7);
        j.putBoolean("sold31",true);
        move(j,Stage.ROUTE);
        StoryRework.afterSale(j);
        return Math.multiplyExact((long)RUN_PAY,100L);
    }

    static void notifyPortSale(ServerPlayer p) {
        if (p.containerMenu instanceof ShopMenu menu) {
            menu.resumeTalk();
            menu.refreshConversation();
        }
        Contracts.sync(p,"Бодян • +$15 и +7 реп. Есть ещё дело.");
    }

    static boolean finding(ServerPlayer p,ItemStack loot) {
        var j=PlayerWallet.journal(p).copy();
        if (StoryRework.enabled(j)) return false;
        if ((stage(j)!=Stage.PORT && stage(j)!=Stage.RETURN) || expired(j,System.currentTimeMillis())) return false;
        var item=loot.copyWithCount(1);
        item.getOrCreateTag().putUUID(FOUND,p.getUUID());
        if (item.is(Items.GUNPOWDER) || item.is(Utopia.CROWBAR.get())) Contracts.markFound(item);
        var plan=new InventoryPlan(p.getInventory());
        if (!plan.add(item)) {
            p.displayClientMessage(Component.literal("Освободи слот для первой находки"),true);
            return false;
        }
        j.putBoolean("trainingFound",true);
        move(j,Stage.RETURN);
        return Contracts.save(p,j,plan,PlayerWallet.balance(p),"Находка в рюкзаке • Продай её Бодяну или оставь себе");
    }

    private static String target(Stage s) {
        return switch(s) {
            case PORT -> "training";
            case PICKUP -> "shipment";
            case CARRY -> "reserve";
            case CACHE -> "personal";
            default -> "";
        };
    }

    static void highlight(ServerPlayer p,CompoundTag j) {
        if (StoryRework.active(j)) return;
        var s=stage(j);
        if (!s.id().equals(j.getString("track"))) return;
        String key=target(s);
        if (key.isEmpty()) return;
        var at=site(key);
        var pos=new BlockPos(at.x,at.y,at.z);
        if (!pos.closerToCenterThan(p.position(),14) || !p.serverLevel().hasChunkAt(pos)) return;
        if (!container(p,pos)) {
            if (p.tickCount%120==0) p.displayClientMessage(Component.literal("На метке нет контейнера • проверьте delivery.json / "+key),true);
            return;
        }
        p.serverLevel().sendParticles(p,net.minecraft.core.particles.ParticleTypes.HAPPY_VILLAGER,false,
                at.x+0.5,at.y+1.12,at.z+0.5,5,0.22,0.12,0.22,0.01);
    }

    private static boolean container(ServerPlayer p,BlockPos pos) {
        var block=p.serverLevel().getBlockState(pos);
        return block.is(Blocks.CHEST) || block.is(Blocks.BARREL) || block.is(Utopia.INDUSTRIAL_CRATE.get());
    }

    static boolean point(ServerPlayer p,BlockPos pos,boolean shift) {
        var j=PlayerWallet.journal(p);
        if (!j.contains(KEY) || expired(j,System.currentTimeMillis()) || StoryRework.active(j)) return false;
        Stage s=stage(j);
        String key=target(s);
        if (key.isEmpty()) return false;
        var site=site(key);
        if (site.x()!=pos.getX() || site.z()!=pos.getZ() || site.y()!=pos.getY()
                || p.distanceToSqr(pos.getX()+0.5,pos.getY()+0.5,pos.getZ()+0.5)>25) return false;
        if (!container(p,pos)) return false;
        j=j.copy();
        switch(s) {
            case PORT -> { return false; } // No chest fallback: use the crowbar on a crate.
            case PICKUP -> {
                move(j,Stage.CARRY);
                grant(p,j,0,"Еда и лекарства получены • Выбери один из четырёх маршрутов");
            }
            case CARRY -> {
                if (!Contracts.confirmReserve(p,shift)) {
                    p.sendSystemMessage(Component.literal("Общий запас • Кто заберёт припасы, неизвестно. "+Side.FREE.terms()+
                            ". Для окончательной передачи нажми ПКМ без Shift, затем Shift + ПКМ в течение 15 секунд."));
                } else finish(p,Side.FREE);
            }
            case CACHE -> {
                boolean tool=java.util.stream.IntStream.range(0,p.getInventory().getContainerSize()).anyMatch(i -> p.getInventory().getItem(i).is(Utopia.CROWBAR.get()));
                reward(j,tool?"utopia:energy_drink":"utopia:crowbar",1);
                reward(j,BAND,2); reward(j,"utopia:irp",1); reward(j,CAN,2);
                move(j,Stage.END);
                grant(p,j,0,"Личный тайник • Припасы получены");
            }
            default -> { return false; }
        }
        return true;
    }

    record Site(int x,int y,int z) {
        String coords() { return x+" "+y+" "+z; }
        ContractBook.Point pin() { return new ContractBook.Point(x,z,3); }
    }

    static Site site(String name) { return Contracts.sites.get(name); }

    private static ContractBook.Point pin(Shop.Station t) {
        var pos=t.position();
        return new ContractBook.Point(pos.getX(),pos.getZ(),4);
    }

    static boolean trackable(CompoundTag j,String id) {
        if (StoryRework.active(j)) return StoryRework.trackable(j,id);
        var s=stage(j);
        return !s.offer() && s!=Stage.END && s.id().equals(id);
    }

    static void cards(CompoundTag j,List<Card> out) {
        if (StoryRework.cards(j,out)) return;
        Stage s=stage(j);
        boolean finished=j.contains("supplySide");
        String chosen=finished?Side.valueOf(j.getString("supplySide")).title:"";
        var titles=List.of("Новенький","Первая ходка","Новый рейс","Цена выживания");
        for (int c=1;c<=s.chapter();c++) {
            boolean done=c<s.chapter() || finished;
            var id=IDS.get(c-1);
            int trader=0;
            var target=pin(HILL);
            String reward,info;
            List<String> lines;
            switch(c) {
                case 1 -> {
                    reward="2 бандажа • +5 Бодяну и Доку";
                    info="Монтировка у Бодяна за $5. Своя подходит. Бандажи оплачены.";
                    lines=List.of("Поговорить с Бодяном","Забрать бандажи у Дока за стеной");
                    if (s==Stage.DOC) { trader=1; target=pin(MEDICAL); }
                }
                case 2 -> {
                    reward="$15 • +7 за продажу находки";
                    info="Монтировка + ПКМ по промышленному ящику.";
                    lines=List.of("Взять работу у Бодяна","Открыть ящик в Порту","Продать находку Бодяну или оставить себе");
                    if (s==Stage.PORT) target=site("training").pin();
                }
                case 3 -> {
                    reward="Расчёт при доставке";
                    info=canPrepare(j)?"До встречи со Спектром можно взять у Дока бандаж и +4 реп.":
                            "Спектр оплатил перевозку. Бодян внёс аванс. Док ждёт лекарства.";
                    lines=List.of("Узнать о поставке у Бодяна","Договориться со Спектром","ПКМ по бочке "+site("shipment").coords());
                    if (s==Stage.MARKET) { trader=2; target=pin(MARKET); }
                    if (s==Stage.PICKUP) target=site("shipment").pin();
                }
                default -> {
                    reward=finished?chosen:"Еда и лекарства • один получатель";
                    target=site("reserve").pin();
                    info=finished?"Выбор сохранён. Личная поставка завершена.":"Выбери один путь. Изменения репутации в порядке Бодян / Док / Спектр. Минимум 0. Для общего запаса осмотри сундук.";
                    lines=finished ? List.of(Side.valueOf(j.getString("supplySide")).terms()) :
                        List.of("Передать партию лично",
                                "Бодян 60 22 • $32, еда • +22 / −3 / −2",
                                "Док 53 21 • $28, медицина • −4 / +24 / −3",
                                "Спектр −304 −223 • $40, энергетик • −5 / −4 / +22",
                                "Запас "+site("reserve").coords()+" • $0, тайник • −2 / +4 / −3");
                    if (s==Stage.RECOVER) {
                        trader=2;
                        target=pin(MARKET);
                        info="Спектр может выдать партию заново.";
                    }
                }
            }
            if (done && j.contains("done_"+id) && c<3) {
                info="Пройдено в прежней версии. Выплаты сохранены.";
                reward="Архив";
                lines=List.of("Глава пройдена");
            }
            int index=done?lines.size():switch(s) {
                case DOC,PORT,MARKET -> 1;
                case RETURN,PICKUP -> 2;
                default -> 0;
            };
            long until=!done && s.timed()?j.getLong(UNTIL):0;
            if (!done && s.offer()) reward+=" • "+s.minutes()+" мин";
            out.add(new Card(id,trader,titles.get(c-1),info,c,done?Status.DONE:s.offer()?Status.OFFER:Status.ACTIVE,index,lines,reward,until,
                    !done && id.equals(j.getString("track")),target.x(),target.z(),target.radius()));
        }
        if (s==Stage.CACHE || s==Stage.CACHE_OFFER) {
            var pos=s.offer()?pin(HILL):site("personal").pin();
            out.add(new Card(s.id(),0,"Личный тайник","Забери припасы один раз. Если уже есть монтировка, получишь энергетик.",4,
                    s.offer()?Status.OFFER:Status.ACTIVE,0,List.of(s.offer()?"Поговорить с Бодяном":"ПКМ по сундуку "+site("personal").coords()),
                    "ИРП, еда, бандажи и инструмент"+(s.offer()?" • "+s.minutes()+" мин":""),j.getLong(UNTIL),
                    s.id().equals(j.getString("track")),pos.x(),pos.z(),pos.radius()));
        }
    }
}
