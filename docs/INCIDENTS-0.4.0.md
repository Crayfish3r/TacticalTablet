# Utopia 0.4.0 • Городские происшествия

Для сервера и клиентов нужен один и тот же JAR. События подключаются через существующую интеграцию Tactical NPC и TaCZ. Автоматический запуск зависит от enabled в utopia-bandits.toml. Обновление протокола карты до 7 сохраняет номера старых пакетов.

## Управление

Команды доступны с уровнем прав 2. Ручной запуск пропускает ожидание и минимальный онлайн, но сохраняет предупреждение на три минуты. Когда Лесецк пуст, таймер стоит.

- `/incident start market` — школа, Спектр
- `/incident start north` — университет, Бодян
- `/incident start medical` — склад, Док
- `/incident status` — этап, секунды, оставшиеся цели
- `/incident stop` — убрать событие без нового штрафа. Уже начисленные награды и изменения запасов сохраняются.

Сервер создаёт `serverconfig/utopia/incidents.json` в папке мира. Для новой площадки нужен уникальный id и один из трёх профилей owner. Пустой area использует границы Чёрного рынка. Вершины area заданы по X и Z, остальные точки по X, Y, Z. drop задаёт шанс в процентах. Изменения читаются при следующем запуске. Активное происшествие хранит собственную копию параметров.

## Ход события

В автоматическом режиме ожидание длится 35–55 минут. Отсчёт идёт, пока в Лесецке есть игроки. Для объявления нужны двое. События не повторяются подряд. Базовые веса рынка, университета и склада равны 35, 25 и 40. При критической нехватке товаров у торговца вес его события уменьшается примерно вдвое.

На время зачистки и последующих 10 минут сбора добычи в границах отключается временная защита от PvP. Игрок за границей сохраняет обычную защиту. Предупреждение на карте само по себе её не снимает. Условия победы зависят от оставшихся NPC. Сбор жетонов нужен только для продажи. За личную ликвидацию начисляется единица репутации. Торговцы выкупают свои жетоны после боя при любом исходе.

| Событие | NPC при 2 / 3–4 / 5–10 игроках | Ящики | Время | Жетон | Шанс выпадения оружия |
|---|---|---|---|---|---|
| Рынок | 4 / 5 / 6 | 2–3 | 20 мин | $5 | 30% |
| Университет | 5 / 6 / 8 | 3–4 | 30 мин | $8 | 8% |
| Склад | 4 / 5 / 6 | 2–3 | 20 мин | $4 | 10% |

Победа даёт торговцу одну поставку по действующим правилам. При провале Спектр теряет половину запаса, а частота редких поставок снижается на 45 минут. Бодян теряет 40% еды и 25% остальных запасов, пропускает одно обычное пополнение и на час лишается редких поставок. Док теряет половину дефицитных товаров и пропускает следующую поставку этой группы. Остатки округляются вниз. У базовых продуктов на Холме и простых медицинских расходников есть минимальный резерв.

Состояние события записывается в `data/utopia-incidents.json`, остатки и идентификатор последнего расчёта — в `data/utopia-market.json`. Выжившие NPC восстанавливаются на исходных точках по мере загрузки области. Их точная позиция и оставшееся здоровье не сохраняются.

## Изменённые и новые файлы

- `docs/INCIDENTS-0.4.0.md`
- `gradle.properties`
- `src/main/java/com/makar/utopia/Utopia.java`
- `src/main/java/com/makar/utopia/boundary/BanditEncounters.java`
- `src/main/java/com/makar/utopia/boundary/BanditLoot.java`
- `src/main/java/com/makar/utopia/boundary/CityBoundaries.java`
- `src/main/java/com/makar/utopia/boundary/IncidentMobs.java`
- `src/main/java/com/makar/utopia/boundary/IncidentSite.java`
- `src/main/java/com/makar/utopia/boundary/Incidents.java`
- `src/main/java/com/makar/utopia/boundary/RedZoneWaves.java`
- `src/main/java/com/makar/utopia/client/TabletMapState.java`
- `src/main/java/com/makar/utopia/client/TabletMapView.java`
- `src/main/java/com/makar/utopia/crate/IndustrialCrateBlock.java`
- `src/main/java/com/makar/utopia/network/MapNetwork.java`
- `src/main/java/com/makar/utopia/shop/Delivery.java`
- `src/main/java/com/makar/utopia/shop/FieldLoot.java`
- `src/main/java/com/makar/utopia/shop/Market.java`
- `src/main/java/com/makar/utopia/shop/MarketRules.java`
- `src/main/java/com/makar/utopia/shop/ShopCatalog.java`
- `src/main/java/com/makar/utopia/shop/ShopTrader.java`
- `src/main/java/com/makar/utopia/shop/SupplyPrices.java`
- `src/main/java/com/makar/utopia/survival/PlayerRules.java`
- `src/main/java/com/makar/utopia/survival/Supplies.java`
- `src/main/resources/assets/utopia/blockstates/incident_crate.json`
- `src/main/resources/assets/utopia/lang/en_us.json`
- `src/main/resources/assets/utopia/lang/ru_ru.json`
- `src/main/resources/assets/utopia/models/item/baltyca_9.json`
- `src/main/resources/assets/utopia/models/item/jack_daniels.json`
- `src/main/resources/assets/utopia/models/item/looter_tag.json`
- `src/main/resources/assets/utopia/models/item/monster_original.json`
- `src/main/resources/assets/utopia/models/item/monster_vr45.json`
- `src/main/resources/assets/utopia/models/item/monster_white.json`
- `src/main/resources/assets/utopia/models/item/north_tag.json`
- `src/main/resources/assets/utopia/models/item/raider_tag.json`
- `src/main/resources/assets/utopia/models/item/snikers.json`
- `src/main/resources/assets/utopia/textures/item/baltyca_9.png`
- `src/main/resources/assets/utopia/textures/item/jack_daniels.png`
- `src/main/resources/assets/utopia/textures/item/monster_original.png`
- `src/main/resources/assets/utopia/textures/item/monster_vr45.png`
- `src/main/resources/assets/utopia/textures/item/monster_white.png`
- `src/main/resources/assets/utopia/textures/item/snikers.png`
- `src/main/resources/defaults/utopia/incidents.json`
- `tools/testing/IncidentProbe.java`
- `tools/testing/MarketProbe.java`
- `tools/testing/SupplyPricesProbe.java`
- `tools/testing/bandits-src/IncidentServerProbe.java`
