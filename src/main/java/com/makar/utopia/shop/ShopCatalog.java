package com.makar.utopia.shop;

import com.makar.utopia.compat.FracturePointKevlar;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

final class ShopCatalog {
    private static final ResourceLocation GUNPOWDER=ResourceLocation.fromNamespaceAndPath("minecraft","gunpowder");
    private static final List<String> ATTACHMENT_SLOTS =
            List.of("SCOPE", "MUZZLE", "STOCK", "GRIP", "LASER", "EXTENDED_MAG");

    private record GunSetup(String mode, int rounds, boolean chamber, Map<String, String> oem, List<String> emptySlots) { }

    record Product(ShopMenu.Category category, ResourceLocation itemId, String variant, GunSetup gun,
                   int quantity, long buyCents, long sellCents) {
        boolean buybackOnly() { return itemId.equals(GUNPOWDER) || TradeBalance.nonResale(itemId.toString()); }
        boolean plate() { return FracturePointKevlar.plate(itemId); }
        boolean paired() { return plate() || itemId.toString().equals("utopia:crowbar") || TradeCondition.battery(itemId); }

        private String variantTag() {
            return switch (category) {
                case WEAPONS -> "GunId";
                case ATTACHMENTS -> "AttachmentId";
                case AMMO -> "AmmoId";
                default -> "";
            };
        }

        boolean matches(ItemStack stack, ResourceLocation item) {
            if (!itemId.equals(item) || stack.hasTag() && stack.getTag().hasUUID(DocRules.KEY)) return false;
            CompoundTag tag = stack.getTag();
            return variant.isEmpty() || (tag != null && variant.equals(tag.getString(variantTag())));
        }

        Product resale(long price) {
            return new Product(category,itemId,variant,gun,quantity,price,sellCents);
        }

        boolean addition() { return ADDITIONS.contains(this); }

        boolean available() {
            if (variant.isEmpty()) return true;
            try { return Variants.present(this); }
            catch (RuntimeException | LinkageError unavailable) { return false; }
        }

        ItemStack newStack() {
            if (!available()) return ItemStack.EMPTY;
            var supplied=addition()?ItemStack.EMPTY:FieldLoot.preset(this);
            if (!supplied.isEmpty()) {
                // The old AK preset included two removable parts. Generic stock is bare.
                if (gun!=null) {
                    var data=supplied.getOrCreateTag();
                    for (String slot:ATTACHMENT_SLOTS) {
                        var part=data.getCompound("Attachment"+slot).getCompound("tag");
                        String expected=gun.oem().get(slot);
                        if (expected==null || !expected.equals(part.getString("AttachmentId"))
                                || !part.getBoolean("VirtualOemAttachment")) data.remove("Attachment"+slot);
                    }
                    data.putInt("GunCurrentAmmoCount",0);
                    data.putBoolean("HasBulletInBarrel",false);
                }
                return supplied;
            }
            var item = ForgeRegistries.ITEMS.getValue(itemId);
            if (item == null || item == Items.AIR) return ItemStack.EMPTY;
            var stack = new ItemStack(item, quantity);
            if (!variant.isEmpty()) {
                var data = stack.getOrCreateTag();
                data.putString(variantTag(), variant);
                if (gun != null) {
                    data.putString("GunFireMode", gun.mode());
                    data.putInt("GunCurrentAmmoCount", 0);
                    data.putBoolean("HasBulletInBarrel", false);
                    for (String slot : gun.emptySlots()) {
                        var empty = new CompoundTag();
                        empty.putString("id", "minecraft:air");
                        empty.putByte("Count", (byte) 0);
                        data.put("Attachment" + slot, empty);
                    }
                    gun.oem().forEach((slot, variant) -> {
                        var part = new CompoundTag();
                        part.putString("id", "tacz:attachment");
                        part.putByte("Count", (byte) 1);
                        var tag = new CompoundTag();
                        tag.putString("AttachmentId", variant);
                        tag.putBoolean("VirtualOemAttachment", true);
                        part.put("tag", tag);
                        data.put("Attachment" + slot, part);
                    });
                }
            }
            if (plate() && !FracturePointKevlar.full(stack)) return ItemStack.EMPTY;
            if (!TradeCondition.prepareNew(stack)) return ItemStack.EMPTY;
            return stack;
        }
    }

