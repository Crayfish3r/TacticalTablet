package com.makar.utopia.voice;

import de.maxhenkel.voicechat.api.ForgeVoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStoppedEvent;
import java.util.List;
import java.util.UUID;

/** Discovered by Simple Voice Chat, never explicitly loaded by Utopia.
 * Compiled against the API embedded in the supplied 2.6.28 Forge JAR. */
@ForgeVoicechatPlugin
public final class UtopiaVoicePlugin implements VoicechatPlugin {
    @Override public String getPluginId(){return "utopia";}
    @Override public void registerEvents(EventRegistration registration){
        registration.registerEvent(VoicechatServerStartedEvent.class,e->VoiceAccess.start(new Adapter(e.getVoicechat())));
        registration.registerEvent(VoicechatServerStoppedEvent.class,e->VoiceAccess.stop());
        registration.registerEvent(de.maxhenkel.voicechat.api.events.MicrophonePacketEvent.class,UtopiaVoicePlugin::staffFilter);
        registration.registerEvent(de.maxhenkel.voicechat.api.events.EntitySoundPacketEvent.class,UtopiaVoicePlugin::staffFilter);
        registration.registerEvent(de.maxhenkel.voicechat.api.events.LocationalSoundPacketEvent.class,UtopiaVoicePlugin::staffFilter);
        registration.registerEvent(de.maxhenkel.voicechat.api.events.StaticSoundPacketEvent.class,UtopiaVoicePlugin::staffFilter);
    }
    private static boolean staffBlocked(de.maxhenkel.voicechat.api.VoicechatConnection connection){
        return connection!=null&&connection.getPlayer()!=null&&com.makar.utopia.shop.StaffPolicy.voiceBlocked(connection.getPlayer().getUuid());
    }
    private static void staffFilter(de.maxhenkel.voicechat.api.events.PacketEvent<?> event){
        if(staffBlocked(event.getSenderConnection())||staffBlocked(event.getReceiverConnection()))event.cancel();
    }
    private record Adapter(VoicechatServerApi api) implements VoiceAccess.Provider {
        @Override public VoiceAccess.Status status(UUID player){
            var connection=api.getConnectionOf(player);
            // In this API null can mean the state was not initialized, not a missing mod.
            if(connection==null)return VoiceAccess.Status.UNKNOWN;
            if(!connection.isInstalled())return VoiceAccess.Status.NOT_INSTALLED;
            if(!connection.isConnected())return VoiceAccess.Status.DISCONNECTED;
            if(connection.isDisabled())return VoiceAccess.Status.DISABLED;
            return VoiceAccess.Status.CONNECTED;
        }
        @Override public List<String> differences(){
            var config=api.getServerConfig();
            return VoicePolicy.differences(config::getValue);
        }
    }
}
