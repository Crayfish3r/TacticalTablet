package com.makar.utopia.boundary;

import com.makar.utopia.survival.Supplies;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraftforge.registries.ForgeRegistries;

final class DeathCause {
    private static final String ROLE="utopiaDeathRole";
    enum Role { BANDIT, FACTORY, PIER, NORTH }
    private DeathCause() {}

    static void identify(Entity npc,Role role) {
        if (npc!=null) npc.getPersistentData().putString(ROLE,role.name());
    }

    private static Entity owner(Entity entity) {
        if (entity instanceof Projectile projectile && projectile.getOwner()!=null) return projectile.getOwner();
        if (entity instanceof OwnableEntity pet && pet.getOwner()!=null) return pet.getOwner();
        return entity;
    }

    static String describe(ServerPlayer victim,DamageSource source) {
        if (source.is(Supplies.ALCOHOL_OVERDOSE)) return "Наклюкался...";
        var attacker=owner(source.getEntity());
        if (attacker==null) attacker=owner(source.getDirectEntity());
        if (attacker instanceof ServerPlayer player && player!=victim && !(player instanceof net.minecraftforge.common.util.FakePlayer))
            return "Игрок "+player.getGameProfile().getName();
        if (attacker!=null && attacker!=victim) {
            String role=attacker.getPersistentData().getString(ROLE);
            if (!role.isEmpty()) return switch (role) {
                case "NORTH" -> "Участник группы «СЕВЕР»";
                case "FACTORY" -> "Гарнизон Завода";
                case "PIER" -> "Гарнизон Причала";
                default -> "Бандит";
            };
            var type=ForgeRegistries.ENTITY_TYPES.getKey(attacker.getType());
            if (type!=null && (type.getNamespace().contains("npc") || type.getPath().contains("npc"))) return "Бандит";
        }
        String id=source.typeHolder().unwrapKey().map(k->k.location().getPath()).orElse("");
        return switch (id) {
            case "fall","stalagmite" -> "Падение с высоты";
            case "in_fire","on_fire","campfire","hot_floor" -> "Ожоги";
            case "lava" -> "Лава";
            case "drown" -> "Утопление";
            case "starve" -> "Голод";
            case "in_wall","cramming" -> "Удушье";
            case "out_of_world","outside_border" -> "Падение за пределы мира";
            case "freeze" -> "Переохлаждение";
            case "explosion","player_explosion","bad_respawn_point" -> "Взрыв";
            case "lightning_bolt" -> "Удар молнии";
            case "falling_block","falling_anvil","falling_stalactite" -> "Падение тяжёлого предмета";
            case "wither" -> "Иссушение";
            case "cactus","sweet_berry_bush","thorns" -> "Колючки";
            case "fly_into_wall" -> "Столкновение";
            case "magic","indirect_magic" -> ailment(victim);
            default -> attacker instanceof LivingEntity && attacker!=victim ? "Нападение" : "Смертельное ранение";
        };
    }

    private static String ailment(ServerPlayer player) {
        boolean trauma=false;
        for (var effect:player.getActiveEffects()) {
            var id=ForgeRegistries.MOB_EFFECTS.getKey(effect.getEffect());
            if (id==null || !id.getNamespace().equals("moderndamage")) continue;
            if (id.getPath().endsWith("_bleeding")) return "Кровопотеря";
            if (id.getPath().endsWith("_trauma")) trauma=true;
        }
        return trauma?"Тяжёлая травма":"Отравление";
    }
}
