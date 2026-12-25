package com.makar.utopia.shop.client;

import com.makar.utopia.Utopia;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IAmmo;
import com.tacz.guns.api.item.IAttachment;
import com.tacz.guns.api.item.IGun;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.contents.TranslatableContents;
import java.util.regex.Pattern;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.TreeSet;

public final class ProductDescription {
    private ProductDescription() { }
    private static final Pattern TECHNICAL=Pattern.compile(
            "(?i)(?:[a-f0-9]{8}(?:-?[a-f0-9]{4}){3}-?[a-f0-9]{12}|"
            +"\\b[a-z_][a-z0-9_-]*:[a-z0-9_./-]+|\\b[a-z_][\\w-]*\\.[a-z_][\\w.-]*\\.[\\w.-]+|"
            +"\\b(?:item|tooltip|shop|block|effect|tacz)\\.[\\w.-]+|\\b\\w+_\\w+|\\b(?:NBT|ForgeCaps|GunId|AmmoId|AttachmentId)\\b|^/\\w+)");
    static boolean readable(String text) {
        return !text.isBlank() && !TECHNICAL.matcher(text).find();
    }
    private static Component translated(String key,Object... args) {
        if (key==null || !I18n.exists(key)) return null;
        var text=Component.translatable(key,args);
        return readable(text.getString())?text:null;
    }
    private static Component fallback(String kind) {
        return Component.translatableWithFallback("shop.utopia.fallback."+kind,"Trade goods");
    }
    private static Component info(String key,Object... args) {
        var line=translated("shop.utopia.info."+key,args);
        return line!=null?line:fallback("goods");
    }
    static boolean plate(ItemStack stack) {
        return com.makar.utopia.compat.FracturePointKevlar.plate(ForgeRegistries.ITEMS.getKey(stack.getItem()));
    }
    static boolean recycling(ItemStack stack) {
        if (!stack.hasCustomHoverName() || !(stack.getHoverName().getContents() instanceof TranslatableContents tr)) return false;
        if (tr.getKey().equals("shop.utopia.recycle.title")) return true;
        return tr.getKey().equals("shop.utopia.port_item") && tr.getArgs().length==1
                && tr.getArgs()[0] instanceof Component inner && inner.getContents() instanceof TranslatableContents nested
                && nested.getKey().equals("shop.utopia.recycle.title");
    }
    static Component name(ItemStack stack) {
        var id=ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id==null) return fallback("goods");
        var raw=stack.getHoverName();
        var tag=stack.getTag();
        String variant="";
        if (id.getNamespace().equals("tacz") && tag!=null) {
            variant=tag.getString(switch(id.getPath()) {
                case "ammo" -> "AmmoId";
                case "attachment" -> "AttachmentId";
                default -> "GunId";
            });
        }
        var base=label(id,variant,stack.getDescriptionId());
        if (stack.hasCustomHoverName()) {
            if (raw.getContents() instanceof TranslatableContents tr && tr.getKey().equals("shop.utopia.used.title")) {
                if (tr.getArgs().length==1 && tr.getArgs()[0] instanceof Component custom
                        && custom.getContents() instanceof net.minecraft.network.chat.contents.LiteralContents
                        && readable(custom.getString())) base=custom;
                return Component.translatable("shop.utopia.used.title",base);
            }
            if (recycling(stack)) base=Component.translatable("shop.utopia.recycle.title",base);
            if (raw.getContents() instanceof TranslatableContents tr && tr.getKey().equals("shop.utopia.port_item"))
                return Component.translatable("shop.utopia.port_item",base).withStyle(net.minecraft.ChatFormatting.GOLD);
            if (recycling(stack)) return base;
            if (readable(raw.getString())) return raw;
        }
        return base;
    }
    public static String marketName(String sku,String key) {
        String[] parts=sku.split("/",3);
        var id=parts.length==3?ResourceLocation.tryParse(parts[1]):null;
        return (id==null?fallback("goods"):label(id,parts[2],key)).getString();
    }
    static Component label(ResourceLocation id,String variant,String key) {
        if (id.getNamespace().equals("tacz")) {
            try { return TaCZ.name(id.getPath(),ResourceLocation.tryParse(variant)); }
            catch (RuntimeException | LinkageError unavailable) { return fallback(id.getPath()); }
        }
        var local=translated("shop.utopia.name."+id.getPath());
        if (local!=null) return local;
        var ordinary=translated(key);
        if (ordinary!=null) return ordinary;
        return fallback(id.getNamespace().equals("moderndamage")?"medicine":"goods");
    }

    static Component describe(ItemStack stack) {
        var id=ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id==null) return fallback("goods");
        if (id.getNamespace().equals("tacz")) {
            try {
                var details=TaCZ.describe(stack);
                var tag=stack.getTag();
                if (tag==null) return details;
                String field=switch (id.getPath()) {
                    case "ammo" -> "AmmoId";
                    case "attachment" -> "AttachmentId";
                    default -> "GunId";
                };
                var variant=ResourceLocation.tryParse(tag.getString(field));
                if (variant==null || !variant.getNamespace().equals("tacz")) return details;
                var intro=translated("shop.utopia.info.variant."+variant.getPath());
                return intro==null?details:intro.copy().append(" ").append(details);
            }
            catch (RuntimeException | LinkageError unavailable) { return fallback(id.getPath()); }
        }
        String key=switch(id.getNamespace()) {
            case "moderndamage" -> "tooltip.moderndamage."+id.getPath();
            default -> stack.is(Utopia.RECEIVER.get())?"tooltip.utopia.antenna":
                    stack.is(com.makar.utopia.shop.QuestItem.MASTER_KEY.item())?"tooltip.utopia.key":"shop.utopia.info."+id.getPath();
        };
        var description=translated(key);
        if (description!=null) return description;
        return fallback(id.getNamespace().equals("moderndamage")?"medicine":stack.isEdible()?"food":"gear");
    }

    // Only resolve optional TaCZ classes when a TaCZ stack or public row exists.
    private static final class TaCZ {
        static Component name(String type,ResourceLocation id) {
            if (id==null) return fallback(type);
            String key=switch(type) {
                case "ammo" -> TimelessAPI.getClientAmmoIndex(id).map(i->i.getName()).orElse(null);
                case "attachment" -> TimelessAPI.getClientAttachmentIndex(id).map(i->i.getName()).orElse(null);
                default -> TimelessAPI.getClientGunIndex(id).map(i->i.getName()).orElse(null);
            };
            var title=translated(key);
            return title!=null?title:fallback(type);
        }
        static Component describe(ItemStack stack) {
            var gun=IGun.getIGunOrNull(stack);
            if (gun!=null) {
                var index=TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).orElseThrow();
                return info("gun",name("ammo",index.getGunData().getAmmoId()),
                        gun.getCurrentAmmoCount(stack)+(gun.hasBulletInBarrel(stack)?1:0));
            }
            var attachment=IAttachment.getIAttachmentOrNull(stack);
            var ammo=IAmmo.getIAmmoOrNull(stack);
            if (attachment==null && ammo==null) return fallback("gear");
            var names=new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            for (var entry:TimelessAPI.getAllClientGunIndex()) {
                if (ammo!=null) {
                    if (!ammo.getAmmoId(stack).equals(entry.getValue().getGunData().getAmmoId())) continue;
                } else {
                    var base=GunItemBuilder.create().setId(entry.getKey()).build();
                    var model=IGun.getIGunOrNull(base);
                    if (model==null || !model.allowAttachmentType(base,attachment.getType(stack))
                            || !model.allowAttachment(base,stack)) continue;
                }
                var title=translated(entry.getValue().getName());
                if (title!=null) names.add(title.getString());
            }
            return names.isEmpty()?info("no_matches"):info(attachment==null?"ammo":"attachment",String.join(", ",names));
        }
    }
}
