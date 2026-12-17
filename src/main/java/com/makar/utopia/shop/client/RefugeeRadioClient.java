package com.makar.utopia.shop.client;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.Conversation;
import com.makar.utopia.shop.ShopNetwork;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.UUID;

/** A single pending personal radio page. Never replaces an unrelated screen.
 * Server remains authoritative over the deadline and the answer. Client thread only. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID,value=Dist.CLIENT)
public final class RefugeeRadioClient {
    private static final long LOCAL_LIMIT=120_000L;
    private static Conversation.Page pending;
    private static Screen displayed;
    private static UUID displayedId;
    private static UUID offerId;
    private static long localUntil;
    private static ClientPacketListener connection;
    private static Object dimension;
    private RefugeeRadioClient() {}

    static boolean accept(Conversation.Page page) {
        if (page.view()!=Conversation.View.RADIO || page.revision()!=ShopNetwork.REFUGEE_RADIO_REVISION) return false;
        var mc=Minecraft.getInstance();
        if (mc.getConnection()==null || mc.level==null || mc.player==null) return true;
        if (connection!=mc.getConnection() || !mc.level.dimension().equals(dimension)) {
            reset(mc);
            connection=mc.getConnection(); dimension=mc.level.dimension();
        }
        if (page.answers().isEmpty()) {
            if (page.session().equals(offerId)) {
                Utopia.LOGGER.info("[LastSignal] CLIENT_CANCEL attempt={}",offerId);
                reset(mc);
            }
            return true;
        }
        if (page.answers().size()!=2) return true;
        if (!page.session().equals(offerId)) {
            reset(mc);
            connection=mc.getConnection(); dimension=mc.level.dimension();
            offerId=page.session(); localUntil=Util.getMillis()+LOCAL_LIMIT;
        }
        if (Util.getMillis()>=localUntil) return true;
        if (displayed!=null && mc.screen==displayed && page.session().equals(displayedId)) {
            acknowledge(page.session()); // A lost ACK can be retried without reopening the UI.
            return true;
        }
        boolean first=pending==null;
        pending=page;
        if (first) Utopia.LOGGER.info("[LastSignal] CLIENT_RECEIVED attempt={} screen={}",offerId,
                mc.screen==null?"none":mc.screen.getClass().getSimpleName());
        tryOpen(mc);
        return true;
    }

    private static void acknowledge(UUID id) {
        ShopNetwork.choose(new Conversation.Selection(-1,id,ShopNetwork.REFUGEE_RADIO_REVISION,
                ShopNetwork.REFUGEE_RADIO_SHOWN));
    }

    private static void tryOpen(Minecraft mc) {
        if (pending==null || mc.screen!=null || mc.player==null || !mc.player.isAlive()
                || mc.player.containerMenu!=mc.player.inventoryMenu || !mc.player.inventoryMenu.getCarried().isEmpty()) return;
        var page=pending;
        RadioScreen.open(page);
        if (!(mc.screen instanceof RadioScreen)) return;
        displayed=mc.screen; displayedId=page.session(); pending=null;
        Utopia.LOGGER.info("[LastSignal] CLIENT_SHOWN attempt={}",displayedId);
        acknowledge(displayedId);
    }

    private static void reset(Minecraft mc) {
        Screen previous=displayed;
        pending=null; displayed=null; displayedId=null; offerId=null;
        localUntil=0; connection=null; dimension=null;
        if (previous!=null && mc.screen==previous) mc.setScreen(null);
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase!=TickEvent.Phase.END || offerId==null) return;
        var mc=Minecraft.getInstance();
        if (mc.getConnection()!=connection || mc.level==null || !mc.level.dimension().equals(dimension)
                || mc.player==null || !mc.player.isAlive() || Util.getMillis()>=localUntil) {
            reset(mc); return;
        }
        if (displayed!=null && mc.screen!=displayed) {
            Utopia.LOGGER.info("[LastSignal] CLIENT_CLOSED attempt={}",displayedId);
            displayed=null; displayedId=null;
        }
        tryOpen(mc);
    }
}
