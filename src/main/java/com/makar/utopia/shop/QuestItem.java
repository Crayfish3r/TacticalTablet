package com.makar.utopia.shop;

import com.makar.utopia.Utopia;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

import java.util.List;
import java.util.Locale;

/** Job IDs stay stable even when a server customizes cargo names in contracts.json. */
public enum QuestItem {
    OLD_PHOTO,
    WAREHOUSE_INVOICE("beyond"),
    ARCHIVE_KEY,
    ROUTE_SHEET,
    COURIER_TAG("missing"),
    COURIER_NOTE,
    SEALED_ENVELOPE("ties"),
    OPENED_ENVELOPE,
    FACTORY_KEYCARD,
    EVACUATION_ORDER,
    ELECTRIC_FUSE,
    INDUSTRIAL_BATTERY,
    SIGNAL_BEACON,
    OLD_RADIO,
    USB_DRIVE,
    ENCRYPTED_DRIVE,
    HARD_DRIVE,
    CIRCUIT_BOARD,
    MASTER_KEY,
    PORT_KEYCARD,
    BODYAN_PARCEL("parcel"),
    MEDICAL_PARCEL("med_box", "express"),
    MEDICAL_CASE("valuable"),
    PATIENT_RECORD,
    PATIENT_LOG,
    DEBT_NOTE("debt"),
    CLASSIFIED_DOCUMENTS("documents"),
    SMUGGLED_CARGO("road", "special"),
    SPECIAL_CASE("case", "last"),
    STASH_PACKAGE("quiet", "collector"),
    GOLD_WATCH,
    LESETSK_COIN,
    FREE_CITY_MEDAL,
    GOLD_RING,
    ANTIQUE_COMPASS,
    LESETSK_PASSPORT,
    CITY_ID,
    ARCHIVE_TAPE,
    BANK_KEY,
    BLACK_KEYCARD;

    private final List<String> jobs;
    private RegistryObject<Item> item;

    QuestItem(String... jobs) {
        this.jobs = List.of(jobs);
    }

    public static void register(DeferredRegister<Item> items) {
        for (var entry : values()) {
            String id = entry.name().toLowerCase(Locale.ROOT);
            entry.item = items.register(id, () -> StoryBook.READABLE.contains(id)
                    ? new DocumentItem(id) : new Item(new Item.Properties().stacksTo(1)));
        }
    }

    public Item item() {
        return item.get();
    }

    static ItemStack cargo(String job) {
        for (var entry : values()) {
            if (entry.jobs.contains(job)) return new ItemStack(entry.item());
        }
        // Keep the 0.2.0 item registered for existing stacks and custom jobs.
        return new ItemStack(Utopia.CONTRACT_CARGO.get());
    }
}
