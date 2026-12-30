package com.makar.utopia.shop;

import com.makar.utopia.shop.ContractBook.*;
import com.makar.utopia.shop.ContractNetwork.Card;
import com.makar.utopia.shop.ContractNetwork.Status;
import com.makar.utopia.survival.SupplyRules;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.Locale;

import static com.makar.utopia.shop.ContractBook.rotationAt;
import static com.makar.utopia.shop.ContractBook.rotationEnd;
import static com.makar.utopia.shop.Contracts.location;
import static com.makar.utopia.shop.Contracts.portJob;

/** Read-only projection. Neither a client card nor READY authorizes a payout. */
final class ContractCards {
    private ContractCards() {}

    private static String withItem(Job job,String reward) {
        if (job.reward() != null) {
            var item = ForgeRegistries.ITEMS.getValue(ResourceLocation.tryParse(job.reward()));
            if (item != null) reward += "   " + switch (job.reward()) {
                case "utopia:canned_salo" -> "Консервы";
                case "utopia:energy_drink" -> "Энергетик";
                case "utopia:master_key" -> "Ключ";
                default -> item.getDescription().getString();
            } + " ×" + job.amount();
        }
        return reward;
    }

    // Only public summary text, never objective text, world positions or live inventory data.
    static Card locked(ServerPlayer p,Job job,int completed,int reputation,long now) {
        var requirement=QuestType.of(job.id())==QuestType.HARD?ContractOfferPolicy.HARD:ContractOfferPolicy.RARE;
        var lines=java.util.List.of("Контракты  "+completed+"/"+requirement.contracts(),
                "Репутация  "+reputation+"/"+requirement.reputation());
        String summary=switch (job.id()) {
            case "pressure" -> "Выясни, что происходит в заброшенной квартире, и доложи Бодяну.";
            case "signal_hill","signal_market" -> "Поймай сигнал антенной и доставь найденный груз заказчику.";
            case "cold_chain" -> "Найди термоконтейнер по сигналу и доставь его Доку.";
            case "haul" -> "Проверь партию ящиков за одну жизнь.";
            case "med_box" -> "Забери медикаменты и кейс из госпиталя. Верни ключ Доку.";
            case "express" -> "Выполни срочную доставку и успей вернуться к Доку.";
            case "valuable" -> "Разыщи пропавший медицинский кейс и верни его Доку.";
            case "tags" -> "Собери личные жетоны разных игроков.";
            case "restricted" -> "Проверь две поставки в опасных районах за одну жизнь.";
            case "case" -> "Верни заказчику потерянный кейс.";
            case "documents" -> "Забери документы и вернись за одну жизнь.";
            case "road","last" -> "Доставь груз по опасному маршруту.";
            case "special" -> "Доставь посылку и отметься на обратном пути.";
            case "night" -> "Проверь поставки во время ночной смены.";
            case "collector" -> "Собери коллекцию по нескольким отметкам.";
            default -> "Подробности появятся при выдаче задания.";
        };
        String reward="$"+job.dollars()+" • +"+job.reputation()+" реп.";
        if (!SupplyContracts.supports(job)) {
            if (ContractBook.fee(job.id())>0) reward+=" • вход $"+ContractBook.fee(job.id());
            reward=withItem(job,reward);
            var bonus=ContractSettlement.foodBonus(p,job,now);
            if (bonus!=null) reward+=" • "+bonus.title;
        }
        if (reward.length()>160) reward=reward.substring(0,159)+"…";
        String title=job.id().equals("med_box")?"Медицинский груз":job.title();
        return new Card(job.id(),ContractBook.TRADERS.indexOf(job.trader()),title,summary,0,Status.LOCKED,
                0,lines,reward,0,false,0,0,0);
    }

