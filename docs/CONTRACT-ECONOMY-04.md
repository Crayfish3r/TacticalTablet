# Utopia 04. Контракты, запасы и ассортимент

База проверки — ветка `Utopia`, коммит `e991bb4`. Версия мода сохранена. Клиенту и серверу нужна одна совместимая сборка. Формат доски изменён только в канале `contracts` с 2 на 3. Номера пакетов и порядок действий прежние.

## Контракты

Карточки показывают прогресс внутри уровня и следующую скидку. Предупреждения используют время доски и прошедшее время клиента. Сроки предложений в расчёт не входят. Для активных попыток сервер выдаёт локальный номер в рамках сессии. Идентификатор попытки из журнала остаётся на сервере.

Новый обычный заказ сохраняет действительную цель. После её закрытия клиент предлагает ближайшее по сроку поручение. Смена цели остаётся за игроком.

Первое нажатие «Отказ» показывает последствия. Повторное нажатие действует для той же ревизии в течение 15 секунд. Сервер сверяет попытку, условия отмены, полномочия и состояние. Сумма штрафа ограничена остатком репутации. Для недоступной партии stocks сохраняется закрытие без штрафа, проверяемую партию отменить пока нельзя. Для quiet учитывается связанный груз. Последний сигнал закрывается без штрафа, у него и заказа скорой помощи действует прежний перерыв. Учтены записка, карта Порта, предметы Дока, оплата частоты и условие штрафа эфира.

## Сброс запасов

1. Оператор уровня 4 или консоль вызывает `/utopia economy wipe preview`. В консоли команды вводятся без начального слеша. Показываются объёмы по трём торговцам. Лоты с рук входят в полки или приёмку и не прибавляются повторно.
2. Если потеря всех прежних остатков, включая оплаченные товары игроков, допустима, тот же инициатор вызывает `/utopia economy wipe confirm <token>`. Действует только последний предварительный просмотр в течение 60 секунд. Любая публикация новой версии рынка требует повторного просмотра.
3. Подтверждение проверяет готовность, создаёт и проверяет архив в `data/utopia-market.before-wipe-<hash>.json` внутри мира. Запись проходит через MarketStore и действующий механизм глобальной фиксации NAME_JSON либо legacy. После успешной записи старые меню становятся недействительными. Магазин следует открыть заново.

Сброс очищает полки, вторичные лоты, приёмку, планы, остатки пар пластин и счётчики заказов. Сохраняются статистика, история цен, блокировки маршрутов и данные событий, Порта и Pressure. Выкуп пороха остаётся без пополнения полок. Личные лимиты сейфов не меняются.

Обычный старт — около четверти нормы целыми пачками. При малой норме запас может быть нулевым, минимальная пачка предусмотрена для базовых расходников. Необычные стартуют с нуля и имеют меньший вес в обычной поставке. Редкие и очень редкие также начинают с нуля, их пороги снабжения сохраняются. Та же схема применяется при создании рынка и добавлении отсутствующих складских позиций. При расширении существующего склада предусмотрен архив `utopia-market.before-catalog04-<hash>.json`. Пользовательский economy.json не перезаписывается.

**Откат.** Перед установкой и перед подтверждением сброса остановите сервер и сохраните согласованную копию всего мира вместе с данными игроков, каталогом utopia, журналами транзакций, конфигурацией и соответствующим JAR. После остановки восстанавливайте комплект одного момента времени и совместимые клиентские JAR. Архив рынка сам по себе не восстанавливает связанные данные игроков и транзакций.

## Товары

Добавлена 71 позиция. Бодян получил 19, Спектр — 52. Все 6 существующих предложений сохранены с местными ценами и редкостью — MRAD, .30-06, 9 мм, 7,62×39, Magpul AFG и TD. Пропущенных определений в проверенных паках нет.

У 48 вариантов оружия в каталоге и выкупе есть соответствующие патроны. Патроны .50 AE, .500 Magnum и .357 Magnum подходят к другим моделям установленного пака. Для 7,62×25 есть индекс патрона, но среди 70 проверенных моделей TaCZ нет соответствующего оружия. Вариант оставлен по таблице. Проверены данные TaCZ 1.2.0-hotfix, PackEngine 1.3.0 и Fracture Point 4.0.0. Фактическая регистрация предметов в игре не проверялась.

Цены указаны в центах до динамических поправок. O — обычный, N — необычный, R — редкий, V — очень редкий. Для TaCZ приведены идентификаторы вариантов, для экипировки — идентификаторы предметов.

