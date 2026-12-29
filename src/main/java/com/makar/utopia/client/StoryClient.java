package com.makar.utopia.client;

import com.makar.utopia.Utopia;
import com.makar.utopia.crate.FallingCrateEntity;
import com.makar.utopia.crate.IndustrialCrateBlock;
import com.makar.utopia.shop.Shop;
import com.makar.utopia.shop.StoryNetwork;
import com.makar.utopia.shop.Waypoints.Pin;
import com.makar.utopia.tutorial.StoryRules.Phase;
import com.makar.utopia.tutorial.NewPlayerRules;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import java.util.UUID;
import com.makar.utopia.tutorial.StoryRules.Point;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import com.mojang.blaze3d.vertex.BufferBuilder;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import static com.makar.utopia.tutorial.StoryRules.*;

/** A private visual scene: no fake blocks in client chunks and no entity added to the client world.
 * Only a server-issued phase/token can initiate an authorized crate interaction. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID,value=Dist.CLIENT)
public final class StoryClient {
    private static ClientLevel level;
    private static Object player;
    private static StoryNetwork.Snapshot state;
    private static FallingCrateEntity model;
    private static MultiBufferSource.BufferSource privateBuffers;
    private static long received, nextRequest, warningUntil;
    private static long nextCompletionAck, safeAfter, chapterAccentUntil;
    private static int completedChapter;
    private static final UUID NONE=new UUID(0,0);
    private static UUID confirmedCompletion=NONE,lastRadioToken=NONE;
    private StoryClient() {}
    public static void accept(StoryNetwork.Snapshot packet) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null || !packet.dimension().equals(mc.level.dimension().location().toString())) return;
        context(mc);
        if (state!=null && !state.warned() && packet.warned()) warningUntil=Util.getMillis()+12_000;
        if (state!=null) {
            int oldChapter=NewPlayerRules.chapter(state.phase()),chapter=NewPlayerRules.chapter(packet.phase());
            if (!NONE.equals(packet.completion()) && NONE.equals(state.completion()))
                sound(Utopia.NOTICE.get(),0.75f,0.30f);
            else if (oldChapter>0 && chapter>oldChapter) {
                completedChapter=chapter-1; chapterAccentUntil=Util.getMillis()+2500;
                sound(Utopia.NOTICE.get(),0.85f,0.28f);
            } else if (state.phase()==Phase.RADIO && packet.phase()==Phase.WHISKEY_READY)
                sound(Utopia.BEEP.get(),0.9f,0.24f);
        }
        if (!packet.completion().equals(confirmedCompletion)) { confirmedCompletion=NONE; nextCompletionAck=0; }
        state=packet; received=Util.getMillis();
    }
    private static void context(Minecraft mc) {
        if (level!=mc.level || player!=mc.player) {
            level=mc.level; player=mc.player; state=null; model=null; nextRequest=received=warningUntil=0;
            confirmedCompletion=NONE; nextCompletionAck=safeAfter=chapterAccentUntil=0; completedChapter=0;
        }
    }
    private static boolean valid(Minecraft mc) {
        return mc.level!=null && mc.player!=null && mc.getConnection()!=null && mc.player.isAlive()
                && !mc.player.isCreative() && !mc.player.isSpectator();
    }
    private static Phase phase() { return state==null?Phase.LEGACY:state.phase(); }
    static boolean active() { return state!=null && phase().active(); }
    static boolean onboarding() { return ready(Minecraft.getInstance()) && state.onboarding(); }
    static boolean warning() { return phase()==Phase.PARCEL && Util.getMillis()<warningUntil; }
    static int chapter() { return NewPlayerRules.chapter(phase()); }
    static String chapterCaption() { return Util.getMillis()<chapterAccentUntil?"ГЛАВА "+completedChapter+" ЗАВЕРШЕНА":"СЮЖЕТ"; }
    private static void sound(net.minecraft.sounds.SoundEvent sound,float pitch,float volume) {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(sound,pitch,volume));
    }
    public static void radioShown(UUID token) {
        if (!ready(Minecraft.getInstance()) || phase()!=Phase.RADIO || !state.token().equals(token) || token.equals(lastRadioToken)) return;
        lastRadioToken=token; sound(Utopia.SCAN.get(),0.9f,0.35f);
    }
    static boolean welcomeValid(UUID token) {
        return ready(Minecraft.getInstance()) && state.welcome() && token.equals(state.token());
    }
    static boolean completionValid(UUID token) {
        return ready(Minecraft.getInstance()) && !NONE.equals(token) && token.equals(state.completion());
    }
    static void confirmCompletion(UUID token) {
        if (!completionValid(token)) return;
        confirmedCompletion=token;
        nextCompletionAck=Util.getMillis()+5000;
        StoryNetwork.confirmCompletion(token);
    }
    static boolean training() { return state!=null && phase()==Phase.TRAIN; }
    private static boolean ready(Minecraft mc) { return valid(mc) && state!=null && level==mc.level && player==mc.player && !SpawnCurtain.active(); }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) {
        if (e.phase!=TickEvent.Phase.END) return;
        var mc=Minecraft.getInstance(); context(mc);
        if (!valid(mc) || SpawnCurtain.active()) return;
        long now=Util.getMillis();
        if (state==null && now>=nextRequest) { nextRequest=now+5_000; StoryNetwork.request(); }
        if (mc.player.hurtTime>0) safeAfter=now+3000;
        if (state==null) return;
        if (state.welcome()) {
            if (ready(mc) && now>=safeAfter && mc.screen==null && mc.isWindowActive()
                    && mc.player.containerMenu==mc.player.inventoryMenu && mc.player.inventoryMenu.getCarried().isEmpty()
                    && mc.getWindow().getGuiScaledHeight()>=110 && mc.getWindow().getGuiScaledWidth()>=180)
                mc.setScreen(new StoryWelcomeScreen(state.token()));
            return;
        }
        if (NONE.equals(state.completion())) return;
        if (state.completion().equals(confirmedCompletion)) {
            if (now>=nextCompletionAck) { nextCompletionAck=now+5000; StoryNetwork.confirmCompletion(confirmedCompletion); }
            return;
        }
        if (ready(mc) && now>=safeAfter && mc.screen==null && mc.isWindowActive() && !mc.options.hideGui
                && !mc.player.isUsingItem() && mc.player.containerMenu==mc.player.inventoryMenu
                && mc.player.inventoryMenu.getCarried().isEmpty() && mc.getWindow().getGuiScaledHeight()>=110
                && mc.getWindow().getGuiScaledWidth()>=180)
            mc.setScreen(new StoryCompletionScreen(state.completion(),state.capital()));
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
        state=null; level=null; player=null; model=null; nextRequest=received=warningUntil=0;
        confirmedCompletion=NONE; nextCompletionAck=safeAfter=chapterAccentUntil=0; completedChapter=0;
    }
    private static Point station(Shop.Station station) { var at=station.position(); return new Point(at.getX(),at.getY(),at.getZ()); }
    private static Point target(Phase phase) {
        return switch(phase) {
            case PORT_WAIT -> WATCH;
            case PORT_FALLING,PORT_READY,PORT_OPEN -> PORT;
            case RETURN,ROUTE -> station(Shop.Station.HILL);
            case PARCEL -> station(Shop.Station.MARKET);
            case TRAIN -> station(Shop.Station.EDIK);
            case WHISKEY_READY,WHISKEY_OPEN -> WHISKEY;
            default -> null;
        };
    }
    static Pin guide() {
        var mc=Minecraft.getInstance();
        if (!ready(mc) || mc.screen!=null || mc.options.hideGui) return null;
        if (state.guide()!=StoryNetwork.Guide.NONE) {
            var at=station(state.guide()==StoryNetwork.Guide.DOC?Shop.Station.MEDICAL:Shop.Station.HILL);
            String title=switch(state.guide()) {
                case DOC -> "Док • Забери бандажи";
                case TOOL -> "Бодян • Монтировка";
                case PARCEL -> "Бодян • Восстанови посылку";
                case SAMPLE -> "Бодян • Восстанови находку";
                case BOTTLE -> "Бодян • Восстанови бутылку";
                case CHOICE -> "Бодян • Один из трёх торговцев";
                default -> "Бодян • Поговори с торговцем";
            };
            return new Pin(at.x(),at.y(),at.z(),0xffa6c58e,title,true);
        }
        var at=target(phase()); if (at==null) return null;
        String title=switch(phase()) {
            case PORT_WAIT -> "Порт • Место ожидания";
            case PORT_FALLING,PORT_READY,PORT_OPEN -> "Учебный груз";
            case RETURN,ROUTE -> "Бодян";
            case PARCEL -> "Спектр • Посылка";
            case TRAIN -> "Эдик • Тренировочный лагерь";
            case WHISKEY_READY,WHISKEY_OPEN -> "Груз Спектра";
            default -> "Поручение";
        };
        return new Pin(at.x(),at.y(),at.z(),0xffa6c58e,title,true);
    }
    static String title() {
        if (Util.getMillis()<warningUntil && phase()==Phase.PARCEL) return "Опасность • Бандиты";
        if (state!=null && state.guide()!=StoryNetwork.Guide.NONE && phase()==Phase.INTRO) return "Знакомство с Холмом";
        return switch(phase()) {
            case PORT_WAIT,PORT_FALLING,PORT_READY,PORT_OPEN,RETURN -> "Первая ходка";
            case ROUTE,PARCEL -> "Новый рейс";
            case TRAIN -> "Тренировка у Эдика";
            case RADIO,WHISKEY_READY,WHISKEY_OPEN -> "Груз Спектра";
            case CHOICE -> "Цена выживания";
            default -> "";
        };
    }
    static String hint() {
        var mc=Minecraft.getInstance(); if (!ready(mc)) return null;
        if (Util.getMillis()<warningUntil && phase()==Phase.PARCEL)
            return "На нейтральной территории в любой момент могут встретиться агрессивные бандиты. Будьте начеку.";
        if (state.welcome() || phase()==Phase.INTRO && !TutorialClient.introReady()) return null;
        String guide=switch(state.guide()) {
            case BODYAN -> "Поговорите с Бодяном (ПКМ). Если закрыли диалог, снова подойдите к нему.";
            case DOC -> "Поговорите с Доком и получите оплаченные бандажи.";
            case TOOL -> "Нужна монтировка. Идите к Бодяну. Shift + ПКМ — магазин; если нет денег, поговорите с ним.";
            case PARCEL -> "Посылка потеряна. Вернитесь к Бодяну за новой.";
            case SAMPLE -> "Учебная находка потеряна. Бодян может один раз восстановить образец.";
            case BOTTLE -> "Бутылка потеряна. Поговорите с торговцем, чтобы восстановить груз.";
            case CHOICE -> "Отдайте бутылку одному из трёх торговцев. Метка ведёт к Бодяну; можно выбрать Дока или Спектра.";
            default -> null;
        };
        if (guide!=null) return guide;
        return switch(phase()) {
            case PORT_WAIT -> "Идите на площадку ожидания в Порту. Возьмите монтировку перед вылазкой.";
            case PORT_FALLING -> "Посмотрите вверх в сторону метки: груз спускается на парашюте. Дождитесь приземления.";
            case PORT_READY,WHISKEY_READY -> "Подойдите к ящику, возьмите монтировку в основную руку и нажмите ПКМ по ящику.";
            case PORT_OPEN,WHISKEY_OPEN -> remaining()>0?"Подождите, добыча поступит автоматически.":"Добыча поступит автоматически. Если рюкзак полон, освободите место.";
            case RETURN -> "Вернитесь к Бодяну. Продайте находку через вкладку «Продажа».";
            case ROUTE -> "Поговорите с Бодяном: у него есть ещё одно дело.";
            case PARCEL -> "Отнесите посылку Спектру на Чёрный рынок и спросите про поставки для Холма.";
            case TRAIN -> "Идите к Эдику по метке. Изучите один доступный новый приём за жетон Спектра.";
            case RADIO -> "Ожидайте связь по рации. Закройте меню, чтобы принять вызов.";
            case CHOICE -> "Отдайте бутылку Бодяну, Доку или Спектру.";
            default -> null;
        };
    }
    private static long remaining() { return state==null?0:Math.max(0,state.remaining()-(Util.getMillis()-received)); }
    private static Point crate(Phase phase) { return phase.port()?PORT:WHISKEY; }
    private static BlockPos block(Point at) { return new BlockPos(at.x(),at.y(),at.z()); }
    private static boolean drawable(Minecraft mc,Point at) {
        if (!mc.level.hasChunkAt(block(at))) return false;
        var block=mc.level.getBlockState(block(at));
        return block.isAir() || block.is(Utopia.INDUSTRIAL_CRATE.get());
    }
    /** Render the actual existing crate/parachute models for this player only. */
    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc=Minecraft.getInstance();
        if (!ready(mc)) return;
        Phase phase=phase(); if (phase!=Phase.PORT_FALLING && !phase.crate()) return;
        Point at=crate(phase); if (!drawable(mc,at) || !near(mc.player.getX(),mc.player.getY(),mc.player.getZ(),at,96)) return;
        var pose=event.getPoseStack(); var eye=event.getCamera().getPosition(); if (privateBuffers==null) privateBuffers=MultiBufferSource.immediate(new BufferBuilder(4096));
        var buffers=privateBuffers;
        pose.pushPose();
        try {
            if (phase==Phase.PORT_FALLING) {
                if (model==null) model=Utopia.FALLING_CRATE.get().create(mc.level);
                if (model==null) return;
                double y=at.y()+DROP_HEIGHT*remaining()/(DROP_TICKS*50.0);
                model.setPos(at.x()+.5,y,at.z()+.5); model.tickCount=mc.player.tickCount;
                pose.translate(at.x()+.5-eye.x,y-eye.y,at.z()+.5-eye.z);
                mc.getEntityRenderDispatcher().getRenderer(model).render(model,0,event.getPartialTick(),pose,buffers,LightTexture.FULL_BRIGHT);
            } else {
                // A real crate may already occupy the fixed location. Do not edit or replace it.
                // A small vertical offset avoids coplanar faces; the private model supplies the opening pose.
                boolean real=mc.level.getBlockState(block(at)).is(Utopia.INDUSTRIAL_CRATE.get());
                pose.translate(at.x()-eye.x,at.y()-eye.y+(real?.015:0),at.z()-eye.z);
                if (!real || phase.opening()) mc.getBlockRenderer().renderSingleBlock(IndustrialCrateBlock.storyState(phase.opening(),remaining()==0),
                        pose,buffers,LightTexture.FULL_BRIGHT,OverlayTexture.NO_OVERLAY);
                LevelRenderer.renderLineBox(pose,buffers.getBuffer(RenderType.lines()),new AABB(.02,-.02,.02,.98,.92,.98),.65f,.85f,.48f,1f);
            }
        } finally { pose.popPose(); buffers.endBatch(); }
    }
    /** A local hit test for the non-colliding personal model. The server verifies the real position and LOS again. */
    @SubscribeEvent public static void click(InputEvent.InteractionKeyMappingTriggered event) {
        var mc=Minecraft.getInstance();
        if (!event.isUseItem() || !ready(mc) || mc.screen!=null
                || !phase().crate()) return;
        Point at=crate(phase()); if (!drawable(mc,at)) return;
        var eye=mc.player.getEyePosition(); var end=eye.add(mc.player.getViewVector(1).scale(5));
        var box=new AABB(at.x()+.0625,at.y(),at.z()+.0625,at.x()+.9375,at.y()+.875,at.z()+.9375);
        var hit=box.clip(eye,end); if (hit.isEmpty()) return;
        if (mc.hitResult!=null && mc.hitResult.getType()!=HitResult.Type.MISS
                && mc.hitResult.getLocation().distanceToSqr(eye)+.02<hit.get().distanceToSqr(eye)) {
            if (!(mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult b) || !b.getBlockPos().equals(block(at))) return;
        }
        event.setCanceled(true); event.setSwingHand(false);
        if (!phase().opening() && event.getHand()==net.minecraft.world.InteractionHand.MAIN_HAND) StoryNetwork.use(phase(),state.token());
    }
}
