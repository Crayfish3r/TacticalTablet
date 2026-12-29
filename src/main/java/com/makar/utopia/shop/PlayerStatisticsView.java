package com.makar.utopia.shop;

import com.makar.utopia.persistence.player.PlayerStatisticsData.Key;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static com.makar.utopia.persistence.player.PlayerStatisticsData.*;
import static com.makar.utopia.persistence.player.PlayerStatisticsData.Key.*;

/** Read-only projection. Runtime observations are included for the verified online owner. */
final class PlayerStatisticsView {
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm",Locale.ROOT).withZone(ZoneOffset.UTC);
    record Snapshot(String name,long cents,boolean online,CompoundTag journal,Map<Key,Long> values,long revision) {
        long n(Key k){return get(values,k);}
        int completed(){return ContractOutcome.completed(journal);}
    }
    private PlayerStatisticsView(){}
    static Snapshot snapshot(UUID id,ServerPlayer online)throws IOException {
        var profile=PlayerWallet.offlineProfile(id);
        var journal=online==null?Stage03Wallet.decode(profile):PlayerWallet.journal(online);
        return new Snapshot(profile.username().spelling(),profile.balanceCents(),online!=null,journal,PlayerStatistics.observed(online,journal),profile.revision());
    }
    static List<List<String>> pages(Snapshot s){
        var j=s.journal();
        return List.of(
            List.of("Учёт с: "+date(s.n(SINCE)),"Первый учтённый вход: "+date(s.n(FIRST_SEEN)),"Последняя активность: "+date(s.n(LAST_SEEN)),
                    "Игровое время: "+duration(s.n(PLAY_TICKS)),"Сессий: "+s.n(SESSIONS),"Смертей: "+s.n(DEATHS),
                    "Лучшее выживание: "+duration(s.n(BEST_LIFE_TICKS)),"Текущая жизнь: "+duration(s.n(LIFE_TICKS)),"Вскрытий ящиков: "+s.n(CRATES)),
            List.of("Убийства игроков: "+s.n(PVP_KILLS),"Смерти от игроков: "+s.n(DEATH_PVP),"K/D: "+(s.n(DEATH_PVP)==0?"—":String.format(Locale.ROOT,"%.2f",(double)s.n(PVP_KILLS)/s.n(DEATH_PVP))),
                    "Смерти от NPC: "+s.n(DEATH_NPC),"Другие смерти: "+s.n(DEATH_OTHER),"Бандиты: "+s.n(BANDIT_KILLS),"Причал: "+s.n(PIER_KILLS),"Завод: "+s.n(FACTORY_KILLS),"СЕВЕР: "+s.n(NORTH_KILLS),"Падение: "+s.n(DEATH_FALL),"Огонь/лава: "+s.n(DEATH_FIRE),"Утопление: "+s.n(DEATH_DROWN),"Голод: "+s.n(DEATH_HUNGER),"Взрыв: "+s.n(DEATH_EXPLOSION),"Иные причины: "+s.n(DEATH_MISC)),
            List.of("Баланс: "+Shop.dollars(s.cents()),"Игровые поступления: "+Shop.dollars(s.n(GAME_IN)),"Игровые списания: "+Shop.dollars(s.n(GAME_OUT)),
                    "Куплено единиц: "+s.n(BUY_UNITS),"Продано единиц: "+s.n(SELL_UNITS),"Покупок: "+s.n(BUY_OPERATIONS),"Продаж: "+s.n(SELL_OPERATIONS),
                    "Оплачено за покупки: "+Shop.dollars(s.n(BUY_CENTS)),"Получено за продажи: "+Shop.dollars(s.n(SELL_CENTS)),"Бодян — покупки / продажи: "+Shop.dollars(s.n(HILL_BUY_CENTS))+" / "+Shop.dollars(s.n(HILL_SELL_CENTS)),"Док — покупки / продажи: "+Shop.dollars(s.n(MEDICAL_BUY_CENTS))+" / "+Shop.dollars(s.n(MEDICAL_SELL_CENTS)),"Спектр — покупки / продажи: "+Shop.dollars(s.n(MARKET_BUY_CENTS))+" / "+Shop.dollars(s.n(MARKET_SELL_CENTS)),"Эдик — покупки / продажи: "+Shop.dollars(s.n(EDIK_BUY_CENTS))+" / "+Shop.dollars(s.n(EDIK_SELL_CENTS)),"Трофеи: "+Shop.dollars(s.n(TROPHY_CENTS)),"Тренер: "+Shop.dollars(s.n(TRAINER_CENTS))),
            List.of("Контрактов по журналу: "+s.completed(),"Успешно с начала учёта: "+s.n(CONTRACT_SUCCESS),"Провалено: "+s.n(CONTRACT_FAILURE),"Отменено: "+s.n(CONTRACT_CANCELLED),"Истекло: "+s.n(CONTRACT_EXPIRED),"Альтернативные исходы: "+s.n(CONTRACT_ALTERNATIVE),
                    "Доход при сдаче: "+Shop.dollars(s.n(CONTRACT_CENTS)),"События (контракты эфира): "+s.n(EVENTS),"Ящики поставок: "+s.n(SHIPMENT_CRATES),"Обучение: "+(NewPlayerExperience.canStart(j)?"Завершено":"Не завершено"),
                    "Репутация Бодян / Док / Спектр: "+j.getInt("rep_HILL")+" / "+j.getInt("rep_MEDICAL")+" / "+j.getInt("rep_MARKET")));
    }
    static String duration(long ticks){long seconds=ticks/20;return (seconds/3600)+" ч "+(seconds/60%60)+" мин";}
    private static String date(long ms){return ms==0?"неизвестно":DATE.format(Instant.ofEpochMilli(ms))+" UTC";}
}