    // Resolve the optional TaCZ API only when inspecting a variant on the server.
    private static final class Variants {
        static boolean present(Product product) {
            var id=ResourceLocation.tryParse(product.variant);
            if (id==null) return false;
            return switch (product.category) {
                case WEAPONS -> com.tacz.guns.api.TimelessAPI.getCommonGunIndex(id).isPresent()
                        && product.gun.oem.values().stream().allMatch(part ->
                                com.tacz.guns.api.TimelessAPI.getCommonAttachmentIndex(ResourceLocation.tryParse(part)).isPresent());
                case AMMO -> com.tacz.guns.api.TimelessAPI.getCommonAmmoIndex(id).isPresent();
                case ATTACHMENTS -> com.tacz.guns.api.TimelessAPI.getCommonAttachmentIndex(id).isPresent();
                default -> false;
            };
        }
    }

    private static final List<Product> PRODUCTS = List.of(
            gun("uzi", "AUTO", true, 6000, 3600),
            gun("m1897", "AUTO", false, 7500, 4600),
            gun("db_short", "BURST", false, 4000, 2400),
            gun("db_long", "SEMI", false, 5000, 3000),
            gun("m870", "SEMI", false, 6800, 4200),
            gun("m700", "SEMI", false, 10000, 6000),
            gun("kar98", "SEMI", false, 9000, 5400),
            gun("hk_mp5a5", "AUTO", true, 8500, 5100),
            gun("tec_9", "AUTO", false, 5800, 3200),
            gun("taurus943", "SEMI", false, 5100, 2800),
            gun("glock_17", "SEMI", false, 6400, 3600),
            gun("cz75", "AUTO", false, 6200, 3300),
            gun("m1866", "AUTO", false, 7600, 3900),
            gun("ak47",new GunSetup("AUTO",0,false,Map.of("STOCK","tacz:oem_stock_tactical"),
                    List.of()),12800,5500),
            gear("utopia:player_safe",20000,0),
            gear("utopia:portable_signal_antenna",900,300),
            gear("utopia:master_key",1600,600),
            gun("aa12", "SEMI", false, 0, 4800),
            attachment("sight_okp7", 1800, 1000),
            attachment("sight_pk06_pistol", 1500, 850),
            attachment("sight_rmr_dot", 1600, 900),
            attachment("sight_fastfire_pistol", 1300, 700),
            attachment("sight_deltapoint_rifle", 1600, 900),
            attachment("sight_1p87", 1900, 1100),
            attachment("sight_deltapoint_pistol", 1300, 700),
            attachment("sight_t1", 1500, 850),
            attachment("sight_t2", 1700, 950),
            attachment("sight_coyote", 1600, 900),
            attachment("sight_sro_dot", 1400, 800),
            attachment("light_extended_mag_1", 0, 1000),
            attachment("shotgun_extended_mag_1", 0, 1200),
            ammo("9mm", 30, 900, 16),
            ammo("12g", 12, 600, 25),
            ammo("30_06", 10, 850, 35),
            ammo("792x57", 10, 800, 32),
            ammo("45acp", 24, 1100, 22),
            ammo("22wmr", 24, 800, 14),
            ammo("762x39", 30, 2400, 42),
            gear("minecraft:gunpowder", 0, 10),
            gear("fracturepoint:woven_kevlar", 0, 550),
            gear("utopia:crowbar", 500, 300),
            gear("packengine:fracturepoint_balaclava_eyes_mouth", 1400, 650),
            gear("fracturepoint:nvg_battery", 500, 220),
            gear("fracturepoint:simple_nvg_goggles", 9500, 4900),
            gear("packengine:fracturepoint_ratnik_helmet", 5500, 2800),
            gear("packengine:fracturepoint_balaclava_open_face", 1200, 550),
            gear("packengine:fracturepoint_balaclava_eye_slit", 1400, 650),
            gear("packengine:fracturepoint_ratnik_crew_vest", 7800, 4300),
            gear(FracturePointKevlar.ITEM.toString(), 3200, 1600),
            gear("packengine:fracturepoint_ratnik_6sh72", 4500, 2375),
            gear("packengine:fracturepoint_propital", 2200, 1000),
            gear("packengine:fracturepoint_cure", 3000, 1400));

    private static final List<Product> MEDICAL = supplies(SupplyPrices.MEDICINE, ShopMenu.Category.GEAR, "moderndamage:");
    private static final List<Product> HILL_FOOD = supplies(SupplyPrices.HILL_FOOD, ShopMenu.Category.FOOD, "utopia:");
    private static final List<Product> MARKET_FOOD = supplies(SupplyPrices.MARKET_FOOD, ShopMenu.Category.FOOD, "utopia:");