| ID | Продавец | Редкость | Пачка | Покупка | Выкуп за шт. | Патрон TaCZ |
|---|---|---|---:|---:|---:|---|
| tacz:springfield1873 | Бодян | O | 1 | 7200 | 4200 | 45_70 |
| tacz:svd | Спектр | R | 1 | 19000 | 10500 | 762x54 |
| tacz:hm50b | Спектр | V | 1 | 34000 | 17000 | 50bmg |
| tacz:m95 | Спектр | V | 1 | 42000 | 21000 | 50bmg |
| tacz:m4a1 | Спектр | N | 1 | 16500 | 9200 | 556x45 |
| tacz:qbz_95 | Спектр | N | 1 | 15000 | 8200 | 58x42 |
| tacz:hcar | Спектр | R | 1 | 23500 | 12500 | 30_06 |
| tacz:g36k | Спектр | N | 1 | 15800 | 8700 | 556x45 |
| tacz:aug | Спектр | N | 1 | 17000 | 9400 | 556x45 |
| tacz:scar_h | Спектр | R | 1 | 24500 | 13000 | 308 |
| tacz:ak12 | Спектр | R | 1 | 18500 | 10000 | 545x39 |
| tacz:urgi | Спектр | R | 1 | 22000 | 11800 | 556x45 |
| tacz:m1911 | Бодян | O | 1 | 5200 | 3000 | 45acp |
| tacz:b93r | Бодян | N | 1 | 7200 | 3900 | 9mm |
| tacz:hk_mk23 | Бодян | N | 1 | 6800 | 3700 | 45acp |
| tacz:m9a4 | Бодян | O | 1 | 6500 | 3600 | 9mm |
| tacz:p320 | Бодян | O | 1 | 6300 | 3500 | 45acp |
| tacz:hk_mp7a1 | Спектр | R | 1 | 14500 | 8000 | 46x30 |
| tacz:p90 | Спектр | R | 1 | 15500 | 8500 | 57x28 |
| tacz:ump45 | Бодян | N | 1 | 9200 | 5200 | 45acp |
| tacz:pkm | Спектр | R | 1 | 29000 | 15000 | 762x54 |
| tacz:fn_evolys | Спектр | V | 1 | 37000 | 18500 | 308 |
| tacz:m249 | Спектр | R | 1 | 30000 | 15500 | 556x45 |
| tacz:rpk | Спектр | N | 1 | 19500 | 10500 | 762x39 |
| tacz:spas_12 | Бодян | N | 1 | 9000 | 5000 | 12g |
| tacz:m1014 | Спектр | N | 1 | 12000 | 6700 | 12g |
| tacz:500mag | Спектр | R | 12 | 1500 | 65 | — |
| tacz:50ae | Спектр | N | 12 | 1200 | 50 | — |
| tacz:45_70 | Бодян | N | 12 | 1000 | 45 | — |
| tacz:762x54 | Спектр | N | 20 | 1800 | 60 | — |
| tacz:357mag | Бодян | O | 20 | 800 | 22 | — |
| tacz:50bmg | Спектр | V | 10 | 3500 | 150 | — |
| tacz:762x25 | Бодян | O | 30 | 800 | 15 | — |
| tacz:57x28 | Спектр | R | 40 | 2400 | 38 | — |
| tacz:46x30 | Спектр | R | 40 | 2200 | 40 | — |
| tacz:58x42 | Спектр | N | 40 | 2500 | 42 | — |
| tacz:laser_peq6 | Бодян | N | 1 | 1800 | 950 | — |
| tacz:laser_compact | Бодян | O | 1 | 1400 | 750 | — |
| tacz:laser_nightstick | Бодян | N | 1 | 1600 | 850 | — |
| tacz:laser_ngal | Спектр | R | 1 | 3200 | 1700 | — |
| tacz:laser_lopro | Спектр | N | 1 | 2700 | 1400 | — |
| tacz:extended_mag_3 | Спектр | V | 1 | 8500 | 4400 | — |
| tacz:light_extended_mag_3 | Спектр | R | 1 | 6800 | 3500 | — |
| tacz:shotgun_extended_mag_3 | Спектр | V | 1 | 8800 | 4500 | — |
| tacz:sniper_extended_mag_3 | Спектр | V | 1 | 9500 | 4800 | — |
| tacz:ammo_mod_overpressure_recoil | Спектр | R | 1 | 4800 | 2500 | — |
| tacz:ammo_mod_slug | Бодян | N | 1 | 2800 | 1400 | — |
| tacz:ammo_mod_fmj | Спектр | N | 1 | 4500 | 2300 | — |
| tacz:ammo_mod_i | Спектр | R | 1 | 6500 | 3200 | — |
| packengine:fracturepoint_iz_leggings_urban | Спектр | N | 1 | 4800 | 2400 | — |
| packengine:fracturepoint_iz_uniform_urban | Спектр | N | 1 | 6800 | 3400 | — |
| packengine:fracturepoint_iz_machine_gunner_helmet_urban | Спектр | R | 1 | 9500 | 4700 | — |
| packengine:fracturepoint_iz_backpack_urban | Спектр | N | 1 | 7200 | 3600 | — |
| packengine:fracturepoint_iz_chestplate_urban | Спектр | R | 1 | 11500 | 5700 | — |
| packengine:fracturepoint_iz_machine_gunner_chestplate_urban | Спектр | V | 1 | 14500 | 7200 | — |
| packengine:fracturepoint_ghillie_leggings_spruce | Спектр | N | 1 | 5000 | 2500 | — |
| packengine:fracturepoint_ghillie_uniform_spruce | Спектр | N | 1 | 7000 | 3500 | — |
| packengine:fracturepoint_ghillie_chestplate_spruce | Спектр | R | 1 | 9200 | 4600 | — |
| packengine:fracturepoint_ghillie_helmet_spruce | Спектр | N | 1 | 4600 | 2300 | — |
| packengine:fracturepoint_ghillie_boots_spruce | Спектр | N | 1 | 4000 | 2000 | — |
| packengine:fracturepoint_insurgency_commander_helmet | Спектр | R | 1 | 8200 | 4100 | — |
| packengine:fracturepoint_insurgency_commander_chestplate | Спектр | R | 1 | 12500 | 6200 | — |
| packengine:fracturepoint_insurgency_commander_shoulderpads | Спектр | N | 1 | 4500 | 2200 | — |
| packengine:fracturepoint_insurgency_commander_boots | Спектр | N | 1 | 4900 | 2400 | — |
| packengine:fracturepoint_insurgency_shturmovik_helmet | Бодян | N | 1 | 5800 | 2900 | — |
| packengine:fracturepoint_insurgency_shturmovik_chestplate | Бодян | N | 1 | 8600 | 4300 | — |
| packengine:fracturepoint_insurgency_shturmovik_backpack | Бодян | O | 1 | 5200 | 2600 | — |
| fracturepoint:digital_goggles | Спектр | R | 1 | 15000 | 7500 | — |
| fracturepoint:thermal_goggles | Спектр | V | 1 | 35000 | 17500 | — |
| fracturepoint:thermal_white_goggles | Спектр | V | 1 | 39000 | 19500 | — |
| packengine:fracturepoint_soviet_boots | Бодян | O | 1 | 2500 | 1250 | — |

