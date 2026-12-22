package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.inventory.InventoryPlan;
import com.makar.utopia.shop.ContractBook.*;
import com.makar.utopia.survival.Supplies;
import com.makar.utopia.survival.SupplyRules;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;

import static com.makar.utopia.shop.ContractBook.rotationAt;
import static com.makar.utopia.shop.Contracts.error;
import static com.makar.utopia.shop.Contracts.portJob;

/** Validate objectives against the live player, then stage all rewards in one plan. */
final class ContractSettlement {
    private ContractSettlement() {}

    static SupplyRules.Bonus foodBonus(ServerPlayer p,Job job,long now) {
        return SupplyRules.quest(p.getUUID(),job.id(),job.story()?0:rotationAt(now));
    }

    static Step objective(Job job,CompoundTag run,int index) {
        if (index==0 && portJob(job)) {
            var port=Market.port();
            if (!run.hasUUID(PortStore.KEY) || port!=null && !port.bulk() && port.id().equals(run.getUUID(PortStore.KEY)))
                return new Step(Kind.ITEM,"minecraft:gunpowder",64,"Принесите найденный порох",null);
        }
        if (index==0 && job.id().equals(Pressure.ID) && !run.hasUUID(Pressure.KEY))
            return new Step(Kind.ITEM,"utopia:energy_drink",3,"Принесите найденные энергетики",null);
        // Orders accepted before 0.5.2 keep the previous delivery requirements.
        if (!run.hasUUID(DocRules.KEY) && DocRules.courier(job.id()) && index==0) return job.step(1);
        if (!run.hasUUID(DocRules.KEY) && job.id().equals("pharmacy") && index==1)
            return new Step(Kind.ITEM,"moderndamage:sterile_gauze",3,"Принеси найденную марлю",null);
        return job.step(index);
    }

    static void claim(ServerPlayer p, CompoundTag journal, Job job, CompoundTag run,
                              InventoryPlan plan, long now) {
        if (Contracts.expired(job,run,now)) return;
        if (SupplyContracts.claim(p,journal,job,run,plan,now)) return;
        job=HillContracts.effective(job,run);
        if (!job.id().equals(FieldWork.EVENT) && Contracts.completed(journal,job,rotationAt(now))) return;
        BodyanRules.Report report=null;
        if (job.id().equals("stocks") && !StockBatch.legacyDone(run)) {
            var state=StockBatch.state(p.serverLevel(),run);
            if (state==StockBatch.State.VERIFYING) { error(p,"Партия ещё проверяется"); return; }
            int counted=StockBatch.seen(run).cardinality();
            int total=run.getLongArray("batch").length;
            if (counted>0) report=BodyanRules.report(counted,total);
            if (state==StockBatch.State.INTERRUPTED && (report==null || report.reputation()<0)) {
                closeStocks(p,journal,now);
                return;
            }
            if (report==null) { error(p,"Сначала посчитайте хотя бы один ящик"); return; }
        }
        var step = objective(job,run,run.getInt("step"));
        Pressure.takeNote(p,run,plan);
        if (HillContracts.reworked(run) && !HillContracts.ready(job,run)) {
            error(p,"Выполните все цели и принесите предметы"); return;
        }
        if (HillContracts.reworked(run) && job.id().equals("first") && !run.getBoolean(HillContracts.REPORT)) {
            if (p.containerMenu instanceof ShopMenu menu && run.hasUUID(ContractAttempt.KEY))
                menu.hillReport(p,run.getUUID(ContractAttempt.KEY));
            return;
        }
        if (step != null && (!step.delivery() || ContractItems.delivery(p,step,plan,run) < step.count())) {
            error(p,"Выполните все цели и принесите предметы");
            return;
        }
        boolean pharmacy=job.id().equals("pharmacy") && run.hasUUID(DocRules.KEY);
        if (pharmacy && !DocJobs.handIn(p,run,plan)) {
            error(p,"Принесите все медикаменты из обысканных ящиков");
            return;
        }
        if (run.hasUUID(PortStore.KEY)) {
            if (PortStore.card(p,run)<0) { error(p,"Верните карту Порта"); return; }
            PortStore.returned(p,journal,plan,false);
        }
        if (!ContractItems.consumeCargo(p,run,plan)) { error(p,"Вернитесь за потерянным грузом"); return; }
        if (job.reward() != null) {
            var reward=TransactionService.reward(plan,job.reward(),job.amount());
            if (reward!=TransactionService.Reward.PLANNED) {
                error(p,reward==TransactionService.Reward.NO_SPACE?"Нет места для награды":"Предмет награды недоступен");
                return;
            }
        }
        if (!PlayerWallet.initialize(p)) { error(p,"Не удалось открыть кошелёк"); return; }
        var medicines=pharmacy?DocJobs.result(run):null;
        boolean oldPharmacy=job.id().equals("pharmacy") && !pharmacy;
        int dollars=job.dollars(), reputation=job.reputation();
        if (report!=null) { dollars=report.dollars(); reputation=report.reputation(); }
        if (medicines!=null) { dollars=medicines.dollars(); reputation=medicines.reputation(); }
        if (oldPharmacy) { dollars=25; reputation=10; }
        var bonus=pharmacy?null:report==null?foodBonus(p,job,now):report.gift()?SupplyRules.Bonus.BAR:null;
        if (bonus!=null && !plan.add(Supplies.bonus(bonus))) {
            error(p,"Освободите место для награды: "+bonus.title);
            return;
        }
        long reward = 100L * dollars;
        if (Long.MAX_VALUE - PlayerWallet.balance(p) < reward) { error(p,"Достигнут предел баланса"); return; }
        int old=journal.getInt("rep_"+job.trader());
        int rep=TransactionService.reputation(journal,job.trader(),reputation);
        var outcome=report!=null && dollars==0?ContractOutcome.POOR_REPORT:ContractOutcome.DELIVERY;
        String level = ContractBook.level(old) < ContractBook.level(rep)
                ? " • " + ContractBook.LEVELS.get(ContractBook.level(rep)) : "";
        String payout="$"+dollars+" • "+(rep>old?"+":"")+(rep-old)+" реп.";
        if (job.id().equals("pharmacy")) journal.putString("pharmacyOutcome",payout);
        if (report!=null) journal.putString("stocksOutcome",payout+(report.gift()?" • "+bonus.title:""));
        var summary="Сдано • "+payout+level;
        if (bonus!=null) summary+=" • "+bonus.title;
        var oldStory=TrustStory.state(journal);
        if (TransactionService.finish(p,journal,plan,PlayerWallet.balance(p)+reward,job.id(),outcome,now,summary).ok()) {
            var story=TrustStory.state(journal);
            if (!oldStory.equals(story)) summary=TrustTasks.notice(story)+"\n"+summary;
            String reply=report!=null?report.reply():medicines!=null?medicines.reply():HillContracts.reply(job,run);
            if (HillContracts.reworked(run)) HillContractBlocks.reconcile(p.serverLevel());
            if (reply!=null && p.containerMenu instanceof ShopMenu menu)
                menu.report(reply+"\n\n"+summary);
            FieldWork.sound(p,reward>=4000?Utopia.LARGE:Utopia.TRADE);
        }
    }

    static void closeStocks(ServerPlayer p,CompoundTag journal,long now) {
        journal.putString("stocksOutcome","Партия недоступна • без выплаты и штрафа");
        TransactionService.finish(p,journal,new InventoryPlan(p.getInventory()),PlayerWallet.balance(p),
                "stocks",ContractOutcome.ALTERNATIVE,now,"Партия недоступна • заказ закрыт без выплаты и штрафа");
    }
}