    private static final List<Product> BLACK_MARKET = List.of(
            gear("utopia:player_safe",30000,0),
            gear("utopia:portable_signal_antenna",900,300),
            gear("utopia:master_key",1600,600),
            attachment("scope_reap_ir",12000,5500),
            attachment("scope_standard_8x",6500,3000),
            attachment("scope_mk5hd",8500,3900),
            gun("mrad","SEMI",false,28000,13500),
            gun("scar_l", new GunSetup("AUTO", 30, true,
                    Map.of("GRIP", "tacz:oem_grip_cover", "LASER", "tacz:oem_side_cover"), List.of()), 18000, 10800),
            gun("ak74m", new GunSetup("AUTO", 0, false, Map.of(), List.of("MUZZLE", "SCOPE", "STOCK")), 16500, 9900),
            gun("fn_fal", "SEMI", false, 21000, 12600),
            gun("vector45", new GunSetup("AUTO", 0, false,
                    Map.of("STOCK", "tacz:oem_stock_light"), List.of()), 18500, 11100),
            gun("ai_awp", "SEMI", false, 30000, 18000),
            ammo("545x39", 60, 4500, 45),
            ammo("308", 48, 7000, 85),
            ammo("556x45", 60, 5400, 55),
            ammo("338", 30, 9000, 180),
            gear("packengine:fracturepoint_ghillie_boots_acacia", 3800, 1900),
            attachment("sniper_extended_mag_2", 5200, 2900),
            attachment("shotgun_extended_mag_2", 5500, 3100),
            attachment("extended_mag_2", 4800, 2700),
            attachment("ammo_mod_hp", 4200, 2300),
            plate("fracturepoint_polyethylene_plate_level_iii", 4800, 2400),
            plate("fracturepoint_ceramic_plate_level_iv", 7600, 3800),
            attachment("muzzle_brake_mastiff_sg", 3600, 2000),
            attachment("muzzle_brake_cthulhu", 3900, 2150),
            attachment("muzzle_silencer_phantom_s1", 5500, 3100),
            attachment("sight_deltapoint_rifle", 1600, 900),
            attachment("sight_infitac_fmp13", 3700, 2000),
            attachment("sight_acro_pistol", 2600, 1450),
            attachment("scope_acog_ta31", 4900, 2700),
            attachment("sight_apm4s", 2900, 1600),
            attachment("scope_qmk152", 4400, 2450),
            attachment("scope_retro_2x", 3400, 1900),
            attachment("scope_c79", 4500, 2500),
            attachment("scope_contender", 4200, 2300),
            attachment("grip_osovets_black", 2300, 1250),
            attachment("grip_td", 2400, 1300),
            attachment("grip_cobra", 2400, 1300),
            attachment("grip_magpul_afg_2", 2550, 1400),
            attachment("grip_se_5", 2600, 1450),
            attachment("grip_troy", 2650, 1450),
            attachment("grip_vertical_talon", 2550, 1400),
            attachment("grip_magpul_afg", 2500, 1350),
            attachment("grip_rk6", 2600, 1450));

