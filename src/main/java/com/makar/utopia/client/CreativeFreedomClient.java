package com.makar.utopia.client;

import net.minecraft.client.Minecraft;

public final class CreativeFreedomClient {
    private CreativeFreedomClient() {}

    /** Presentation only. The permission level and debug flag arrive in vanilla server packets. */
    public static boolean active() {
        var player = Minecraft.getInstance().player;
        return player != null && player.isCreative() && player.hasPermissions(2) && !player.isReducedDebugInfo();
    }
}
