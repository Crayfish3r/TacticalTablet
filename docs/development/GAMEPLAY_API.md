# Серверный API контента

Версия 0.5.4. Методы ниже доступны из пакета `com.makar.utopia.shop`. В таблицах у статических методов указан класс. `Job`, `Step`, `Point` и `Progress` вложены в `ContractBook`. `Result` и `Reward` вложены в `TransactionService`.

## Экономика

| Сигнатура | Назначение |
|---|---|
| `CompoundTag TransactionService.journal(ServerPlayer player)` | Рабочая копия журнала. `PlayerWallet.journal(player)` возвращает состояние для чтения. |
| `long TransactionService.balance(ServerPlayer player)` | Баланс в центах. |
| `int TransactionService.reputation(CompoundTag journal, String trader, int delta)` | Изменяет копию, возвращает новое значение в пределах 0…Integer.MAX_VALUE. Используй `station.name()`. |
| `Reward TransactionService.reward(InventoryPlan plan, String itemId, int count)` | Планирует предмет. Возможны `PLANNED`, `MISSING_ITEM`, `NO_SPACE`, `INVALID_COUNT`. |
| `Result TransactionService.progress(ServerPlayer player, CompoundTag journal, InventoryPlan plan, String notice)` | Сохраняет прогресс с прежним балансом. |
| `Result TransactionService.progress(ServerPlayer player, CompoundTag journal, InventoryPlan plan, long cents, String notice)` | `cents` — итоговый баланс. После успеха обновляются инвентарь, открытое меню и доска. |
| `Result TransactionService.finish(ServerPlayer player, CompoundTag journal, InventoryPlan plan, long cents, String id, ContractOutcome outcome, long now, String notice)` | Закрывает предварительно проверенный заказ из `active`. Проверяет попытку, срок и повтор. Условия цели и расход предметов проверяет вызывающий код. |

`Result.ok()` истинно только для `COMMITTED`. Отказы — `BUSY`, `WALLET_UNAVAILABLE`, `INVALID_DATA`, `BALANCE_LIMIT`, `CONFLICT`, `MARKET_WRITE_FAILED`, `PLAYER_WRITE_FAILED`, `ANTENNA_WRITE_FAILED`. Повторно считывай актуальное состояние перед новой попыткой.

Пример из сдачи «Последнего сигнала» в сокращённом виде. До этого места `RefugeeQuest.claim` проверяет меню Дока, фазу WRECK, срок, площадку и два разных слота жетонов владельца с UUID попытки. `r` получен из `next`.

```java
long balance = TransactionService.balance(p);
if (balance > Long.MAX_VALUE - 4000L) return;
var plan = new InventoryPlan(p.getInventory());
plan.set(a, ItemStack.EMPTY);
plan.set(b, ItemStack.EMPTY);
TransactionService.reputation(next, "MEDICAL", 30);
r.putString("phase", "DONE");
r.putLong("next", now + COOLDOWN);
if (ID.equals(next.getString("track"))) next.remove("track");
var result = TransactionService.progress(p, next, plan, balance + 4000L,
        "Последний сигнал • $40 • +30 реп.");
if (!result.ok()) return;
// Очистка площадки и финальные реплики разрешены после commit.
```

`InventoryPlan` находится в `com.makar.utopia.inventory`. `boolean add(ItemStack item)` учитывает уже запланированные слоты. `void set(int slot, ItemStack stack)` задаёт итог слота. При недостающем месте отбрасывай весь план, если награда неделима. Не вызывай `apply()` перед транзакцией.

## Прогресс, предметы и UI

| Сигнатура | Как применять |
|---|---|
| `Job ContractBook.find(String id)` | Метод экземпляра `Contracts.book`. Отсутствующий ID даёт `null`. |
| `Progress Job.advance(Progress before, Kind event, String key, int amount)` | Чистый расчёт шага. Сохранение выполняется отдельно. |
| `boolean Contracts.eligible(ServerPlayer p)` | Живой игрок с контрактной сессией в Лесецке вне spectator. |
| `boolean Contracts.expired(Job j, CompoundTag run, long now)` | Проверяет срок, корректность шага и правила эфира. `now` в миллисекундах Unix. |
| `UUID ContractAttempt.ensure(CompoundTag run)` | При создании попытки. Для проверки чужой записи используй `boolean ContractAttempt.matches(CompoundTag run, UUID expected)`. |
| `boolean ContractItems.issue(InventoryPlan plan, CompoundTag run, ItemStack cargo)` | Помечает новый груз уникальным токеном и планирует выдачу. |
| `boolean ContractItems.matches(ItemStack stack, CompoundTag run)` | Сверяет токен. Тип предмета и владельца по правилам задания проверяй отдельно. |
| `boolean ContractItems.consumeCargo(ServerPlayer p, CompoundTag run, InventoryPlan plan)` | С `null` только проверяет наличие. Без токена в run возвращает true, так как обязательного груза нет. |
| `void Contracts.markFound(ItemStack stack)` | Ставит признак добычи `UtopiaFound` для целей ITEM. |
| `Result ContractMechanics.advanceField(ServerPlayer player, String id, int step, CompoundTag journal, InventoryPlan plan, String notice)` | Проверяет текущий FIELD, попытку, груз, срок. Продвигает одну цель и сохраняет. Повторный commit не нужен. |
| `int ContractMechanics.personalSlots(CompoundTag journal)` | Занятые слоты, включая активный «Последний сигнал» и исключая общий эфир. |
| `void ContractMechanics.toggleTracking(CompoundTag journal, String id)` | Меняет копию журнала после проверки карты и ревизии. |
| `Point Contracts.location(String key)` | Координаты торговца либо точка из каталога. Для неизвестной точки возвращается `null`. |
| `void ContractMechanics.hint(ServerPlayer player, String text)` | Короткое сообщение над панелью. |
| `void ShopMenu.epilogue(Shop.Station station, List<Conversation.Line> lines)` | Метод открытого меню. Реплики после награды, без повторных выплат. |

Пример финала для открытого `menu` после подтверждения операции.

```java
menu.epilogue(Shop.Station.MEDICAL, List.of(
    new Conversation.Line("Пломба цела?", "Проверь сам."),
    new Conversation.Line("Всё на месте. Спасибо.", "Увидимся.")));
```

`Conversation.choose` сверяет меню, сессию и ревизию. Финальная реплика закрывает меню. Ограничения сети — речь до 600 символов, ответ до 64, уведомление доски до 160, строка шага до 128.
