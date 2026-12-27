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
            () -> new Item(new Item.Properties().food(new FoodProperties.Builder().nutrition(2).saturationMod(1.0f).fast().build())));
    public static final RegistryObject<Item> ENERGY_DRINK = ITEMS.register("energy_drink", Drink::new);
    public static final RegistryObject<Item> VODKA = ITEMS.register("vodka", Drink::new);
    public static final RegistryObject<Item> IRP = ITEMS.register("irp", Ration::new);

    public static final RegistryObject<Item> SNIKERS = ITEMS.register("snikers", Chocolate::new);
    public static final RegistryObject<Item> MONSTER_ORIGINAL = ITEMS.register("monster_original", Drink::new);
    public static final RegistryObject<Item> MONSTER_WHITE = ITEMS.register("monster_white", Drink::new);
    public static final RegistryObject<Item> MONSTER_VR45 = ITEMS.register("monster_vr45", Drink::new);
    public static final RegistryObject<Item> BALTYCA_9 = ITEMS.register("baltyca_9", Drink::new);
    public static final RegistryObject<Item> JACK_DANIELS = ITEMS.register("jack_daniels", Drink::new);
    private Supplies() { }

    public static void register(IEventBus bus) {
        ITEMS.register(bus);
    }

    public static boolean canUse(ItemStack stack) {
        return stack.getItem() instanceof Drink || stack.getItem() instanceof Ration;
    }

    private static final String STARTER="UtopiaRespawnSupply";
    public static boolean starter(ItemStack stack) {
        return stack.hasTag() && stack.getTag().getBoolean(STARTER);
    }
    private static ItemStack starterStack(ItemStack stack) {
        stack.getOrCreateTag().putBoolean(STARTER,true);
        return stack;
    }
    public static void grantRespawnKit(ServerPlayer player) {
        var inventory = player.getInventory();
        inventory.placeItemBackInInventory(starterStack(new ItemStack(Utopia.CROWBAR.get())));
        inventory.placeItemBackInInventory(starterStack(new ItemStack(CANNED_SALO.get())));
        inventory.placeItemBackInInventory(starterStack(new ItemStack(VODKA.get())));
        inventory.placeItemBackInInventory(starterStack(new ItemStack(HARDTACK.get(), 4)));
        inventory.placeItemBackInInventory(starterStack(new ItemStack(ENERGY_DRINK.get())));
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

    public static ItemStack loot(net.minecraft.util.RandomSource random,SupplyRules.Source source) {
        return source.awards(random.nextInt(100)) ? bonus(SupplyRules.food(random.nextInt(100))) : ItemStack.EMPTY;
    }

    public static ItemStack bonus(SupplyRules.Bonus kind) {
        if (kind==null) return ItemStack.EMPTY;
        var item=switch (kind) {
            case BEER -> BALTYCA_9;
            case BAR -> SNIKERS;
            case ORIGINAL -> MONSTER_ORIGINAL;
            case WHITE -> MONSTER_WHITE;
            case VR45 -> MONSTER_VR45;
            case WHISKEY -> JACK_DANIELS;
        };
        return new ItemStack(item.get());
    }

    private static final String HALF="UtopiaHalfBar";
    public static boolean halfBar(ItemStack stack) {
        return stack.is(SNIKERS.get()) && stack.hasTag() && stack.getTag().getBoolean(HALF);
    }

    private static final class Chocolate extends Item {
        Chocolate() {
            super(new Item.Properties().food(new FoodProperties.Builder()
                    .nutrition(10).saturationMod(1.0f).fast().build()));
        }

        @Override public boolean isBarVisible(ItemStack stack) { return halfBar(stack); }
        @Override public int getBarWidth(ItemStack stack) { return 7; }
        @Override public int getBarColor(ItemStack stack) { return 0xe7a542; }
        @Override public Component getName(ItemStack stack) {
            return super.getName(stack).copy().append(halfBar(stack)?" (1/2)":" (2/2)");
        }

        @Override
        public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
            if (!(entity instanceof Player player) || player.getAbilities().instabuild || halfBar(stack))
                return super.finishUsingItem(stack,level,entity);
            var half=stack.copyWithCount(1);
            half.getOrCreateTag().putBoolean(HALF,true);
            var rest=super.finishUsingItem(stack,level,entity);
            if (rest.isEmpty()) return half;
            if (player instanceof ServerPlayer server) server.getInventory().placeItemBackInInventory(half);
            return rest;
        }
    }

    private static final class Drink extends Item {
        Drink() { super(new Item.Properties().stacksTo(16)); }

        @Override public UseAnim getUseAnimation(ItemStack stack) { return UseAnim.DRINK; }
        @Override public int getUseDuration(ItemStack stack) { return 32; }
        @Override public SoundEvent getDrinkingSound() { return SoundEvents.GENERIC_DRINK; }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            if (com.makar.utopia.shop.AmbulanceQuest.bound(player.getItemInHand(hand)))
                return InteractionResultHolder.fail(player.getItemInHand(hand));
            return ItemUtils.startUsingInstantly(level, player, hand);
        }

        @Override
        public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
            if (entity instanceof ServerPlayer player) {
                if (this==VODKA.get()) alcohol(player,SupplyRules.Alcohol.VODKA);
                else if (this==BALTYCA_9.get()) alcohol(player,SupplyRules.Alcohol.BEER);
                else if (this==JACK_DANIELS.get()) alcohol(player,SupplyRules.Alcohol.WHISKEY);
                else if (this==MONSTER_WHITE.get()) {
                    player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED,600,1,false,false,true));
                    player.getPersistentData().putLong(WHITE_END,gameTime(player)+600);
                } else {
                    effect(player,MobEffects.MOVEMENT_SPEED,this==ENERGY_DRINK.get()?1200:2400);
                    if (this==MONSTER_VR45.get()) effect(player,MobEffects.REGENERATION,300);
                }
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

    private static void hunger(Player player,int amount) {
        var food=player.getFoodData();
        food.setFoodLevel(Math.max(0,food.getFoodLevel()-amount));
        food.setSaturation(Math.min(food.getFoodLevel(),Math.max(0,food.getSaturationLevel()-amount)));
    }

    private static void alcohol(ServerPlayer player,SupplyRules.Alcohol drink) {
        var data=player.getPersistentData();
        CompoundTag history=data.getCompound(ALCOHOL);
        // Pre-0.4.1 counters had no time stamps and cannot establish a recent dose.
        var dose=SupplyRules.drink(drink,history.getLongArray(drink.name()),System.currentTimeMillis());
        history.putLongArray(drink.name(),dose.times());
        data.put(ALCOHOL,history);
        if (dose.fatal()) {
            var type=player.level().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(ALCOHOL_OVERDOSE);
            player.hurt(new DamageSource(type),Float.MAX_VALUE);
            return;
        }
        if (drink==SupplyRules.Alcohol.BEER) {
            effect(player,MobEffects.REGENERATION,160);
        } else {
            hunger(player,2);
            int ticks=drink==SupplyRules.Alcohol.VODKA?300:1200;
            effect(player,MobEffects.REGENERATION,ticks);
            effect(player,MobEffects.DAMAGE_RESISTANCE,ticks);
        }
        if (dose.nauseaSeconds()>0) effect(player,MobEffects.CONFUSION,dose.nauseaSeconds()*20);
        if (dose.poison()) effect(player,MobEffects.POISON,1800);
    }

    private static final String WHITE_END="UtopiaMonsterWhiteEnd";

    @SubscribeEvent
    public static void drain(TickEvent.PlayerTickEvent event) {
        if (event.phase!=TickEvent.Phase.END || !(event.player instanceof ServerPlayer player) || !player.isAlive()) return;
        var data=player.getPersistentData();
        if (!data.contains(WHITE_END)) return;
        long remaining=data.getLong(WHITE_END)-gameTime(player);
        if (remaining>=0 && remaining<600 && remaining%100==0 && !player.getAbilities().instabuild && !player.isSpectator())
            hunger(player,1);
        if (remaining<=0 || remaining>600) data.remove(WHITE_END);
    }
}
