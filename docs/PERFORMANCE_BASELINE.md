# Utopia — Performance Baseline 01

Диагностический этап для Minecraft 1.20.1 / Forge 47.4.20 / Java 17, Utopia 0.5.5.
Никакие лимиты игровой механики, таймеры, цены, транзакции, NBT или wire format не изменяются.
Метрики по умолчанию выключены. Новых production-зависимостей нет.

## Команды (OP ≥ 2 или консоль)

- `/utopia perf on` — включить/продолжить сеанс.
- `/utopia perf off` — остановить измерения и сохранить накопленные значения.
- `/utopia perf reset` — обнулить статистику, не трогая игровой мир и очередь.
- `/utopia perf` или `/utopia perf report` — полный отчёт; рекомендуется после `off`.
- `/utopia perf top` — таймеры по убыванию суммарного времени.

После перезапуска сервера диагностика выключена, данные не сохраняются.
`on` и `off` идемпотентны; `reset` оставляет режим включения прежним. При переключении
режима неполные интервалы START→END и START→START не учитываются. Сеанс может
состоять из нескольких активных интервалов; время между ними исключено.

## Как читать отчёт

Таймеры `Time` — только работа на серверном потоке. Суммарное, среднее, min/max и n относятся ко всему сеансу.
Процентили nearest-rank p50/p95/p99 — к ограниченному окну последних 12 000 MSPT или 1024 вызовов остальных таймеров.
Размер выборки выводится явно. При отсутствии вызовов таймер показывает «нет данных».
`rate` = вызовы / активные секунды; `ms/tick` = суммарное время / число полностью измеренных серверных тиков.
Все длительности в ms, суммарное время тоже. Вложенные таймеры inclusive, перекрываются, складывать их нельзя.
MSPT измеряет Forge START→END, а не весь цикл JVM; TPS по START→START ограничен 20.
Длинные тики считаются строго >50, >100, >200, >500 ms (пороги вложены).

Счётчики относятся к сеансу. Ноль означает отсутствие **зарегистрированных** событий в сеансе, а не доказанное отсутствие нагрузки.
Gauge: последняя полученная величина / наблюдавшийся максимум; если операция не выполнялась — «нет данных».
Gauge не обязательно отражает текущее состояние после `off`. Он не является статистикой распределения.

### Таймеры

| Группа | Измерители |
|---|---|
| Тик | MSPT |
| Торговля | SHOP_REFRESH, SHOP_BUY_STATUS, SHOP_SALES, SHOP_USED_REFRESH, MARKET_USED_OFFERS, SHOP_SNAPSHOT |
| Рынок | MARKET_LEDGER_COPY, MARKET_SERIALIZE, MARKET_HASH, MARKET_PUBLISH, MARKET_WRITE |
| Сейфы | SAFE_TRANSACTION, SAFE_PREPARE, SAFE_ENCODE, SAFE_COMPRESS, SAFE_PUBLISH, SAFE_CHECKPOINT, SAFE_INDEX_REBUILD, SAFE_TICK, SAFE_RECONCILE |
| Границы | BOUNDARY_TICK, BOUNDARY_ENFORCE, ZONE_LOOKUP, SAFE_POSITION_CHECK, SAFE_POSITION_COLLISION, SPAWN_SEARCH, BOUNDARY_CHUNK_ACCESS |
| Записи | TRANSACTION, PLAYER_SERIALIZE, NBT_COMPRESS_WRITE, PLAYER_PUBLISH, FILE_FORCE, DIRECTORY_FORCE, FILE_ATOMIC_MOVE |
| Существующие | CONTRACT_TICK, CONTRACT_REQUEST, CONTRACT_BOARD, FIELD_WORK, INCIDENT_TICK, CRATE_SURVEY, PEOPLE_TICK |