    private static final List<Product> HILL_ADDITIONS = List.of(
            gun("springfield1873", new GunSetup("SEMI",0,false,Map.of(),List.of()), 7200, 4200),
            gun("m1911", new GunSetup("SEMI",0,false,Map.of(),List.of()), 5200, 3000),
            gun("b93r", new GunSetup("BURST",0,false,Map.of(),List.of()), 7200, 3900),
            gun("hk_mk23", new GunSetup("SEMI",0,false,Map.of(),List.of()), 6800, 3700),
            gun("m9a4", new GunSetup("SEMI",0,false,Map.of(),List.of()), 6500, 3600),
            gun("p320", new GunSetup("SEMI",0,false,Map.of(),List.of()), 6300, 3500),
            gun("ump45", new GunSetup("AUTO",0,false,Map.of(),List.of()), 9200, 5200),
            gun("spas_12", new GunSetup("SEMI",0,false,Map.of(),List.of("STOCK")), 9000, 5000),
            ammo("45_70", 12, 1000, 45),
            ammo("357mag", 20, 800, 22),
            ammo("762x25", 30, 800, 15),
            attachment("laser_peq6", 1800, 950),
            attachment("laser_compact", 1400, 750),
            attachment("laser_nightstick", 1600, 850),
            attachment("ammo_mod_slug", 2800, 1400),
            gear("packengine:fracturepoint_insurgency_shturmovik_helmet", 5800, 2900),
            gear("packengine:fracturepoint_insurgency_shturmovik_chestplate", 8600, 4300),
            gear("packengine:fracturepoint_insurgency_shturmovik_backpack", 5200, 2600),
            gear("packengine:fracturepoint_soviet_boots", 2500, 1250),
            gear("flashlightmod:battery",300,120),
            gear("flashieratmosphere:old_flashlight",1400,650),
            gear("flashieratmosphere:signal_flashlight",2400,1100));
    private static final List<Product> MARKET_ADDITIONS = List.of(
            gun("svd", new GunSetup("SEMI",0,false,Map.of("SCOPE","tacz:scope_pso_1"),List.of()), 19000, 10500),
            gun("hm50b", new GunSetup("SEMI",0,false,Map.of("STOCK","tacz:stock_psg"),List.of()), 34000, 17000),
            gun("m95", new GunSetup("SEMI",0,false,Map.of(),List.of()), 42000, 21000),
            gun("m4a1", new GunSetup("AUTO",0,false,Map.of("STOCK","tacz:oem_stock_tactical"),List.of("SCOPE","LASER","GRIP")), 16500, 9200),
            gun("qbz_95", new GunSetup("AUTO",0,false,Map.of(),List.of()), 15000, 8200),
            gun("hcar", new GunSetup("AUTO",0,false,Map.of("STOCK","tacz:stock_heavy_ctr"),List.of()), 23500, 12500),
            gun("g36k", new GunSetup("AUTO",0,false,Map.of(),List.of()), 15800, 8700),
            gun("aug", new GunSetup("AUTO",0,false,Map.of(),List.of("SCOPE")), 17000, 9400),
            gun("scar_h", new GunSetup("SEMI",0,false,Map.of("LASER","tacz:oem_side_cover","GRIP","tacz:oem_grip_cover"),List.of()), 24500, 13000),
            gun("ak12", new GunSetup("AUTO",0,false,Map.of(),List.of()), 18500, 10000),
            gun("urgi", new GunSetup("AUTO",0,false,Map.of("STOCK","tacz:oem_stock_tactical"),List.of()), 22000, 11800),
            gun("hk_mp7a1", new GunSetup("AUTO",0,false,Map.of("STOCK","tacz:oem_stock_unfolded"),List.of()), 14500, 8000),
            gun("p90", new GunSetup("AUTO",0,false,Map.of("SCOPE","tacz:sight_p90"),List.of()), 15500, 8500),
            gun("pkm", new GunSetup("AUTO",0,false,Map.of(),List.of()), 29000, 15000),
            gun("fn_evolys", new GunSetup("AUTO",0,false,Map.of(),List.of()), 37000, 18500),
            gun("m249", new GunSetup("AUTO",0,false,Map.of(),List.of()), 30000, 15500),
            gun("rpk", new GunSetup("AUTO",0,false,Map.of("STOCK","tacz:oem_stock_heavy"),List.of()), 19500, 10500),
            gun("m1014", new GunSetup("SEMI",0,false,Map.of(),List.of()), 12000, 6700),
            ammo("500mag", 12, 1500, 65),
            ammo("50ae", 12, 1200, 50),
            ammo("762x54", 20, 1800, 60),
            ammo("50bmg", 10, 3500, 150),
            ammo("57x28", 40, 2400, 38),
            ammo("46x30", 40, 2200, 40),
            ammo("58x42", 40, 2500, 42),
            attachment("laser_ngal", 3200, 1700),
            attachment("laser_lopro", 2700, 1400),
            attachment("extended_mag_3", 8500, 4400),
            attachment("light_extended_mag_3", 6800, 3500),
            attachment("shotgun_extended_mag_3", 8800, 4500),
            attachment("sniper_extended_mag_3", 9500, 4800),
            attachment("ammo_mod_overpressure_recoil", 4800, 2500),
            attachment("ammo_mod_fmj", 4500, 2300),
            attachment("ammo_mod_i", 6500, 3200),
            gear("packengine:fracturepoint_iz_leggings_urban", 4800, 2400),
            gear("packengine:fracturepoint_iz_uniform_urban", 6800, 3400),
            gear("packengine:fracturepoint_iz_machine_gunner_helmet_urban", 9500, 4700),
            gear("packengine:fracturepoint_iz_backpack_urban", 7200, 3600),
            gear("packengine:fracturepoint_iz_chestplate_urban", 11500, 5700),
            gear("packengine:fracturepoint_iz_machine_gunner_chestplate_urban", 14500, 7200),
            gear("packengine:fracturepoint_ghillie_leggings_spruce", 5000, 2500),
            gear("packengine:fracturepoint_ghillie_uniform_spruce", 7000, 3500),
            gear("packengine:fracturepoint_ghillie_chestplate_spruce", 9200, 4600),
            gear("packengine:fracturepoint_ghillie_helmet_spruce", 4600, 2300),
            gear("packengine:fracturepoint_ghillie_boots_spruce", 4000, 2000),
            gear("packengine:fracturepoint_insurgency_commander_helmet", 8200, 4100),
            gear("packengine:fracturepoint_insurgency_commander_chestplate", 12500, 6200),
            gear("packengine:fracturepoint_insurgency_commander_shoulderpads", 4500, 2200),
            gear("packengine:fracturepoint_insurgency_commander_boots", 4900, 2400),
            gear("fracturepoint:digital_goggles", 15000, 7500),
            gear("fracturepoint:thermal_goggles", 35000, 17500),
            gear("fracturepoint:thermal_white_goggles", 39000, 19500),
            ammo("357mag",20,1400,28),
            gear("flashlightmod:battery",300,120),
            gear("flashieratmosphere:tactical_flashlight",7500,3400),
            gear("flashieratmosphere:engineering_flashlight",6000,2800),
            gear("flashieratmosphere:search_flashlight",9000,4200));
    private static final java.util.Set<Product> ADDITIONS = Stream.concat(HILL_ADDITIONS.stream(),MARKET_ADDITIONS.stream())
            .collect(java.util.stream.Collectors.toUnmodifiableSet());