## Проверки

- `git status -sb`, `git log -3 --oneline` и чтение AGENTS.md. Исходное рабочее дерево чистое, ветка на два коммита впереди origin/Utopia.
- `git diff --check` прошла.
- Проверка Python в памяти по исходникам, JSON и индексам локальных JAR прошла. В трёх изменённых JSON нет повторов ключей. Все 77 строк сверены. Консервативная верхняя граница — 184 обычных предложения на торговца при лимите 256, вместе со 128 лотами — 312 при лимите 384.
- `python tools/testing/shop-locales.py dev-runs/handbook04/server/mods` прошла для ru_ru и en_us. Проверены 75 обычных позиций, 122 варианта TaCZ и 70 имён и калибров.
- `.\gradlew.bat --offline compileJava` прошла на Java 17. Остались предупреждения об устаревших конструкторах ResourceLocation.
- `javac --release 17` и `java ... com.makar.utopia.shop.MarketProbe` с локальным Gson и скомпилированными классами — MARKET_PROBE PASSED. Проверены стартовые пачки, пороги и выборочная очистка метаданных на данных в памяти.
- Не запускались Minecraft, сервер, Forge-пробы, обе команды сброса, миграция мира, нагрузочные тесты и полная сборка. Не проверены реальные меню, синхронизация, выдача оружия и экипировки, отмена заданий, запись и восстановление рынка в обоих режимах. JAR этого этапа не собирался.

## Изменённые файлы

- `src/main/java/com/makar/utopia/client/ContractPanel.java`
- `src/main/java/com/makar/utopia/shop/ContractBook.java`
- `src/main/java/com/makar/utopia/shop/ContractNetwork.java`
- `src/main/java/com/makar/utopia/shop/Contracts.java`
- `src/main/java/com/makar/utopia/shop/EconomyAdmin.java`
- `src/main/java/com/makar/utopia/shop/LogisticsLedger.java`
- `src/main/java/com/makar/utopia/shop/Market.java`
- `src/main/java/com/makar/utopia/shop/MarketRules.java`
- `src/main/java/com/makar/utopia/shop/MarketStore.java`
- `src/main/java/com/makar/utopia/shop/PlateStock.java`
- `src/main/java/com/makar/utopia/shop/ShopCatalog.java`
- `src/main/java/com/makar/utopia/shop/ShopMenu.java`
- `src/main/java/com/makar/utopia/shop/client/ProductDescription.java`
- `src/main/resources/assets/utopia/handbook/ru_ru.json`
- `src/main/resources/assets/utopia/lang/en_us.json`
- `src/main/resources/assets/utopia/lang/ru_ru.json`
- `tools/testing/MarketProbe.java`
- `tools/testing/server-rules-src/com/makar/utopia/shop/ShopCatalogProbe.java`
- `docs/CONTRACT-ECONOMY-04.md`
