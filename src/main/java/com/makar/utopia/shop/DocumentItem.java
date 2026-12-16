package com.makar.utopia.shop;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import java.util.List;

public final class DocumentItem extends Item {
    public static final StoryBook.Document MOTHER=new StoryBook.Document("Фотография мамы","","","","");
    private final String id;

    DocumentItem(String id) {
        super(new Properties().stacksTo(1));
        this.id = id;
    }

    public static boolean matches(ItemStack stack, String id) {
        return stack.getItem() instanceof DocumentItem item && item.id.equals(id);
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> lines, TooltipFlag flag) {
        if (PortStore.rental(stack)) {
            for (String line : PortStore.HINT.split("\n")) lines.add(Component.literal(line).withStyle(ChatFormatting.GRAY));
            return;
        }
        lines.add(Component.translatable("tooltip.utopia.read").withStyle(ChatFormatting.GOLD));
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        if (player instanceof ServerPlayer p && p.isAlive() && !p.isSpectator() && p.containerMenu == p.inventoryMenu
                && stack.is(this) && !p.getCooldowns().isOnCooldown(this)) {
            p.getCooldowns().addCooldown(this, 5);
            var document=id.equals("courier_note") && stack.hasTag() && stack.getTag().getBoolean("DocFarewell")
                    ? new StoryBook.Document("Записка курьера","","","Не могу так больше... Забирайте товар и прощайте... Я поехал в Африку ...","")
                    : id.equals("old_photo") && stack.hasTag() && stack.getTag().getBoolean("MotherPhoto")
                    ? MOTHER : stack.hasTag() && stack.getTag().hasUUID(Pressure.KEY) ? Pressure.NOTE : PortStore.rental(stack)
                    ? new StoryBook.Document("Карта доступа Порта","","",PortStore.HINT,"")
                    : StoryService.current().documents().get(id);
            ShopNetwork.sendStory(p,new Conversation.Reading(null,id,document));
        }
        return InteractionResultHolder.sidedSuccess(stack,level.isClientSide);
    }
}