    private static final Product TRAINER_TOKEN=gear("utopia:trainer_token",5500,3000);
    private static final List<Product> FOUND = List.of(
            gun("m16a4", "BURST", false, 0, 6500),
            gun("deagle", "SEMI", false, 0, 4400),
            gun("deagle_golden", "SEMI", false, 0, 10000),
            gun("taurus500", "SEMI", false, 0, 7500),
            attachment("grip_vertical_ranger",0,1200),
            attachment("sight_fastfire_rifle",1800,700),
            attachment("muzzle_brake_cyclone_d2",2400,1000),
            gear("packengine:fracturepoint_ghillie_leggings_acacia",0,3500),
            gear("packengine:fracturepoint_ghillie_uniform_acacia",0,4200),
            gear("packengine:fracturepoint_ghillie_chestplate_acacia",0,5500),
            gear("packengine:fracturepoint_ghillie_helmet_acacia",0,3000),
            gear("packengine:fracturepoint_rys_t_black_helmet",0,5500),
            gear("packengine:fracturepoint_rys_t_camo_helmet",0,5800),
            gear("packengine:fracturepoint_rys_t_olive_helmet",0,5500),
            gear("packengine:fracturepoint_ratnik_chestplate_variant",0,5800),
            gear("packengine:fracturepoint_ratnik_backpack",0,3400),
            gear("packengine:fracturepoint_ratnik_chestplate",0,5000),
            gear("packengine:fracturepoint_killa_helmet",0,9800),
            gear("packengine:fracturepoint_tagilla_helmet",0,9000),
            gear("packengine:fracturepoint_fsb_vkpo_cap",0,1000),
            gear("packengine:fracturepoint_fsb_panama",0,1200),
            gear("packengine:fracturepoint_squad_lider_ru_backpack",0,4800),
            gear("packengine:fracturepoint_nato_sqad_leader_backpack",0,5200),
            gear("packengine:fracturepoint_soviet_soldier_chestplate",0,3000),
            gear("packengine:fracturepoint_soviet_officer_chestplate",0,3200),
            gear("packengine:fracturepoint_soviet_officer_helmet",0,2400),
            gear("fracturepoint:backpack_upgrade_tier2",0,2800),
            gear("fracturepoint:backpack_upgrade_tier3",0,5500),
            gear("parcool:grappling_hook",0,2500),
            plate("fracturepoint_steel_plate_level_iii",0,2800),
            plate("fracturepoint_composite_plate_level_iv",0,6000),
            gear("utopia:electric_fuse",0,600),
            gear("utopia:industrial_battery",0,1200),
            gear("utopia:circuit_board",0,1000),
            gear("utopia:gold_watch",0,2500),
            gear("utopia:gold_ring",0,1800),
            gear("utopia:antique_compass",0,1400),
            gear("utopia:free_city_medal",0,2000));
    private static final List<Product> SELLABLE = Stream.of(PRODUCTS, BLACK_MARKET, MARKET_FOOD, HILL_ADDITIONS, MARKET_ADDITIONS, FOUND,
            List.of(TRAINER_TOKEN)).flatMap(List::stream).distinct().toList();

