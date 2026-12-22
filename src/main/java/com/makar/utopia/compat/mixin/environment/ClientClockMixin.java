package com.makar.utopia.compat.mixin.environment;

import com.makar.utopia.environment.WorldClock;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.LevelTimeAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(value = ClientLevel.class, remap = false)
abstract class ClientClockMixin implements WorldClock.Source, LevelTimeAccess {
    @Unique private final WorldClock utopia$time = new WorldClock();

    @Override public WorldClock utopia$clock() { return utopia$time; }

    @Group(name = "utopiaClientDay", min = 1, max = 1)
    @ModifyArg(method = "tickTime()V", index = 0, require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;setDayTime(J)V"))
    private long utopia$advanceDev(long next) { return utopia$time.advance(next, true); }

    @Group(name = "utopiaClientDay", min = 1, max = 1)
    @ModifyArg(method = "m_104826_()V", index = 0, require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;m_104746_(J)V"))
    private long utopia$advanceSrg(long next) { return utopia$time.advance(next, true); }

    // ClientLevel inherits this default method. Only interpolate the rendering angle.
    @Override public float getTimeOfDay(float partialTick) {
        if (utopia$time == null) return dimensionType().timeOfDay(dayTime());
        var level = (ClientLevel) (Object) this;
        return utopia$time.angle(level.dimensionType(), level.getDayTime(), partialTick,
                level.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT));
    }
}
