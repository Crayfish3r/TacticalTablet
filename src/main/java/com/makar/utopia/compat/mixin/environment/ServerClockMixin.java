package com.makar.utopia.compat.mixin.environment;

import com.makar.utopia.environment.WorldClock;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(value = ServerLevel.class, remap = false)
abstract class ServerClockMixin implements WorldClock.Source {
    @Unique private final WorldClock utopia$time = new WorldClock();

    @Override public WorldClock utopia$clock() { return utopia$time; }

    @Group(name = "utopiaServerDay", min = 1, max = 1)
    @ModifyArg(method = "tickTime()V", index = 0, require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;setDayTime(J)V"))
    private long utopia$advanceDev(long next) { return utopia$time.advance(next, false); }

    @Group(name = "utopiaServerDay", min = 1, max = 1)
    @ModifyArg(method = "m_8809_()V", index = 0, require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;m_8615_(J)V"))
    private long utopia$advanceSrg(long next) { return utopia$time.advance(next, false); }
}