    private static final Product AMBUSH_TAG=gear("utopia:looter_tag",0,TrophyPrices.BANDIT);
    private static final List<Product> TROPHIES=List.of(AMBUSH_TAG,
            gear("utopia:raider_tag",0,TrophyPrices.BANDIT), gear("utopia:north_tag",0,TrophyPrices.BANDIT),
            gear("utopia:pier_guard_tag",0,TrophyPrices.PIER), gear("utopia:factory_guard_tag",0,TrophyPrices.FACTORY));
    private static List<Product> withTags(List<Product> products) {
        return Stream.concat(products.stream(), TROPHIES.stream()).toList();
    }
    private static final List<Product> HILL_SALES = withTags(SELLABLE);
    private static final List<Product> DOC_SALES = withTags(MEDICAL);
    private static final List<Product> MARKET_SALES = withTags(SELLABLE);
    private static final Map<ResourceLocation,List<Product>> HILL_BY_ITEM=ShopReadIndex.ordered(HILL_SALES,Product::itemId);
    private static final Map<ResourceLocation,List<Product>> DOC_BY_ITEM=ShopReadIndex.ordered(DOC_SALES,Product::itemId);
    private static final Map<ResourceLocation,List<Product>> MARKET_BY_ITEM=ShopReadIndex.ordered(MARKET_SALES,Product::itemId);

    private static List<Product> accepted(Shop.Station station,ResourceLocation id) {
        if (id==null) return List.of();
        return switch (station) {
            case HILL -> HILL_BY_ITEM.getOrDefault(id,List.of());
            case MEDICAL -> DOC_BY_ITEM.getOrDefault(id,List.of());
            case MARKET -> MARKET_BY_ITEM.getOrDefault(id,List.of());
            case EDIK -> List.of();
        };
    }

    static boolean ambushTag(Shop.Station station,ItemStack stack) {
        return station!=Shop.Station.EDIK && stack.hasTag()
                && (stack.getTag().hasUUID(AmbulanceQuest.BANDIT_TAG) || stack.getTag().hasUUID(com.makar.utopia.boundary.PatrolBandits.TOKEN)
                    || stack.getTag().hasUUID(com.makar.utopia.boundary.HospitalBandits.TOKEN))
                && AMBUSH_TAG.matches(stack,ForgeRegistries.ITEMS.getKey(stack.getItem()));
    }

    record Quote(long cents, boolean gun, ShopMenu.Result restriction) { }

    private ShopCatalog() { }

    static List<Product> purchases() {
        return purchases(Shop.Station.HILL);
    }

    static List<Product> purchases(Shop.Station station) {
        Stream<Product> stock = switch (station) {
            case HILL -> Stream.concat(PRODUCTS.stream(), HILL_FOOD.stream());
            case MEDICAL -> MEDICAL.stream();
            case MARKET -> Stream.concat(Stream.concat(BLACK_MARKET.stream(), MARKET_FOOD.stream()),
                    Stream.of(TRAINER_TOKEN));
            case EDIK -> Stream.empty();
        };
        if (station==Shop.Station.HILL) stock=Stream.concat(stock,HILL_ADDITIONS.stream());
        if (station==Shop.Station.MARKET) stock=Stream.concat(stock,MARKET_ADDITIONS.stream());
        return stock.filter(product -> !product.buybackOnly() && product.buyCents > 0 && !product.newStack().isEmpty()).toList();
    }

    static Quote quote(ItemStack stack) {
        return quote(Shop.Station.HILL, stack);
    }

    static List<Product> special(Shop.Station station) {
        if (station==Shop.Station.EDIK) return List.of();
        var extra=switch(station) {
            case HILL -> product(ShopMenu.Category.FOOD,"utopia:canned_salo","",null,3,550,150);
            case MEDICAL -> product(ShopMenu.Category.GEAR,"moderndamage:israeli_bandage","",null,6,550,50);
            case MARKET -> gear("utopia:crowbar",550,300);
            case EDIK -> throw new IllegalArgumentException("Edik does not sell items");
        };
        var list=new java.util.ArrayList<>(purchases(station));
        if (!extra.newStack().isEmpty()) list.add(extra);
        return List.copyOf(list);
    }

    static List<Product> accepted(Shop.Station station) {
        return switch (station) {
            case HILL -> HILL_SALES;
            case MEDICAL -> DOC_SALES;
            case MARKET -> MARKET_SALES;
            case EDIK -> List.of();
        };
    }

    static Quote quote(Shop.Station station, ItemStack stack) {
        if (stack.isEmpty() || com.makar.utopia.survival.Supplies.starter(stack) || StoryRework.bound(stack) || HillContracts.bound(stack) || SupplyContracts.bound(stack)
                || UsedItems.bound(stack) || com.makar.utopia.survival.Supplies.halfBar(stack)) return null;
        if (ambushTag(station,stack)) return new Quote(AMBUSH_TAG.sellCents(),false,ShopMenu.Result.NONE);
        ResourceLocation item = ForgeRegistries.ITEMS.getKey(stack.getItem());
        for (Product product : accepted(station,item)) {
            if (!product.matches(stack, item)) continue;
            if (!product.available()) return null;
            long cents = TradeCondition.bid(product,stack);
            boolean gun = product.category == ShopMenu.Category.WEAPONS;
            ShopMenu.Result restriction = ShopMenu.Result.NONE;
            // Valid installed player attachments are kept in the exact secondary lot.
            if (gun && (attachmentStatus(product,stack)<0 || pricedAttachments(product,stack)==null)) {
                restriction = ShopMenu.Result.REMOVE_ATTACHMENTS;
            } else if ((product.category == ShopMenu.Category.GEAR || product.plate())
                    && (product.itemId.getNamespace().equals("packengine") || product.itemId.getNamespace().equals("fracturepoint"))
                    && hasGearContents(stack)) {
                restriction = ShopMenu.Result.EMPTY_GEAR;
            } else if (cents <= 0) restriction = ShopMenu.Result.NO_VALUE;
            return new Quote(cents, gun, restriction);
        }
        return null;
    }

