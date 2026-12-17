# Карта файлов

Пути Java ниже указаны от `src/main/java/com/makar/utopia/`. Если каталог опущен, файл лежит в `shop/` и имеет расширение `.java`. Настройки шаблонов лежат в `src/main/resources/defaults/utopia/`.

| Задача | Открыть в первую очередь | Связанные файлы |
|---|---|---|
| Обычный заказ, цена, срок, точка | `contracts.json`, `ContractBook` | `ContractConfig`, `QuestType`, `Contracts` |
| Особый ПКМ или шаг FIELD | `ContractMechanics`, `DocJobs` | `BodyanJobs`, `ContractAttempt`, `ContractItems` |
| Сдача и последствия | `ContractSettlement`, `ContractOutcome` | `TransactionService`, `inventory/InventoryPlan`, `Market`, `PlayerWallet` |
| Предмет, груз, токен | `QuestItem`, `ContractItems` | `Utopia` в корне Java, `DocumentItem`, `RefugeeLoot` |
| Карточка и метка | `ContractCards`, `ContractNetwork` | `Contracts.location`, `Waypoints`, `client/ContractPanel` |
| Финальная реплика | `Conversation`, `ShopMenu` | `RefugeeQuest.ENDING`, `ShopNetwork` |
| Основной сюжет | `Delivery`, `DeliveryRules`, `delivery.json` | `Conversation`, `StoryBook`, `story.json` |
| Личное поручение | `TrustStory`, `TrustTasks` | `QuestType`, `Conversation`, `StoryService` |
| Партия или альтернативная сдача | `BodyanJobs`, `BodyanRules`, `StockBatch` | `Shipment`, `crate/CrateChunkSurvey`, `crate/PineCrate` |
| Заказы Дока | `DocJobs`, `DocRules` | `ContractCards`, `ContractSettlement` |
| «Срочная заправка» | `AmbulanceQuest`, `boundary/AmbulanceBandit` | `ContractBook.AMBULANCE`, `Conversation`, `JailDoor`, `ShopCatalog` |
| «Последний сигнал» | `RefugeeQuest`, `RefugeeWreck` | `RefugeeLoot`, `boundary/RefugeeEncounter`, `shop/client/RefugeeRadioClient`, `crate/DeathCrateEntity` |
| Сигналы и антенны | `FieldWork`, `FieldRules`, `Antennas` | `FieldBlock`, `AntennaStore`, `FieldLoot`, `field-stock.json` |
| Мировой инцидент | `incidents.json`, `supply.json` | `boundary/Incidents`, `boundary/IncidentSite`, `boundary/IncidentMobs` |
| Защита и сохранения | `network/RequestLimits`, `MarketStore` | `persistence/DurableFiles`, `MarketRules`, `Performance` в корне Java |

В IntelliJ удобно начать с поиска класса по имени и `Find Usages` для нужного метода. Для браузерной модели приложи исходники из соответствующей строки, фактический конфиг и [контекст](AI_CONTEXT.md). Примеры автономных проверок лежат в `tools/testing/` вне production-исходников.
