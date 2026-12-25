package com.makar.utopia.shop;

import java.util.Set;

final class MarketRules {
    static final long PERIOD=1_800_000L;
    static final long RESTOCK=900_000L;
    static final Set<String> RARE=Set.of("cz75","tec_9","taurus943","glock_17","m1866","ak47","m700","22wmr",
            "762x39","30_06","scope_reap_ir","scope_standard_8x","scope_mk5hd","mrad");
    static final Set<String> MEDICAL=Set.of("israeli_bandage","nar_mfak_kit","pfizer_ibuprofen","cast_tape","skin_stapler","meclizine");
    record Policy(int normal,int pack,int orders,boolean passive) {}
    record Stock(int count,long tick,long passiveTick) {
        Stock(int count,long tick) { this(count,tick,0); }
    }
    private static final Set<String> COMMON=Set.of(
            "springfield1873",
            "m1911",
            "m9a4",
            "p320",
            "357mag",
            "762x25",
            "laser_compact",
            "fracturepoint_insurgency_shturmovik_backpack",
            "fracturepoint_soviet_boots");
    private static final Set<String> UNCOMMON=Set.of(
            "m4a1",
            "qbz_95",
            "g36k",
            "aug",
            "b93r",
            "hk_mk23",
            "ump45",
            "rpk",
            "spas_12",
            "m1014",
            "50ae",
            "45_70",
            "762x54",
            "58x42",
            "laser_peq6",
            "laser_nightstick",
            "laser_lopro",
            "ammo_mod_slug",
            "ammo_mod_fmj",
            "fracturepoint_iz_leggings_urban",
            "fracturepoint_iz_uniform_urban",
            "fracturepoint_iz_backpack_urban",
            "fracturepoint_ghillie_leggings_spruce",
            "fracturepoint_ghillie_uniform_spruce",
            "fracturepoint_ghillie_helmet_spruce",
            "fracturepoint_ghillie_boots_spruce",
            "fracturepoint_insurgency_commander_shoulderpads",
            "fracturepoint_insurgency_commander_boots",
            "fracturepoint_insurgency_shturmovik_helmet",
            "fracturepoint_insurgency_shturmovik_chestplate");
    private static final Set<String> ORDER_TWO=Set.of(
            "svd",
            "hcar",
            "scar_h",
            "ak12",
            "urgi",
            "hk_mp7a1",
            "p90",
            "pkm",
            "m249",
            "500mag",
            "57x28",
            "46x30",
            "laser_ngal",
            "light_extended_mag_3",
            "ammo_mod_overpressure_recoil",
            "ammo_mod_i",
            "fracturepoint_iz_machine_gunner_helmet_urban",
            "fracturepoint_iz_chestplate_urban",
            "fracturepoint_ghillie_chestplate_spruce",
            "fracturepoint_insurgency_commander_helmet",
            "fracturepoint_insurgency_commander_chestplate",
            "digital_goggles");
    private static final Set<String> ORDER_FOUR=Set.of(
            "hm50b",
            "m95",
            "fn_evolys",
            "50bmg",
            "extended_mag_3",
            "shotgun_extended_mag_3",
            "sniper_extended_mag_3",
            "fracturepoint_iz_machine_gunner_chestplate_urban",
            "thermal_goggles",
            "thermal_white_goggles");

    static boolean uncommon(String name) { return UNCOMMON.contains(name); }

    static int opening(Policy rule,String name,String category,int bundle) {
        if (rule.orders()>=2 || uncommon(name)) return 0;
        if (Set.of("battery","old_flashlight").contains(name)) return rule.normal();
        int packs=rule.normal()/bundle;
        boolean essential=category.equals("FOOD") || category.equals("AMMO") || rule.passive() || MEDICAL.contains(name);
        if (packs<3 && !essential) return 0;
        int start=Math.max(essential?1:0,(packs+2)/4);
        return Math.min(packs,start)*bundle;
    }