    static Product match(Shop.Station station,ItemStack stack) {
        if (ambushTag(station,stack)) return AMBUSH_TAG;
        var id=ForgeRegistries.ITEMS.getKey(stack.getItem());
        for (var product:accepted(station,id)) if (product.matches(stack,id)) return product;
        return null;
    }

    /** -1 malformed/unavailable attachment, 0 bare/OEM, 1 player attachment. */
    static int attachmentStatus(Product product,ItemStack stack) {
        if (product.gun()==null || stack.getTag()==null) return -1;
        var gun=stack.getTag();
        boolean installed=false;
        for (String slot : ATTACHMENT_SLOTS) {
            String key="Attachment"+slot;
            if (!gun.contains(key)) continue;
            if (!gun.contains(key,Tag.TAG_COMPOUND)) return -1;
            var attachment=gun.getCompound(key);
            if (!attachment.contains("Count",Tag.TAG_BYTE)) return -1;
            int count=attachment.getByte("Count");
            String id=attachment.getString("id");
            if (count==0 && id.equals("minecraft:air")) continue;
            if (count!=1 || !id.equals("tacz:attachment") || !attachment.contains("tag",Tag.TAG_COMPOUND)) return -1;
            var tag=attachment.getCompound("tag");
            String variant=tag.getString("AttachmentId");
            String expected=product.gun().oem().get(slot);
            if (expected!=null && tag.getBoolean("VirtualOemAttachment")
                    && (expected.equals(variant) || expected.equals("tacz:oem_stock_unfolded")
                    && variant.equals("tacz:oem_stock_removed"))) continue;
            var part=ResourceLocation.tryParse(variant);
            if (part==null) return -1;
            try {
                var index=com.tacz.guns.api.TimelessAPI.getCommonAttachmentIndex(part);
                if (index.isEmpty() || !index.get().getType().name().equals(slot)) return -1;
            } catch (RuntimeException | LinkageError unavailable) { return -1; }
            installed=true;
        }
        return installed?1:0;
    }

    /** Called only after attachmentStatus has validated the slot and virtual OEM marker. */
    static List<Product> pricedAttachments(Product product,ItemStack stack) {
        if (product.category()!=ShopMenu.Category.WEAPONS || attachmentStatus(product,stack)<=0
                || TradeCondition.remaining(stack)<0.5) return List.of();
        var parts=new java.util.ArrayList<Product>();
        var gun=stack.getTag();
        for (String slot:ATTACHMENT_SLOTS) {
            var attachment=gun.getCompound("Attachment"+slot);
            if (attachment.getByte("Count")!=1) continue;
            var tag=attachment.getCompound("tag");
            String variant=tag.getString("AttachmentId"), expected=product.gun().oem().get(slot);
            if (expected!=null && tag.getBoolean("VirtualOemAttachment")
                    && (expected.equals(variant) || expected.equals("tacz:oem_stock_unfolded")
                    && variant.equals("tacz:oem_stock_removed"))) continue;
            Product part=SELLABLE.stream().filter(p->p.category()==ShopMenu.Category.ATTACHMENTS
                    && p.variant().equals(variant) && p.sellCents()>0).findFirst().orElse(null);
            if (part==null) return null; // A valid but unpriced part must be detached, not silently confiscated.
            parts.add(part);
        }
        return List.copyOf(parts);
    }

    private static void previewAttachments(Product product,ItemStack stack,CompoundTag display) {
        if (attachmentStatus(product,stack)<0) return;
        for (String slot:ATTACHMENT_SLOTS) {
            String key="Attachment"+slot;
            var source=stack.getTag().getCompound(key);
            if (source.getByte("Count")!=1) continue;
            var part=new CompoundTag();
            part.putString("id","tacz:attachment");
            part.putByte("Count",(byte)1);
            var tag=new CompoundTag();
            tag.putString("AttachmentId",source.getCompound("tag").getString("AttachmentId"));
            if (source.getCompound("tag").getBoolean("VirtualOemAttachment")) tag.putBoolean("VirtualOemAttachment",true);
            part.put("tag",tag);
            display.put(key,part);
        }
    }

