# Как добавить контент в Utopia

В IntelliJ IDEA открой каталог с `settings.gradle`, выбери Gradle JVM 17 и дождись импорта. `build.gradle` ожидает локальные JAR Tactical NPC AI 0.2.0 и TaCZ 1.20.1-1.2.0-hotfix в `../[TACZ] Military NPC/forge-addon/{build/libs,libs}`. Путь задаётся свойством Gradle `tacticalNpcProject`. Ветка разработки — `Utopia`.

## 1. Добавить обычный заказ

Для нового мира меняй `src/main/resources/defaults/utopia/contracts.json`. Для существующего — `<мир>/serverconfig/utopia/contracts.json`. Изменение шаблона в JAR не заменяет файл мира.

Пример элемента массива `jobs`. Используются существующая точка `post` и выдача обычного заказа у Дока.

```json
{
  "id":"post_check", "trader":"MEDICAL", "title":"Проверка поста",
  "brief":"Осмотри пост и вернись ко мне.", "minutes":30,
  "dollars":15, "reputation":5,
  "steps":[
    {"kind":"VISIT","target":"post","count":1,"text":"Осмотрите медпост"},
    {"kind":"TALK","target":"MEDICAL","count":1,"text":"Поговорите с Доком"}
  ]
}
```

1. Выбери уникальный ID по `[a-z][a-z0-9_]{0,31}`. Проверь `QuestType.of`, `ContractBook.withPartners` и специальные карточки. Сохраняй старые ID.
2. Укажи `HILL`, `MEDICAL` или `MARKET`. Награда `dollars` в целых долларах от 1 до 100000, `reputation` от 1 до 1000. Для предмета добавь `"reward":"utopia:energy_drink","amount":1`. Учти автоматический бонус `SupplyRules.quest`.
3. Обычный заказ имеет `chapter` 0 или пропущенное поле. Срок в формате 2 равен 15–90 минутам. При 0 или отсутствии используется `QuestType.of(id)`, новый ID по умолчанию MEDIUM на 35 минут. Чтобы изменить категорию, укажи ID в нужной ветке `QuestType.of` и пересобери клиент и сервер.
4. Ограничения — до 96 записей каталога, 128 точек, от 1 до 8 шагов, заголовок до 48 символов, описание до 180, текст шага до 80. Для `VISIT` добавляй в `points` пару вида `"my_point":{"x":125,"z":177,"radius":7}`. Игрок и выбранный блок должны находиться в зоне. Обыск начинается по Shift + ПКМ пустой рукой и длится 4 секунды.
5. Перезагрузи через `/utopia contracts reload`. Сервер отклоняет изменения активных заказов онлайн-игроков. Проверь отдельно совместимость с офлайн-игроками. В копии мира можно выдать заказ через `/utopia contracts give <игрок> post_check`. Команда `reset` меняет журнал, применяй её только для намеренного сброса конкретного заказа.

| Цель | Источник прогресса |
|---|---|
| `TALK`, `HAND` | Разговор у указанного торговца. Для HAND требуется груз из предыдущего TALK или VISIT с полем `cargo`. |
| `ZONE`, `NIGHT` | Вход в зону либо ночь на Причале. Для NIGHT укажи `*`. |
| `OPEN` | Вскрытие промышленного ящика, например `PORT` или `RED`. |
| `BUY` | Покупка указанного ID предмета. |
| `ITEM`, `TAGS` | Последний шаг, проверяется при сдаче. Для ITEM важна метка находки, для TAGS — разные владельцы и UUID смерти. |
| `GIFT`, `TABLET` | Подбор другим игроком выброшенного предмета moderndamage поблизости либо открытие планшета. |
| `FIELD` | Уникальное серверное действие. Требуется Java-обработчик. |

### Перейти со старого каталога

Файл без `format` работает как раньше. `reviseLegacy` адаптирует прежние версии заказов Бодяна, курьеров Дока, аптеки, `patients`, `patrol` и `restricted`. Имеет значение фактическая структура шагов после загрузки.

Сохрани резервную копию файла мира. Сравни его с новым шаблоном, перенеси свои точки, тексты и заказы в копию шаблона. Сверь ID, порядок, этапы, владельцев и сроки. Только после этого установи `"format": 2` в корне и проверь загрузку на копии мира. Простая смена числа не преобразует старые шаги. Для `pressure` допустимо пустое описание. У `express` прежний минимум 15 минут теперь указан явно.

Динамическую оплату `stocks` и `pharmacy` считают `BodyanRules.report` и `DocRules.payout`. Координаты бочек, встречи и крыш задают `BodyanRules`, `DocRules` и `FieldRules`. Изменение одной метки не переносит блоки мира.

## 2. Написать уникальный шаг

Пример отдельного класса для осмотра бочки. Создай заказ `barrel_check` с единственным шагом `{"kind":"FIELD","target":"*","count":1,"text":"Проверьте бочку"}`. В `points` добавь `"barrel_check":{"x":125,"z":177,"radius":4}`. Подбери координаты по реальной карте. Для обычного FIELD метка берётся по ID заказа.