    static Policy policy(String owner,String category,String name,int unit) {
        boolean ammo=category.equals("AMMO");
        // Frequently imported essentials, limited professional lighting, and stronger progression gates.
        if (name.equals("battery")) return new Policy(unit*12,unit*3,0,true);
        if (name.equals("old_flashlight")) return new Policy(unit*6,unit,0,true);
        if (name.equals("signal_flashlight")) return new Policy(unit*3,unit,0,false);
        if (Set.of("tactical_flashlight","engineering_flashlight","search_flashlight").contains(name))
            return new Policy(unit,unit,4,false);
        if (Set.of("357mag","50ae","9mm","12g","22wmr","762x25").contains(name))
            return new Policy(unit*6,unit,0,false);
        if (Set.of("338","50bmg","500mag").contains(name)) return new Policy(unit*2,unit,2,false);
        if (Set.of("ak47","ak74m","m4a1","scar_l","aug","fn_fal","svd","rpk").contains(name))
            return new Policy(unit,unit,2,false);
        if (Set.of("ai_awp","mrad","m95","hm50b","pkm","m249","fn_evolys","scope_reap_ir",
                "thermal_goggles","thermal_white_goggles").contains(name)) return new Policy(unit,unit,4,false);
        if (Set.of("db_short","db_long","glock_17","taurus943","uzi").contains(name))
            return new Policy(unit*4,unit,0,false);
        if (COMMON.contains(name)) return new Policy(unit*(ammo?5:4),unit,0,false);
        if (UNCOMMON.contains(name)) return new Policy(unit*(ammo?2:1),unit,0,false);
        if (ORDER_TWO.contains(name)) return new Policy(unit*(ammo?2:1),unit,2,false);
        if (ORDER_FOUR.contains(name)) return new Policy(unit,unit,4,false);
        if (name.equals("trainer_token")) return new Policy(unit,unit,4,false);
        if (Set.of("monster_white","monster_original","snikers").contains(name))
            return new Policy(unit*2,unit,2,false);
        if (name.equals("monster_vr45") || name.equals("jack_daniels")) return new Policy(unit,unit,3,false);
        if (RARE.contains(name)) return new Policy(unit*2,unit,owner.equals("MARKET")?4:2,false);
        if (MEDICAL.contains(name)) return new Policy(unit*3,unit,1,false);
        if (owner.equals("MEDICAL")) {
            int minimum=switch (name) {
                case "sterile_gauze" -> 32;
                case "sam_splint" -> 6;
                case "cat7_tourniquet" -> 12;
                default -> 0;
            };
            if (minimum>0) return new Policy(minimum,unit,0,true);
        }
        int variation=(owner+"/"+name).hashCode();
        int lots=switch (category) {
            case "WEAPONS" -> 1+Math.floorMod(variation,3);
            case "ATTACHMENTS" -> 2+Math.floorMod(variation,3);
            case "FOOD" -> 4+Math.floorMod(variation,7);
            default -> 3+Math.floorMod(variation,5);
        };
        return new Policy(unit*lots,unit,0,false);
    }

    static Stock at(int count,long millis) {
        return new Stock(count,millis/PERIOD,millis/RESTOCK);
    }

    static int available(Policy p,Stock stock,long millis) {
        long from=p.passive ? (stock.passiveTick>0?stock.passiveTick:stock.tick*2) : stock.tick;
        long elapsed=Math.min(10000,Math.max(0,millis/(p.passive?RESTOCK:PERIOD)-from));
        int n=stock.count;
        if (p.orders>0) return Math.max(0,n-(int)elapsed*p.pack);
        int delta=(int)elapsed*p.pack;
        return n>p.normal ? Math.max(p.normal,n-delta) : Math.min(p.normal,n+delta);
    }
    static long ask(long base,int count,int normal,int reputation) {
        int rate=100+Math.max(-8,Math.min(34,(normal-count)*34/normal));
        return Math.max(ContractBook.price(base,1000),ContractBook.price((base*rate+50)/100,reputation));
    }
    static long bid(long base,int count,int normal) {
        int rate=100-Math.max(0,Math.min(65,(count-normal)*35/normal));
        return Math.max(1,base*rate/100);
    }
    static boolean unlock(long total,Policy policy) {
        return policy.orders()<=1 || total>0 && total%policy.orders()==0;
    }
    static int adjust(int current,int units,Policy rule) {
        return EconomyMath.adjust(current,units,rule.normal()*4);
    }
    static int afterLoss(String owner,boolean food,int count) {
        return count*(owner.equals("HILL")?(food?60:75):50)/100;
    }
    static int afterMissedContract(Policy policy,int count) {
        return count<policy.pack?count:count-policy.pack;
    }
    static long medicalBid(long base,int count,int normal,long cost,int size) {
        int bonus=count==0?40:count*3<=normal?25:10;
        return Math.min((ContractBook.price(cost,1000)-1)/size,base*(100+bonus)/100);
    }
    private MarketRules() {}
}