SHOP_SNAPSHOT измеряет построение структуры до вызова отправки. SHOP_BUY_STATUS — расчёт доступности,
а не все вызовы Market.offer; MARKET_LOTS_VISITED — объём списка кандидатов на входе usedOffers (не число успешно проданных лотов).
SHOP_CHANGED/UNCHANGED — завершённые refresh; SHOP_CATALOG_POSITIONS — размеры обработанного каталога;
SHOP_SLOTS — начатые проверки слотов. SAFE_TRANSACTION — вызовы Safes.commit, включая отклонённые;
не все клики интерфейса доходят до commit. SAFE_RECORDS_ENCODED и SAFE_SLOTS_ENCODED — успешно
сериализованные записи/слоты, включая пустые; previous/next/checkpoint учитываются отдельно при каждом encode.
MARKET_PUBLISH — публикация основной подготовленной записи, включая её hash и mirror; исправление старого unmirrored
учтено в полном MARKET_WRITE. BOUNDARY_CHUNK_ACCESS учитывает вызовы getChunk/getChunkAt (в том числе
heightmap), а не количество реально загруженных чанков. SPAWN_SEARCH — preferredSpawn, не вся обработка респавна.
FILE_PUBLISH_SUCCESS — успешная атомарная замена; DIRECTORY_FORCE_FAILED — ошибка открытия/синхронизации
каталога; исходная обработка ошибок сохранена.

### Очереди

SAFE_QUEUE_DEPTH — наблюдаемая глубина после обработки, live depth — O(1) снимок даже после off.
Счётчик глубины сохраняется при reset/on/off. Используется тот же ConcurrentLinkedQueue без дедупликации,
с примитивным AtomicLong и отдельным поколением очереди при остановке сервера, чтобы поздний producer
не испортил счётчик новой очереди. Глубина включает кратковременные offers/polls in flight; точна после их завершения.
Session enqueued и peak обновляются потокобезопасно. Пик наблюдаемый, а не абсолютная синхронная длина.
SAFE_QUEUE_BUDGET_HIT — обработано 32 записи, не утверждает, что остался backlog.
SAFE_QUEUE_RECONCILED — метод завершил обработку загруженного чанка, UNAVAILABLE — чанк или измерение недоступны.
CRATE_* и PINE_* — количества подтверждённых чанков, секций, завершённых итераций ячеек,
пропусков палитры, начатых чтений и успешных join, повторов и размеров существующих очередей.
CRATE_INITIAL_CURSORS — число курсоров областей, не число всех ещё не проверенных чанков.
Величины очередей CrateChunkSurvey снимаются перед существующим tick; незавершённое чтение не блокируется.

### Размеры сохранений

Величины в байтах (B). MARKET_LIMIT_BYTES и SAFE_LIMIT_BYTES берутся из действующих констант.
Процент использования рассчитывается от последнего подготовленного размера. Размер текущего файла
до первой записи в диагностическом сеансе не читается. MARKET_PREPARED_BYTES — JSON, который готов к проверке лимита;
MARKET_HEAD_PUBLISHED_BYTES — основная запись и hash опубликованы, это ещё не обязательно commit игрока;
MARKET_MIRRORED_BYTES — успешно записана резервная копия. MARKET_WALLET_TOKENS и MARKET_USED_LOTS —
число записей в текущей памяти. SAFE_PREPARED_BYTES и SAFE_PUBLISHED_BYTES — соответственно сжатая запись
и успешно опубликованный файл, включая prepared или checkpoint в зависимости от операции.
PLAYERDATA_PREPARED_BYTES/PUBLISHED_BYTES — количество сжатых байтов существующего потока записи;
обёртка включается только при диагностике. Файлы повторно не читаются и не сериализуются.

### Сеть

`built / sent / encoded count / payload bytes` — счётчики точек инструментирования, не гарантия доставки.
SHOP, CONTRACTS, PEOPLE_FULL, PEOPLE_DELTA, FRIEND_POSITIONS, STORY, WAYPOINTS, MAP, MAP_STATUS,
INCIDENT, WAVES: считаются байты существующего кодека по разнице writerIndex.
Старые счётчики built/sent сохранены; не каждый тип имеет обе точки (например, WAVES built не инструментирован).
Для энкодеров используется atomic-epoch: reset отделяет поздние завершения старого сеанса; отключение
не ждёт завершения Netty-задач. Отчёт является наблюдаемым снимком, не атомарным срезом всех счётчиков.
Это полезная нагрузка до транспортного сжатия, не полный TCP-трафик. В integrated server часть пакетов
может не кодироваться так же, как при удалённом подключении. Размеры не содержат персональных данных.

