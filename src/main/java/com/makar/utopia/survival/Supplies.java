package com.makar.utopia.survival;

import com.makar.utopia.Utopia;
import com.makar.utopia.inventory.InventoryPlan;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

@Mod.EventBusSubscriber(modid = Utopia.MOD_ID)
public final class Supplies {
    public static final ResourceKey<DamageType> ALCOHOL_OVERDOSE = ResourceKey.create(Registries.DAMAGE_TYPE,
            ResourceLocation.fromNamespaceAndPath(Utopia.MOD_ID, "alcohol_overdose"));
    private static final String ALCOHOL = "UtopiaAlcohol";
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, Utopia.MOD_ID);

    public static final RegistryObject<Item> CANNED_SALO = ITEMS.register("canned_salo",
            () -> new Item(new Item.Properties().food(new FoodProperties.Builder().nutrition(16).saturationMod(1).build())));
    public static final RegistryObject<Item> HARDTACK = ITEMS.register("hardtack",
            () -> new Item(new Item.Properties().food(new FoodProperties.Builder().nutrition(2).saturationMod(0.5f).fast().build())));
    public static final RegistryObject<Item> ENERGY_DRINK = ITEMS.register("energy_drink", () -> new Drink(false));
    public static final RegistryObject<Item> VODKA = ITEMS.register("vodka", () -> new Drink(true));
    public static final RegistryObject<Item> IRP = ITEMS.register("irp", Ration::new);

    private Supplies() { }

    public static void register(IEventBus bus) {
        ITEMS.register(bus);
    }

    public static boolean canUse(ItemStack stack) {
        return stack.getItem() instanceof Drink || stack.getItem() instanceof Ration;
    }

    public static void grantRespawnKit(ServerPlayer player) {
        var inventory = player.getInventory();
        inventory.placeItemBackInInventory(new ItemStack(Utopia.CROWBAR.get()));
        inventory.placeItemBackInInventory(new ItemStack(CANNED_SALO.get()));
        inventory.placeItemBackInInventory(new ItemStack(VODKA.get()));
        inventory.placeItemBackInInventory(new ItemStack(HARDTACK.get(), 4));
        inventory.placeItemBackInInventory(new ItemStack(ENERGY_DRINK.get()));
    }

    private static final class Ration extends Item {
        Ration() { super(new Item.Properties().stacksTo(16)); }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            ItemStack ration = player.getItemInHand(hand);
            if (!level.isClientSide) {
                var inventory = player.getInventory();
                var plan = new InventoryPlan(inventory);
                ItemStack rest = ration.getCount() == 1 ? ItemStack.EMPTY : ration.copyWithCount(ration.getCount() - 1);
                if (hand == InteractionHand.MAIN_HAND) plan.set(inventory.selected, rest);
                if (!plan.add(new ItemStack(CANNED_SALO.get(), 3)) || !plan.add(new ItemStack(HARDTACK.get(), 16))) {
                    player.displayClientMessage(Component.translatable("message.utopia.ration_no_space"), true);
                    return InteractionResultHolder.fail(ration);
                }
                plan.apply();
                if (hand == InteractionHand.OFF_HAND) player.setItemInHand(hand, rest);
                player.awardStat(Stats.ITEM_USED.get(this));
            }
            return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide);
        }
    }

    private static final class Drink extends Item {
        private final boolean alcoholic;
        Drink(boolean alcoholic) {
            super(new Item.Properties().stacksTo(16));
            this.alcoholic = alcoholic;
        }

        @Override public UseAnim getUseAnimation(ItemStack stack) { return UseAnim.DRINK; }
        @Override public int getUseDuration(ItemStack stack) { return 32; }
        @Override public SoundEvent getDrinkingSound() { return SoundEvents.GENERIC_DRINK; }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            return ItemUtils.startUsingInstantly(level, player, hand);
        }

        @Override
        public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
            if (entity instanceof ServerPlayer player) {
                if (alcoholic) drinkVodka(player);
                else effect(player, MobEffects.MOVEMENT_SPEED, 1200);
                player.awardStat(Stats.ITEM_USED.get(this));
                player.gameEvent(GameEvent.DRINK);
            }
            if (!(entity instanceof Player player) || !player.getAbilities().instabuild) stack.shrink(1);
            return stack;
        }
    }

    private static long gameTime(ServerPlayer player) {
        return player.server.overworld().getGameTime();
    }

    private static void effect(ServerPlayer player, net.minecraft.world.effect.MobEffect effect, int ticks) {
        player.addEffect(new MobEffectInstance(effect, ticks, 0, false, false, true));
    }

    private static void drinkVodka(ServerPlayer player) {
        var food = player.getFoodData();
        food.setFoodLevel(Math.max(0, food.getFoodLevel() - 2));
        food.setSaturation(Math.min(food.getFoodLevel(), Math.max(0, food.getSaturationLevel() - 2)));
        effect(player, MobEffects.REGENERATION, 300);
        effect(player, MobEffects.DAMAGE_RESISTANCE, 300);
        var data = player.getPersistentData();
        CompoundTag alcohol = data.getCompound(ALCOHOL);
        int doses = Math.max(0, Math.min(3, alcohol.getInt("Doses"))) + 1;
        alcohol.putInt("Doses", doses);
        data.put(ALCOHOL, alcohol);
        if (doses >= 2) effect(player, MobEffects.CONFUSION, 300);
    }

    @SubscribeEvent
    public static void overdose(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)
                || !player.isAlive() || player.getPersistentData().getCompound(ALCOHOL).getInt("Doses") < 4
                || gameTime(player) % 20 != 0) return;
        var type = player.level().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(ALCOHOL_OVERDOSE);
        player.hurt(new DamageSource(type), 2);
    }
}