    private static boolean hasGearContents(ItemStack stack) {
        var tag = stack.getTag();
        if (tag != null && (!tag.getList("Items", Tag.TAG_COMPOUND).isEmpty() || !tag.getCompound("PlateData").isEmpty()
                || !tag.getCompound("InsertedGoggles").isEmpty() || !tag.getCompound("InsertedNVGBattery").isEmpty())) {
            return true;
        }
        if (tag!=null) {
            if (!tag.getCompound("fp_patches").isEmpty()) return true;
            for (String key:tag.getAllKeys())
                if (key.startsWith("fp_accessory_") && !tag.getCompound(key).isEmpty()) return true;
        }
        return !stack.serializeNBT().getCompound("ForgeCaps").getCompound("fracturepoint:storage").isEmpty();
    }

    static ItemStack icon(ItemStack stack) {
        return icon(Shop.Station.HILL, stack);
    }

    /** Retain display fields without sending unrelated player-supplied NBT. */
    static ItemStack icon(Shop.Station station, ItemStack stack) {
        if (ambushTag(station,stack)) return new ItemStack(stack.getItem())
                .setHoverName(net.minecraft.network.chat.Component.translatable("shop.utopia.bandit_tag"));
        ResourceLocation item = ForgeRegistries.ITEMS.getKey(stack.getItem());
        for (Product product : accepted(station,item)) {
            if (!product.matches(stack, item)) continue;
            var icon = new ItemStack(stack.getItem());
            if (stack.getMaxDamage() > 0) icon.setDamageValue(stack.getDamageValue());
            if (product.plate()) FracturePointKevlar.copyWear(stack, icon);
            if (!product.variant.isEmpty()) icon.getOrCreateTag().putString(product.variantTag(), product.variant);
            if (product.category == ShopMenu.Category.WEAPONS) {
                var tag = stack.getTag();
                var display = icon.getOrCreateTag();
                String mode = tag.getString("GunFireMode");
                if (mode.equals("SEMI") || mode.equals("AUTO") || mode.equals("BURST")) display.putString("GunFireMode", mode);
                display.putInt("GunCurrentAmmoCount", Math.max(0, tag.getInt("GunCurrentAmmoCount")));
                display.putBoolean("HasBulletInBarrel", tag.getBoolean("HasBulletInBarrel"));
                previewAttachments(product,stack,display);
            }
            if (TradeCondition.recycleOnly(product,stack))
                icon.setHoverName(net.minecraft.network.chat.Component.translatable("shop.utopia.recycle.title",icon.getHoverName()));
            return icon;
        }
        return ItemStack.EMPTY;
    }

    private static Product gun(String id, String mode, boolean oemStock, long buy, long sell) {
        var oem = oemStock ? Map.of("STOCK", "tacz:oem_stock_unfolded") : Map.<String, String>of();
        return gun(id, new GunSetup(mode, 0, false, oem, List.of()), buy, sell);
    }

    private static Product gun(String id, GunSetup setup, long buy, long sell) {
        return product(ShopMenu.Category.WEAPONS, "tacz:modern_kinetic_gun", "tacz:" + id, setup, 1, buy, sell);
    }

    private static Product attachment(String id, long buy, long sell) {
        return product(ShopMenu.Category.ATTACHMENTS, "tacz:attachment", "tacz:" + id, null, 1, buy, sell);
    }

    private static Product plate(String id, long buy, long sell) {
        return product(ShopMenu.Category.ATTACHMENTS, "packengine:" + id, "", null, 1, buy, sell);
    }

    private static Product ammo(String id, int quantity, long buy, long sell) {
        return product(ShopMenu.Category.AMMO, "tacz:ammo", "tacz:" + id, null, quantity, buy, sell);
    }

    private static Product gear(String item, long buy, long sell) {
        return product(ShopMenu.Category.GEAR, item, "", null, 1, buy, sell);
    }

    private static List<Product> supplies(List<SupplyPrices.Offer> offers, ShopMenu.Category category, String prefix) {
        return offers.stream().map(o -> product(category, prefix + o.id(), "", null,
                o.quantity(), o.price(), o.buyback())).toList();
    }

    private static Product product(ShopMenu.Category category, String item, String variant, GunSetup setup,
                                   int quantity, long buy, long sell) {
        var price=TradeBalance.price(item,variant,buy,sell);
        return new Product(category, ResourceLocation.tryParse(item), variant, setup, quantity, price.ask(), price.bid());
    }
}
