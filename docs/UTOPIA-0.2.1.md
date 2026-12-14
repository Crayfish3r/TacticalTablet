# Utopia 0.2.1

Обновите JAR на сервере и клиентах одновременно. Добавлены 40 идентификаторов предметов. Править существующий contracts.json не требуется.

## Продовольствие

| Товар | Бодян | Чёрный рынок | Выкуп за 1 шт. у обоих |
|---|---:|---:|---:|
| Консервы | $2 | $4 | $1,50 |
| Галета | $0,75 за 2 | $0,75 за 1 | $0,25 |
| Энергетик | $3,50 | $7 | $3 |
| Водка | $3 | $6 | $2,50 |
| ИРП | $11 | $22 | $8,50 |

Цены до скидок за репутацию. У Бодяна галеты отпускаются парами, чтобы при расчёте в целых центах сохранить половинную цену за штуку. Три консервы и 16 галет отдельно стоят $12 на Холме и $24 на рынке. ИРП экономит $1 или $2 соответственно. Стоимость обратного выкупа консервов и ИРП снижена для предотвращения заработка на перепродаже со скидкой. Упаковка и её содержимое выкупаются за одинаковую сумму.

## Что Медик покупает у игроков

| Предмет | Выкуп за 1 шт. без износа |
|---|---:|
| Израильский бандаж | $0,50 |
| Стерильная марля | $0,10 |
| Шина SAM | $1,75 |
| Гипсовая лента | $1 |
| Хирургическая нить | $0,75 |
| Жгут CAT-7 | $0,50 |
| Аптечка NAR M-FAK | $4 |
| Меклизин | $1,25 |
| Ибупрофен | $1,25 |
| Кожный степлер | $3 |
| Физраствор | $2 |

Медик принимает только эти 11 позиций Modern Damage Control. Цена подержанного предмета пропорциональна оставшемуся числу применений, доли цента округляются вниз. Покупка у Медика осталась по прежним ценам и в тех же количествах. Сервер сверяет торговца, слот, версию предложения и состояние предмета до начисления денег.

## Предметы и текстуры

Все 40 предметов доступны в творческой вкладке «Ингредиенты» и через команду, например `/give @s utopia:warehouse_invoice`. Для сдачи нужен экземпляр с уникальной меткой, выданный самим контрактом. Уже полученные в 0.2.0 грузы сохраняют прежний внешний вид и метку. У неизвестных ID контрактов остаётся стандартный груз. Новые выдачи в 15 этапах штатного каталога используют 11 видов предметов. Прочерк означает резерв для следующих обновлений. Устройства и документы пока без интерактивных функций.

| Предмет | ID | Контракты |
|---|---|---|
| Старая фотография | `utopia:old_photo` | — |
| Складская накладная | `utopia:warehouse_invoice` | beyond |
| Ключ от архива | `utopia:archive_key` | — |
| Маршрутный лист | `utopia:route_sheet` | — |
| Жетон курьера | `utopia:courier_tag` | missing |
| Записка курьера | `utopia:courier_note` | — |
| Запечатанный конверт | `utopia:sealed_envelope` | ties |
| Вскрытый конверт | `utopia:opened_envelope` | — |
| Карта доступа Завода | `utopia:factory_keycard` | — |
| Приказ об эвакуации | `utopia:evacuation_order` | — |
| Предохранитель | `utopia:electric_fuse` | — |
| Промышленный аккумулятор | `utopia:industrial_battery` | — |
| Сигнальный маяк | `utopia:signal_beacon` | — |
| Старая радиостанция | `utopia:old_radio` | — |
| Флешка | `utopia:usb_drive` | — |
| Флешка с данными | `utopia:encrypted_drive` | — |
| Жёсткий диск | `utopia:hard_drive` | — |
| Электронная плата | `utopia:circuit_board` | — |
| Связка ключей | `utopia:master_key` | — |
| Карта доступа Порта | `utopia:port_keycard` | — |
| Посылка Бодяна | `utopia:bodyan_parcel` | parcel |
| Медицинская посылка | `utopia:medical_parcel` | med_box, express |
| Медицинский кейс | `utopia:medical_case` | valuable |
| История болезни | `utopia:patient_record` | — |
| Журнал пациентов | `utopia:patient_log` | — |
| Долговая расписка | `utopia:debt_note` | debt |
| Секретные документы | `utopia:classified_documents` | documents |
| Контрабандный груз | `utopia:smuggled_cargo` | road, special |
| Особый кейс | `utopia:special_case` | case, last |
| Содержимое тайника | `utopia:stash_package` | quiet, collector |
| Золотые часы | `utopia:gold_watch` | — |
| Серебряная монета Лесецка | `utopia:lesetsk_coin` | — |
| Памятная медаль Вольного города | `utopia:free_city_medal` | — |
| Золотой перстень | `utopia:gold_ring` | — |
| Старинный компас | `utopia:antique_compass` | — |
| Паспорт Вольного города | `utopia:lesetsk_passport` | — |
| Удостоверение сотрудника администрации | `utopia:city_id` | — |
| Архивная видеокассета | `utopia:archive_tape` | — |
| Ключ от банковской ячейки | `utopia:bank_key` | — |
| Чёрная карта доступа | `utopia:black_keycard` | — |

## Изменённые файлы

- `gradle.properties`, `docs/UTOPIA-0.2.1.md`.
- В `src/main/java/com/makar/utopia/` — `Utopia.java`, `shop/Contracts.java`, `shop/QuestItem.java`, `shop/ShopCatalog.java`, `shop/ShopMenu.java`, `shop/SupplyPrices.java`, `shop/client/ShopScreen.java`.
- В `src/main/resources/assets/utopia/` — `lang/ru_ru.json`, `lang/en_us.json`, 40 файлов `models/item/<id>.json` и 40 файлов `textures/item/quest/<id>.png`. Имена совпадают с ID из таблицы без префикса `utopia:`.
- `tools/testing/SupplyPricesProbe.java`, `tools/testing/server-rules-src/com/makar/utopia/shop/ShopCatalogProbe.java`.
