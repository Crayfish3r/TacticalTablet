package com.makar.utopia.voice;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Optional API boundary. This class has no references to SVC or Forge classes.
 * Query only on the owning Minecraft server thread. No audio, world or player objects
 * cross this boundary. Future radio integrations can use the same lifecycle. */
public final class VoiceAccess {
    public enum Status { MOD_ABSENT, UNAVAILABLE, UNKNOWN, NOT_INSTALLED, DISCONNECTED, DISABLED, CONNECTED, API_ERROR }
    interface Provider {
        Status status(UUID player);
        List<String> differences();
    }
    // SVC may notify lifecycle on its own thread; publish one immutable adapter.
    private static volatile Provider provider;
    private VoiceAccess() {}
    static void start(Provider next){provider=Objects.requireNonNull(next);}
    static void stop(){provider=null;}
    public static boolean active(){return provider!=null;}
    public static Status status(UUID player){
        var current=provider;
        return current==null?Status.UNAVAILABLE:current.status(Objects.requireNonNull(player));
    }
    public static List<String> differences(){
        var current=provider;
        if(current==null)throw new IllegalStateException("Voice server API unavailable");
        return current.differences();
    }
}