    static Card card(ServerPlayer p, CompoundTag journal, Job job, boolean done, boolean running, long now) {
        if (job.id().equals(ContractBook.AMBULANCE)) return AmbulanceQuest.card(p,journal,job,done);
        var run = running ? journal.getCompound("active").getCompound(job.id()) : new CompoundTag();
        if (SupplyContracts.supports(job) && (!running || SupplyContracts.active(run)))
            return SupplyContracts.card(p,journal,job,done,running,now);
        job=running?HillContracts.effective(job,run):HillContracts.definition(job);
        int index = done ? job.steps().size() : run.getInt("step");
        var current = running?ContractSettlement.objective(job,run,index):job.step(index);
        int count = current != null && current.delivery() ? ContractItems.delivery(p,current,null,run) : run.getInt("count");
        boolean ready = running && (current == null || current.delivery() && count >= current.count())
                && ContractItems.consumeCargo(p,run,null) && (!run.hasUUID(PortStore.KEY) || PortStore.card(p,run)>=0);
        if (ready && HillContracts.reworked(run)) ready=HillContracts.ready(job,run);
        boolean pharmacy=job.id().equals("pharmacy");
        if (ready && pharmacy && run.hasUUID(DocRules.KEY)) ready=DocJobs.handIn(p,run,null);
        var stocks=running && job.id().equals("stocks") ? StockBatch.state(p.serverLevel(),run) : null;
        if (stocks==StockBatch.State.INTERRUPTED) ready=true;
        if (stocks==StockBatch.State.VERIFYING) ready=false;
        var status = done ? Status.DONE : ready ? Status.READY : running ? Status.ACTIVE : Status.OFFER;
        var lines = new ArrayList<String>();
        for (Step step : job.steps()) {
            String suffix = step.count() > 1 ? " ×" + step.count() : "";
            if (current == step && running && (step.delivery() || step.count()>1))
                suffix = "  " + count + "/" + step.count();
            lines.add((step.kind()==Kind.VISIT?"Shift + ПКМ пустой рукой • ":"")+step.text()+suffix);
        }
        Point pin = null;
        if (ready) pin = location(job.trader());
        else if (current != null) pin = switch (current.kind()) {
            case VISIT -> Contracts.book.points().get(current.target());
            case TALK, HAND -> location(current.target());
            case OPEN, ZONE -> Contracts.book.points().get(current.target().toLowerCase(Locale.ROOT));
            case FIELD -> Contracts.book.points().get(job.id());
            case BUY -> location("MEDICAL");
            case NIGHT -> location("PIER");
            default -> null;
        };
        if (running && !ready && HillContracts.reworked(run)) pin=HillContracts.pin(job,run);
        if (portJob(job)) pin=null;
        String reward = "$" + job.dollars() + "   +" + job.reputation() + " реп.";
        if (ContractBook.FIELD.contains(job.id())) {
            if (running && !ready) pin=FieldWork.pin(job,run,lines);
            if (!running && !done && ContractBook.fee(job.id())>0) reward+=" • вход $"+ContractBook.fee(job.id());
            if (done && journal.getBoolean("kept_"+job.id())) reward="Вскрыт • без выплаты";
        }
        reward=withItem(job,reward);
        var bonus=ContractSettlement.foodBonus(p,job,now);
        if (bonus!=null && !(done && journal.getBoolean("kept_"+job.id()))) reward+=" • "+bonus.title;
        if (running && DocRules.courier(job.id())) {
            if (!run.hasUUID(DocRules.KEY)) {
                lines.set(0,"Прежний заказ • принеси найденные медикаменты без встречи с курьером");
            } else if (index==0) pin=DocJobs.pin(run,lines);
            else if (!ready) lines.set(0,"Верни недостающий товар из посылки");
        }
        if (pharmacy) {
            reward=done?journal.getString("pharmacyOutcome"):"$10–50 • +4–20 реп.";
            if (running && index==1 && !run.hasUUID(DocRules.KEY)) {
                lines.set(0,"Прежний заказ • найденная марля "+count+"/3");
                reward="$25 • +10 реп.";
            } else if (!done) {
                if (!ready) pin=new Point(-159,-325,46);
                if (running && index==1) {
                    var earned=DocJobs.result(run);
                    reward="$"+earned.dollars()+" • +"+earned.reputation()+" реп.";
                    lines.set(0,"Ящиков собрано: "+count+(ready?" • продолжить поиск или сдать Доку":" • верни недостающие лекарства"));
                }
            }
        }
        if (job.id().equals("stocks")) {
            if (done && journal.contains("stocksOutcome")) reward=journal.getString("stocksOutcome");
            else if (!done && !(ready && !run.contains("batch"))) reward="До $50 и +20 реп. • возможен штраф";
            if (stocks==StockBatch.State.VERIFYING) lines.set(0,"Проверяем партию в Порту");
            else if (running && run.contains("batch")) {
                int total=run.getLongArray("batch").length;
                int seen=StockBatch.seen(run).cardinality();
                boolean interrupted=stocks==StockBatch.State.INTERRUPTED;
                var earned=seen>0?BodyanRules.report(seen,total):null;
                if (interrupted && (earned==null || earned.reputation()<0)) reward="Без выплаты и штрафа";
                else if (earned!=null) reward="$"+earned.dollars()+" • "+(earned.reputation()>0?"+":"")
                        +earned.reputation()+" реп."+(earned.gift()?" • "+SupplyRules.Bonus.BAR.title:"");
                lines.set(0,"Посчитано "+seen+"/"+total+(interrupted?" • часть партии недоступна, можно закрыть без штрафа"
                        :" • Shift + ПКМ пустой рукой"+(seen>0?" или сдать Бодяну":"")));
            }
            if (!ready && !done) pin=new Point(120,214,51);
        }
        if (job.id().equals("quiet")) {
            if (done && journal.contains("quietOutcome")) reward=journal.getString("quietOutcome");
            if (!ready && !done) pin=new Point(43,-322,33);
            if (ready) lines.set(0,BodyanJobs.objective(run));
        }
        if (job.oneLife()) reward += "   • одна жизнь";
        if (!running && !done) reward+="   • "+job.duration()+" мин";
        long end=done?0:running?run.getLong("until"):rotationEnd(rotationAt(now));
        if (job.id().equals(FieldWork.EVENT) && running && !ready)
            end=Math.min(end,run.getLong("event")*FieldWork.HOUR+FieldWork.WINDOW);
        if (reward.length() > 160) reward = reward.substring(0,159)+"…";
        String brief=job.brief();
        if (job.id().equals(Pressure.ID)) {
            if (!running && !done) lines.set(0,"");
            else if (running && !run.hasUUID(Pressure.KEY)) lines.set(0,"Принесите найденные энергетики  "+count+"/3");
            else if (running && !ready) {
                pin=new Point(175,-99,49);
                lines.set(0,"Прочитай записку и проверь четвёртый этаж");
            }
        }
        if (running && portJob(job) && current!=null) lines.set(0,current.text()+"  "+count+"/"+current.count());
        if (running && portJob(job) && !run.hasUUID(PortStore.KEY)) {
            // Pre-0.4.7 players never received a card and retain their original deadline.
            brief="Прежний заказ без аренды карты. Собери порох из городских ящиков и добычи NPC.";
            lines.set(0,"Принесите найденный порох  "+count+"/64");
        }
        if (running && HillContracts.reworked(run)) brief=HillContracts.brief(job,run);
        if (done && job.id().equals("snacks") && journal.getBoolean("kept_snacks") && journal.contains("hillSnacksOutcome"))
            reward=journal.getString("hillSnacksOutcome");
        return new Card(job.id(),ContractBook.TRADERS.indexOf(job.trader()),job.title(),brief,job.chapter(),status,
                index,lines,reward,end,job.id().equals(journal.getString("track")),
                pin == null ? 0 : pin.x(),pin == null ? 0 : pin.z(),pin == null ? 0 : pin.radius());
    }
}