```java
package com.makar.utopia.shop;

import com.makar.utopia.inventory.InventoryPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

final class BarrelCheck {
    private static final String ID = "barrel_check";

    static boolean use(ServerPlayer p, BlockPos pos, Direction face, BlockState state) {
        if (!p.isShiftKeyDown() || !p.getMainHandItem().isEmpty()
                || !state.is(Blocks.BARREL)) return false;
        var point = Contracts.book.points().get(ID);
        if (point == null || !point.contains(pos.getX(), pos.getZ())) return false;
        var run = PlayerWallet.journal(p).getCompound("active").getCompound(ID);
        if (run.isEmpty() || run.getInt("step") != 0
                || Contracts.expired(Contracts.book.find(ID), run, System.currentTimeMillis()))
            return false;
        var result = ContractMechanics.advanceField(p, ID, 0,
                TransactionService.journal(p), new InventoryPlan(p.getInventory()),
                "Бочка проверена");
        if (result.ok()) ContractMechanics.hint(p, "Вернитесь к торговцу");
        return true;
    }
}
```

Добавь `BarrelCheck::use,` в `ContractMechanics.BLOCKS` перед общим обыском `Contracts.inspect`. Порядок важен. Первый `true` завершает обработку ПКМ. При ошибке записи распознанное взаимодействие тоже поглощается. Условие цели проверяет твой обработчик, `advanceField` проверяет попытку и сохраняет шаг. Дальше работает обычная сдача. Реальный пример с выдачей предметов — `DocJobs.receive`.

### Пример личной выдачи через диалог

«Срочная заправка» (`doc_ambulance`) объявлена в `ContractBook.withPartners` и исключена из случайной выборки. В `contracts.json` дублировать её не нужно. `Conversation` показывает предложение лично у Дока от 100 репутации при наличии свободного слота и интеграции Tactical NPC с TaCZ. Заказ занимает один из трёх обычных слотов. Срок — 20 минут. КД в 3 часа записывается после сдачи, отказа, отмены и просрочки.

Координаты карты и шаги ПКМ находятся в `AmbulanceQuest`. Ключ и бутылки выдаются из существующих блоков по персональному UUID попытки. Бочка и ящик сохраняют своё содержимое. `AmbulanceBandit` отвечает за временного NPC, а `ShopCatalog` распознаёт особый жетон у трёх торговцев. Обычная сдача через `ContractSettlement.claim` для этого задания заменена проверкой трёх бутылок и репликой в диалоге. Используется `ContractOutcome.SUCCESS` без пополнения запасов.

## 3. Сделать сюжетное поручение

Для эпизода доверия возьми за образец `trust_stamp`. Добавь запись в конец `TrustStory.ALL` и ID в группу TRUST класса `QuestType`. Укажи отправителя, получателя, промежуток работы, репутацию, цель, документ и реплики. Для `Goal.OPEN` выбери существующую зону, для `SEARCH` точку из каталога, для `TRADE` торговца. Проверь `TrustTasks.location`, `scene` и `choose`. Документ должен существовать в `StoryBook.READABLE` и `story.json`. Выполни `/utopia story reload` для новых текстов и переоткрой меню.

Главная цепочка использует `DeliveryRules.Stage`, `Delivery.move`, `Delivery.choose` и `Delivery.cards`. Поле `chapter` само по себе не подключает новый сюжет. Новое состояние требует обработки срока, отмены, перехода при входе и совместимости старого NBT. Для короткого финала после сдачи достаточно `ShopMenu.epilogue`. Пример — `RefugeeQuest.ENDING`.

## 4. Добавить событие

**Мировое.** Скопируй профиль в массиве `incidents.json`, смени ID и проверь точки. Для каждого профиля нужны `title`, `owner`, `minutes`, `drop`, `center`, `area`, `npcs` и `crates`. Пары границы — X/Z, точки — X/Y/Z. Пустая граница использует Чёрный рынок. Правила количества, веса и цены находятся в `IncidentSite`. `supply` зарезервирован для `supply.json`. После перезапуска на копии мира доступны `/incident status` и `/incident start <id>`.

**Персональное.** «Последний сигнал» показывает случай, когда нужен отдельный класс. `RefugeeQuest` проверяет занятость, репутацию Дока от 100, меню, события и площадку. Предложение действует 2 минуты, принятое задание — 45 минут. Отказ по радио стоит 30 репутации. Завершение запускает трёхчасовой перерыв. Отмена уже принятой задачи и отказ по радио различаются.

Поток проходит через `CALL → SEARCH → AMBUSH → WRECK → DONE`. `RefugeeWreck` владеет площадкой и контейнерами, `RefugeeEncounter` ведёт NPC, `RefugeeLoot.matches` проверяет владельца, попытку и имя жетона. При сдаче двух жетонов Док даёт $40 и +30 репутации. После перезапуска незавершённая площадка очищается. `/utopia refugee status` показывает причины недоступности. Операторская команда `/utopia refugee call` действительно инициирует вызов и может обойти задержку.

Для нового события используй Forge events для мира и NPC. Для личного задания подключай только необходимые места по `Find Usages → RefugeeQuest` в `Contracts`, `ContractMechanics` и `ShopNetwork`. При отложенном действии сохрани UUID в момент старта и сравни с текущим через `ContractAttempt.matches`. Не считай координаты идентификатором.

## 5. Проверить работу

```powershell
.\gradlew.bat compileJava processResources
.\gradlew.bat clean build
git diff --check
```

В `tools/testing` находятся отдельные Java-программы с `main`. Gradle `test` автоматически их не запускает. Для проверок без мира укажи classpath основного модуля и рабочий каталог корня проекта. Для сцен используй отдельный выходной каталог с `tools/testing/scene-fixture/Shop.java` первым в classpath. Не включай подмену в JAR.

В копии мира проверь принятие, сдачу, второй клик, полный инвентарь, отмену, истечение, выход и повторный вход. Для объектов мира проверь выгрузку чанка и повторное использование координат. Сверь деньги, репутацию, предметы, статистику и склад по отдельности.
