package com.makar.utopia;

import com.makar.utopia.boundary.BanditConfig;
import com.makar.utopia.boundary.BanditEncounters;
import com.makar.utopia.crate.CrowbarItem;
import com.makar.utopia.crate.CrateDropConfig;
import com.makar.utopia.crate.DeathCrateEntity;
import com.makar.utopia.crate.FallingCrateEntity;
import com.makar.utopia.crate.IndustrialCrateBlock;
import com.makar.utopia.crate.PlayerDeathLoot;
import com.makar.utopia.network.MapNetwork;
import com.makar.utopia.shop.QuestItem;
import com.makar.utopia.shop.Shop;
import com.makar.utopia.survival.Supplies;
import com.makar.utopia.tablet.TabletItem;
import com.mojang.logging.LogUtils;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.slf4j.Logger;

@Mod(Utopia.MOD_ID)
public final class Utopia {
    public static final String MOD_ID = "utopia";
    public static final Logger LOGGER = LogUtils.getLogger();

    private static final DeferredRegister<ParticleType<?>> PARTICLES=DeferredRegister.create(ForgeRegistries.PARTICLE_TYPES,MOD_ID);
    public static final RegistryObject<SimpleParticleType> AIRDROP_SMOKE=PARTICLES.register("airdrop_smoke",()->new SimpleParticleType(true));
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, MOD_ID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, MOD_ID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, MOD_ID);
    private static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(ForgeRegistries.SOUND_EVENTS, MOD_ID);

    private static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, MOD_ID);

    public static final RegistryObject<EntityType<FallingCrateEntity>> FALLING_CRATE = ENTITIES.register("falling_crate",
            () -> EntityType.Builder.<FallingCrateEntity>of(FallingCrateEntity::new, MobCategory.MISC)
                    .sized(0.875f, 0.875f).clientTrackingRange(10).updateInterval(3).build("utopia:falling_crate"));
    public static final RegistryObject<EntityType<DeathCrateEntity>> DEATH_CRATE = ENTITIES.register("death_crate",
            () -> EntityType.Builder.<DeathCrateEntity>of(DeathCrateEntity::new, MobCategory.MISC)
                    .sized(0.875f, 0.6875f).clientTrackingRange(8).updateInterval(20).build("utopia:death_crate"));
    public static final RegistryObject<Block> DEATH_CRATE_MODEL = BLOCKS.register("death_crate",
            () -> new Block(BlockBehaviour.Properties.of().noOcclusion().noLootTable().noCollission()));
    public static final RegistryObject<Item> RAIDER_TAG = ITEMS.register("raider_tag", () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> TRAINER_TOKEN = ITEMS.register("trainer_token", () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> NORTH_TAG = ITEMS.register("north_tag", () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> LOOTER_TAG = ITEMS.register("looter_tag", () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> PIER_GUARD_TAG = ITEMS.register("pier_guard_tag", () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> FACTORY_GUARD_TAG = ITEMS.register("factory_guard_tag", () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> CANNABIS = ITEMS.register("cannabis", () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> DOG_TAG = ITEMS.register("player_dog_tag", PlayerDeathLoot.DogTag::new);
    public static final RegistryObject<Item> CONTRACT_CARGO = ITEMS.register("contract_cargo",
            () -> new Item(new Item.Properties().stacksTo(1)));

    public static final RegistryObject<Item> TABLET = ITEMS.register("tablet", TabletItem::new);
    public static final RegistryObject<SoundEvent> CRATE_OPEN_1 = registerSound("industrial_crate.open_1");
    public static final RegistryObject<SoundEvent> ROAR = registerSound("angry_citizen.roar");
    public static final RegistryObject<SoundEvent> CRATE_OPEN_2 = registerSound("industrial_crate.open_2");
    public static final RegistryObject<SoundEvent> TRADE=registerSound("field.trade"), ALT=registerSound("field.trade_alt"),
            LARGE=registerSound("field.large"), NOTICE=registerSound("field.notice"), EVENT=registerSound("field.event"),
            LOCKED=registerSound("field.locked"), SCAN=registerSound("field.scan"), BEEP=registerSound("field.beep");
    public static final RegistryObject<Block> ANTENNA=BLOCKS.register("portable_signal_antenna",
            com.makar.utopia.shop.FieldBlock::new);
    public static final RegistryObject<Block> PLACED_ANTENNA=BLOCKS.register("placed_antenna",
            com.makar.utopia.shop.FieldBlock::new);
    public static final RegistryObject<Block> CARGO=BLOCKS.register("special_cargo",
            com.makar.utopia.shop.FieldBlock.Cargo::new);
    public static final RegistryObject<BlockEntityType<com.makar.utopia.shop.FieldBlock.Marker>> FIELD_MARKER =
            BLOCK_ENTITIES.register("field_marker", () -> BlockEntityType.Builder.of(
                    com.makar.utopia.shop.FieldBlock.Marker::new,ANTENNA.get(),PLACED_ANTENNA.get(),CARGO.get()).build(null));
    public static final RegistryObject<Item> RECEIVER=ITEMS.register("portable_signal_antenna",
            () -> new Item(new Item.Properties().stacksTo(8)));
    public static final RegistryObject<Item> PACKAGE=ITEMS.register("special_cargo",
            () -> new Item(new Item.Properties().stacksTo(1)));
    public static final RegistryObject<Block> PINE=BLOCKS.register("pine_supply_crate",com.makar.utopia.crate.PineCrate::new);
    public static final RegistryObject<BlockEntityType<com.makar.utopia.crate.PineCrate.Label>> PINE_LABEL =
            BLOCK_ENTITIES.register("pine_label",()->BlockEntityType.Builder.of(
                    com.makar.utopia.crate.PineCrate.Label::new,PINE.get()).build(null));
    private static final RegistryObject<Item> PINE_ITEM=ITEMS.register("pine_supply_crate",
            () -> new BlockItem(PINE.get(),new Item.Properties()));
    public static final RegistryObject<Block> JAIL_DOOR=BLOCKS.register("jail_door",com.makar.utopia.shop.JailDoor::new);
    private static final RegistryObject<Item> JAIL_DOOR_ITEM=ITEMS.register("jail_door",
            () -> new net.minecraft.world.item.DoubleHighBlockItem(JAIL_DOOR.get(),new Item.Properties()));
    public static final RegistryObject<IndustrialCrateBlock> INCIDENT_CRATE =
            BLOCKS.register("incident_crate", IndustrialCrateBlock::new);
    public static final RegistryObject<IndustrialCrateBlock> LIMITED=BLOCKS.register("limited_crate",IndustrialCrateBlock::new);
    private static final RegistryObject<Item> LIMITED_ITEM=ITEMS.register("limited_crate",
            () -> new BlockItem(LIMITED.get(),new Item.Properties()));
    public static final RegistryObject<IndustrialCrateBlock> INDUSTRIAL_CRATE =
            BLOCKS.register("industrial_crate", IndustrialCrateBlock::new);
    private static final RegistryObject<Item> INDUSTRIAL_CRATE_ITEM = ITEMS.register("industrial_crate",
            () -> new BlockItem(INDUSTRIAL_CRATE.get(), new Item.Properties()));
    public static final RegistryObject<Block> SAFE=BLOCKS.register("player_safe",com.makar.utopia.shop.SafeBlock::new);
    public static final RegistryObject<Item> SAFE_ITEM=ITEMS.register("player_safe",com.makar.utopia.shop.SafeItem::new);
    public static final RegistryObject<BlockEntityType<com.makar.utopia.shop.SafeBlock.Marker>> SAFE_MARKER=
            BLOCK_ENTITIES.register("player_safe",()->BlockEntityType.Builder.of(com.makar.utopia.shop.SafeBlock.Marker::new,SAFE.get()).build(null));
    public static final RegistryObject<Item> CROWBAR = ITEMS.register("crowbar", CrowbarItem::new);

    public Utopia(FMLJavaModLoadingContext context) {
        var bus = context.getModEventBus();
        context.registerConfig(ModConfig.Type.SERVER, CrateDropConfig.SPEC, "utopia-crate-drops.toml");
        context.registerConfig(ModConfig.Type.SERVER, BanditConfig.SPEC, "utopia-bandits.toml");
        bus.addListener(BanditConfig::migrateRates);
        if (ModList.get().isLoaded("tacticalnpcai")) {
            BanditEncounters.register();
        }
        BLOCKS.register(bus);
        BLOCK_ENTITIES.register(bus);
        PARTICLES.register(bus);
        QuestItem.register(ITEMS);
        ITEMS.register(bus);
        SOUNDS.register(bus);
        ENTITIES.register(bus);
        Shop.register(context);
        Supplies.register(bus);
        bus.addListener(this::addCreativeItems);
        if (ModList.get().isLoaded("tacz"))
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(com.makar.utopia.boundary.CityBoundaries.GunProtection.class);
        MapNetwork.register();
        com.makar.utopia.shop.People.register();
        com.makar.utopia.chat.ChatNetwork.register();
        com.makar.utopia.shop.ContractNetwork.register();
        com.makar.utopia.shop.EconomyNetwork.register();
        com.makar.utopia.shop.TutorialNetwork.register();
        com.makar.utopia.shop.StoryNetwork.register();
    }

    private void addCreativeItems(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.INGREDIENTS) {
            event.accept(RECEIVER.get());
            for (var quest : QuestItem.values()) event.accept(quest.item());
        }
        if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) event.accept(INDUSTRIAL_CRATE_ITEM.get());
        if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) event.accept(LIMITED_ITEM.get());
        if (event.getTabKey() == CreativeModeTabs.COMBAT) event.accept(CROWBAR.get());
        if (event.getTabKey() == CreativeModeTabs.FOOD_AND_DRINKS) {
            event.accept(Supplies.CANNED_SALO.get());
            event.accept(Supplies.HARDTACK.get());
            event.accept(Supplies.ENERGY_DRINK.get());
            event.accept(Supplies.VODKA.get());
            event.accept(Supplies.SNIKERS.get());
            event.accept(Supplies.MONSTER_ORIGINAL.get());
            event.accept(Supplies.MONSTER_WHITE.get());
            event.accept(Supplies.MONSTER_VR45.get());
            event.accept(Supplies.BALTYCA_9.get());
            event.accept(Supplies.JACK_DANIELS.get());
            event.accept(Supplies.IRP.get());
        }
    }

    private static RegistryObject<SoundEvent> registerSound(String name) {
        ResourceLocation location = ResourceLocation.fromNamespaceAndPath(MOD_ID, name);
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(location));
    }
}