## Накладные расходы

Таймеры используют один start/end и фиксированные long[] (около 0,5 MiB для временных окон,
плюс небольшие постоянные структуры). При выключении не вызывают nanoTime; сортировка и строки — только в отчёте.
Нет дополнительных обходов мира, каталогов или NBT. Допустимые небольшие постоянные издержки:
атомарный O(1) счётчик очереди, несколько простых счётчиков в уже существующих циклах и проверка режима.
При включении — два nanoTime на таймер, простые счётчики, обёртка потока playerdata, atomic-счётчики payload.
Измерьте overhead отдельно: одинаковая нагрузка со включённым и выключенным Performance.

## Baseline (тестовый сервер, 20–30 игроков)

1. Зафиксируйте HEAD, набор модов, JVM, Xmx, оборудование, диск, копию мира, число игроков, размеры данных.
2. Прогрейте сервер и повторите 10 минут типовой игры с Performance OFF, затем ON при сопоставимой нагрузке.
3. Для диагностического сеанса: `/utopia perf reset`, `/utopia perf on`, 10 минут активности, `/utopia perf off`, `/utopia perf report`, `/utopia perf top`.
   Сохраняйте вывод консоли средствами администратора. Сам мод файл отчёта не пишет.
4. Отдельно повторите торговлю, перемещения предметов в сейфах, контракты, массовый респавн, движение по чанкам, NPC.
5. При возможности повторите каждый сценарий трижды. Не сравнивайте разные составы мира/модов или онлайн.

### Spark (внешний мод подходящей версии для Forge 1.20.1)

- `/spark tps` и `/spark healthreport`
- `/spark profiler start --timeout 600`
- `/spark profiler start --timeout 600 --only-ticks-over 50`
- `/spark profiler start --timeout 120 --alloc` (если доступен этот режим)

Уточните параметры по автодополнению установленного Spark. Не запускайте CPU и allocation профили одновременно.
Spark может загружать профиль на внешний viewer; используйте этот режим только если это разрешено администратором.
https://spark.lucko.me/docs/Command-Usage

### JFR (JDK сервера)

В терминале машины сервера, от пользователя с доступом к процессу:

```sh
jcmd -l
jcmd PID JFR.start name=utopia settings=profile duration=10m filename=utopia-baseline.jfr
jcmd PID JFR.check
```

Замените PID. Анализируйте в JDK Mission Control: ExecutionSample, FileRead/FileWrite,
ThreadPark, JavaMonitorEnter, GC, allocation samples. Отдельно latency диска/fsync (iostat на Linux).
JFR profile добавляет overhead; выполняйте отдельным сеансом. Документация:
https://docs.oracle.com/en/java/javase/17/docs/specs/man/jcmd.html

## Шаблон сравнения (не заполнять вымышленными цифрами)

| Показатель | До | После | Сценарий / примечания |
|---|---|---|---|
| TPS / online | | | |
| Mean / p95 / p99 MSPT | | | |
| >50 / >100 / >200 ms | | | |
| SHOP_REFRESH ms/tick | | | |
| MARKET_WRITE p95 / total | | | |
| SAFE_TRANSACTION p95 / total | | | |
| SAFE_POSITION_CHECK ms/tick | | | |
| Queue peak / budget hits | | | |
| MARKET/SAFE prepared bytes | | | |
| Allocation rate / GC pauses | | | |
| Payload bytes / elapsed time | | | |

Не заявлять об ускорении до измерений. Для релиза обязательны полная Forge-сборка и
проверка в игре: on/off/reset/stop, права команд, торговля, транзакции и восстановление,
сейфы, телепортация/респавн, очереди чанков, сетевые GUI и совместимость клиента.
