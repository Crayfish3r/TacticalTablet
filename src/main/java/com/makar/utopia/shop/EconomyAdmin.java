package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import com.makar.utopia.persistence.DurableFiles;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

/** Market inspection and a separately authorized two-step global stock reset. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID)
public final class EconomyAdmin {
    private static final List<Shop.Station> STATIONS=List.of(Shop.Station.HILL,Shop.Station.MEDICAL,Shop.Station.MARKET);
    private EconomyAdmin() {}
    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var root=Commands.literal("economy").requires(StaffAccess::canInspect)
                .then(Commands.literal("status").executes(c->status(c.getSource())))
                .then(Commands.literal("audit").executes(c->audit(c.getSource())))
                .then(Commands.literal("export").requires(StaffAccess::op4).executes(c->export(c.getSource())));
        var stock=Commands.literal("stock"); var history=Commands.literal("history"); var top=Commands.literal("top");
        for (var t:STATIONS) {
            stock.then(Commands.literal(t.name()).executes(c->stock(c.getSource(),t)));
            top.then(Commands.literal(t.name()).executes(c->top(c.getSource(),t)));
            history.then(Commands.literal(t.name()).then(Commands.argument("sku",StringArgumentType.greedyString())
                    .executes(c->history(c.getSource(),t,StringArgumentType.getString(c,"sku")))));
        }
        root.then(Commands.literal("wipe").requires(StaffAccess::op4)
                .then(Commands.literal("preview").executes(c->wipe(c.getSource(),null)))
                .then(Commands.literal("confirm").then(Commands.argument("token",StringArgumentType.word())
                        .executes(c->wipe(c.getSource(),StringArgumentType.getString(c,"token"))))));
        root.then(stock).then(history).then(top);
        event.getDispatcher().register(StaffAccess.root().then(root));
    }
    private static int wipe(CommandSourceStack source,String token) {
        var server=source.getServer();
        var player=source.getPlayer();
        if (!StaffAccess.requireOp4(source) ||
                player==null && (source.getEntity()!=null || !source.getTextName().equals(server.createCommandSourceStack().getTextName())))
            return 0;
        var actor=player==null?null:player.getUUID();
        try {
            if (token==null) {
                var lines=Market.previewWipe(server,actor);
                if (lines.isEmpty()) {
                    source.sendFailure(Component.literal("Рынок не готов к сбросу"));
                    return 0;
                }
                lines.forEach(text->line(source,text));
                return 1;
            }
            var backup=Market.confirmWipe(server,actor,token);
            if (backup==null) {
                source.sendFailure(Component.literal("Подтверждение недействительно или рынок изменился. Повторите preview."));
                return 0;
            }
            Utopia.LOGGER.info("Economy stock reset by {}, backup {}",source.getTextName(),backup);
            line(source,"Склад сброшен. Резервная копия • "+backup.getFileName());
            return 1;
        } catch (java.io.IOException|RuntimeException failure) {
            PlayerWallet.requireKnownOutcome(failure);
            Utopia.LOGGER.error("Economy reset failed",failure);
            source.sendFailure(Component.literal("Сброс не подтверждён. Проверьте журнал сервера."));
            return 0;
        }
    }

    private static boolean ready(CommandSourceStack s) {
        if (Market.infoSince()>0) return true;
        s.sendFailure(Component.literal("Экономическая статистика недоступна")); return false;
    }
    private static void line(CommandSourceStack s,String text) { s.sendSuccess(()->Component.literal(text),false); }
    private static String cash(InfoStats.Cash c) { return "+"+Shop.dollars(c.in())+" / -"+Shop.dollars(c.out()); }
    private static int status(CommandSourceStack s) {
        if (!StaffAccess.auditInspection(s,"economy.status","server")) return 0;
        if (!ready(s)) return 0;
        line(s,"Учёт с "+Instant.ofEpochMilli(Market.infoSince())+" (UTC)");
        line(s,"Кошельки: "+cash(Market.infoCash())+"; последние 24 часовых корзины: "+cash(Market.infoRecent()));
        for (var t:STATIONS) {
            var a=Market.infoTrade(t);
            line(s,t.name()+": покупок "+a.buys()+", ед. "+a.bought()+", потрачено "+Shop.dollars(a.spent())
                    +"; продаж "+a.sales()+", ед. "+a.sold()+", выплачено "+Shop.dollars(a.earned()));
        }
        long balance=0; var balances=new ArrayList<Long>();
        for (var p:s.getServer().getPlayerList().getPlayers()) if (PlayerWallet.ready(p)) {
            long value=PlayerWallet.balance(p); balance=InfoStats.sum(balance,value); balances.add(value);
        }
        balances.sort(Long::compareTo);
        String median=balances.isEmpty()?"—":Shop.dollars(balances.get((balances.size()-1)/2)
                +(balances.get(balances.size()/2)-balances.get((balances.size()-1)/2))/2);
        line(s,"Баланс онлайн ("+balances.size()+"): "+Shop.dollars(balance)+"; медиана "+median+". Не общая денежная масса.");
        line(s,"Кошельки: нет стартовых начислений и сторонних записей. Торговый оборот: Market.Change с ценой, без сейфов и обычных жетонов.");
        return 1;
    }
    private static int stock(CommandSourceStack s,Shop.Station station) {
        if (!StaffAccess.auditInspection(s,"economy.stock",station.name())) return 0;
        if (!ready(s)) return 0;
        var view=Market.infoBrief(station,1);
        if (view==null) return 0;
        long empty=view.rows().stream().filter(r->r.shelf()==0).count();
        long shortage=view.rows().stream().filter(r->100L*r.shelf()<30L*r.normal()).count();
        line(s,station.name()+": позиций "+view.rows().size()+", пустых "+empty+", дефицит <30%: "+shortage+". Первые 15 по дефициту:");
        for (var r:view.rows().stream().limit(15).toList()) line(s,r.sku()+" • "+r.shelf()+"/"+r.normal()+" ("+r.used()+" с рук), приёмка "+r.pending()+", импорт "+r.planned()+"; "+Shop.dollars(r.ask())+"/"+r.pack());
        return 1;
    }
    private static int top(CommandSourceStack s,Shop.Station station) {
        if (!StaffAccess.auditInspection(s,"economy.top",station.name())) return 0;
        if (!ready(s)) return 0;
        var items=Market.infoItems(station);
        line(s,station.name()+" • самые покупаемые (единицы):");
        items.entrySet().stream().filter(e->e.getValue().bought()>0)
                .sorted(Comparator.<Map.Entry<String,InfoStats.Trade>>comparingLong(e->e.getValue().bought()).reversed().thenComparing(Map.Entry::getKey))
                .limit(10).forEach(e->line(s,e.getKey()+" • "+e.getValue().bought()+" ед. / "+Shop.dollars(e.getValue().spent())));
        line(s,station.name()+" • чаще всего сдавали (единицы):");
        items.entrySet().stream().filter(e->e.getValue().sold()>0)
                .sorted(Comparator.<Map.Entry<String,InfoStats.Trade>>comparingLong(e->e.getValue().sold()).reversed().thenComparing(Map.Entry::getKey))
                .limit(10).forEach(e->line(s,e.getKey()+" • "+e.getValue().sold()+" ед. / "+Shop.dollars(e.getValue().earned())));
        return 1;
    }
    private static int history(CommandSourceStack s,Shop.Station station,String sku) {
        if (!StaffAccess.auditInspection(s,"economy.history",station.name()+"/"+sku)) return 0;
        if (!ready(s)) return 0;
        if (sku.length()>512) { s.sendFailure(Component.literal("Слишком длинный SKU")); return 0; }
        var view=Market.infoBrief(station,1);
        var row=view.rows().stream().filter(r->r.sku().equals(sku)||r.sku().equals(station.name()+"/"+sku)).findFirst().orElse(null);
        if (row==null) { s.sendFailure(Component.literal("Нет публичного предложения с таким SKU; см. stock")); return 0; }
        line(s,row.sku()+" • за "+row.pack()+" ед., без скидки: "+Shop.dollars(row.ask()));
        if (row.history().isEmpty()) line(s,"История ещё не накоплена");
        for (var p:row.history()) line(s,Instant.ofEpochMilli(p.at())+" • "+Shop.dollars(p.cents()));
        return 1;
    }
    private static int audit(CommandSourceStack s) {
        if (!StaffAccess.auditInspection(s,"economy.audit","server")) return 0;
        if (!ready(s)) return 0;
        try { line(s,Market.infoAudit()); return 1; }
        catch (RuntimeException ex) {
            Utopia.LOGGER.error("Economy audit failed",ex);
            s.sendFailure(Component.literal("Ошибка инвариантов экономики; подробности в логе сервера")); return 0;
        }
    }
    private static String csv(String s) { return "\""+s.replace("\"","\"\"")+"\""; }
    private static int export(CommandSourceStack s) {
        if (!StaffAccess.requireOp4(s)) return 0;
        if (!ready(s)) return 0;
        var out=new StringBuilder("type,station,sku,time_utc,pack,shelf,generic,used,pending,normal,capacity,planned,intake_minutes,supply_minutes,delayed,ask_cents,bid_unit_cents,metric,value\n");
        for (var t:STATIONS) {
            var view=Market.infoBrief(t,1);
            for (var r:view.rows()) {
                String prefix=csv(t.name())+","+csv(r.sku())+",";
                out.append("stock,").append(prefix).append(Instant.ofEpochMilli(view.at())).append(',').append(r.pack()).append(',')
                        .append(r.shelf()).append(',').append(r.generic()).append(',').append(r.used()).append(',').append(r.pending()).append(',')
                        .append(r.normal()).append(',').append(r.capacity()).append(',').append(r.planned()).append(',').append(r.intakeMinutes()).append(',')
                        .append(r.supplyMinutes()).append(',').append(r.delayed()).append(',').append(r.ask()).append(',').append(r.bid()).append(",,\n");
                for (var p:r.history()) out.append("price,").append(prefix).append(Instant.ofEpochMilli(p.at())).append(',').append(r.pack())
                        .append(",,,,,,,,,,,").append(p.cents()).append(",,,\n");
            }
            var a=Market.infoTrade(t);
            metric(out,t.name(),"purchase_count",a.buys()); metric(out,t.name(),"sale_count",a.sales());
            metric(out,t.name(),"bought_units",a.bought()); metric(out,t.name(),"sold_units",a.sold());
            metric(out,t.name(),"spent_cents",a.spent()); metric(out,t.name(),"earned_cents",a.earned());
            for (var entry:Market.infoItems(t).entrySet()) {
                var v=entry.getValue(); String sku=entry.getKey();
                metric(out,t.name(),sku,"purchase_count",v.buys()); metric(out,t.name(),sku,"sale_count",v.sales());
                metric(out,t.name(),sku,"bought_units",v.bought()); metric(out,t.name(),sku,"sold_units",v.sold());
                metric(out,t.name(),sku,"spent_cents",v.spent()); metric(out,t.name(),sku,"earned_cents",v.earned());
            }
        }
        var all=Market.infoCash(); var recent=Market.infoRecent();
        metric(out,"ALL","since_epoch_ms",Market.infoSince()); metric(out,"ALL","wallet_in_cents",all.in()); metric(out,"ALL","wallet_out_cents",all.out());
        metric(out,"ALL","recent_wallet_in_cents",recent.in()); metric(out,"ALL","recent_wallet_out_cents",recent.out());
        var path=s.getServer().getWorldPath(LevelResource.ROOT).resolve("data/utopia-economy-report.csv");
        try { DurableFiles.write(path,out.toString().getBytes(StandardCharsets.UTF_8)); }
        catch (IOException|RuntimeException ex) { Utopia.LOGGER.error("Cannot export economy report",ex); s.sendFailure(Component.literal("Не удалось записать CSV")); return 0; }
        line(s,"Отчёт записан: "+path); return 1;
    }
    private static void metric(StringBuilder out,String station,String name,long value) { metric(out,station,"",name,value); }
    private static void metric(StringBuilder out,String station,String sku,String name,long value) {
        var columns=new String[19]; Arrays.fill(columns,""); columns[0]="metric"; columns[1]=station; columns[2]=csv(sku); columns[3]=Instant.now().toString();
        columns[17]=name; columns[18]=Long.toString(value); out.append(String.join(",",columns)).append('\n');
    }
}
