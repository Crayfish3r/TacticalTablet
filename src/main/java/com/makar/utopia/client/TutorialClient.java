package com.makar.utopia.client;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.Shop;
import com.makar.utopia.shop.QuestItem;
import com.makar.utopia.shop.TrainingMenu;
import com.makar.utopia.shop.TrainingSkill;
import com.makar.utopia.shop.TutorialNetwork;
import com.makar.utopia.shop.Waypoints.Pin;
import com.makar.utopia.tutorial.TutorialProgress;
import com.makar.utopia.tutorial.TutorialRules;
import com.makar.utopia.tutorial.TutorialRules.Step;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

/** Client observations are cosmetic. The server alone records committed trades, training and opening. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID,value=Dist.CLIENT)
public final class TutorialClient {
    private static final TutorialProgress PROGRESS=new TutorialProgress();
    private static final long RETRY=10_000, BATCH=1_000;
    private static ClientLevel level;
    private static boolean playable, trainerResources, hasCrowbar, hasToken, trainerUnavailable;
    private static long nextSend,lastSend,suppressedUntil;
    private static long medicalUntil,nextMedicalHint;
    private static boolean holdingMedical;
    private TutorialClient() {}

    public static void accept(TutorialNetwork.Snapshot snapshot) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || !mc.level.dimension().location().toString().equals(snapshot.dimension())) return;
        PROGRESS.accept(snapshot.available(),snapshot.enabled(),snapshot.done());
        if (PROGRESS.pending()==0) nextSend=0;
    }
    static void observe(Step step) {
        if (!PROGRESS.observe(step)) return;
        long now=Util.getMillis();
        if (nextSend==0 || nextSend>now+BATCH) nextSend=Math.max(now,lastSend+BATCH);
    }
    public static void shopOpened(int trader) {
        if (trader==0) observe(Step.HILL_SHOP);
    }
    static void marketSelected() {
        if (TutorialRules.introDone(PROGRESS.effective()) && TutorialRules.done(PROGRESS.effective(),Step.HILL_SHOP)) observe(Step.MARKET_DATA);
    }
    static void marketHistory() {
        if (TutorialRules.done(PROGRESS.effective(),Step.MARKET_DATA)) observe(Step.MARKET_HISTORY);
    }
    static boolean introReady() { return TutorialRules.introDone(PROGRESS.effective()); }
    public static String shopHint(boolean selling) {
        var mc=Minecraft.getInstance();
        if (!canRender(mc) || !TutorialRules.introDone(PROGRESS.effective())) return "";
        var step=selling?Step.SELL:Step.BUY;
        if (TutorialRules.done(PROGRESS.effective(),step)) return "";
        return selling?"Обучение: выберите предмет и количество для продажи.":"Обучение: выберите товар, проверьте цену и запас.";
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase!=TickEvent.Phase.END) return;
        var mc=Minecraft.getInstance();
        boolean valid=mc.level!=null && mc.player!=null && mc.getConnection()!=null && mc.player.isAlive()
                && !mc.player.isCreative() && !mc.player.isSpectator();
        if (level!=mc.level || valid!=playable) {
            level=mc.level; playable=valid;
            PROGRESS.contextChanged(); nextSend=lastSend=0; suppressedUntil=0;
            medicalUntil=nextMedicalHint=0; holdingMedical=false; NewPlayerHud.clear();
            trainerResources=hasCrowbar=hasToken=trainerUnavailable=false;
        }
        if (!valid || SpawnCurtain.active()) return;
        long now=Util.getMillis();
        if (mc.player.hurtTime>0) suppressedUntil=now+5_000;
        if (mc.screen instanceof TabletPrototypeScreen && TabletPrototypeClient.isOpen()) observe(Step.TABLET);
        if (PROGRESS.active() && mc.player.tickCount%10==0) {
            int fuses=0; boolean battery=false,token=false,crowbar=false;
            for (var stack:mc.player.getInventory().items) {
                if (stack.is(QuestItem.ELECTRIC_FUSE.item())) fuses+=stack.getCount();
                else if (stack.is(QuestItem.INDUSTRIAL_BATTERY.item())) battery=true;
                else if (stack.is(Utopia.TRAINER_TOKEN.get())) token=true;
                else if (stack.is(Utopia.CROWBAR.get())) crowbar=true;
            }
            hasToken=token; trainerResources=token||battery||fuses>=2; hasCrowbar=crowbar||mc.player.getOffhandItem().is(Utopia.CROWBAR.get());
        }
        if (!PROGRESS.known() || PROGRESS.active() && PROGRESS.pending()!=0) {
            if (now<nextSend || now<lastSend+BATCH) return;
            TutorialNetwork.request(PROGRESS.pending());
            lastSend=now; nextSend=now+RETRY;
        }
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        PROGRESS.reset();level=null;playable=false;nextSend=lastSend=suppressedUntil=0;
        medicalUntil=nextMedicalHint=0; holdingMedical=false; NewPlayerHud.clear();
        trainerResources=hasCrowbar=hasToken=trainerUnavailable=false;
    }
    private static boolean holdingBandage(Minecraft mc) {
        var id=ForgeRegistries.ITEMS.getKey(mc.player.getMainHandItem().getItem());
        return id!=null && id.toString().equals("moderndamage:israeli_bandage");
    }
    private static Step worldStep(Minecraft mc,int mask) { return worldStep(mc,mask,holdingBandage(mc)); }
    private static Step worldStep(Minecraft mc,int mask,boolean bandage) {
        return TutorialRules.world(mask,ContractPanel.tutorialStage("welcome",1),ContractPanel.tutorialStage("beyond",1),
                mc.player.getMainHandItem().is(Utopia.CROWBAR.get()),bandage,StoryClient.training() && ModList.get().isLoaded("parcool") && !trainerUnavailable,
                trainerResources,ContractPanel.tutorialStage("beyond",2));
    }
    /** Temporary guide, never added to saved player pins or editable from the map. */
    static Pin guide() {
        var mc=Minecraft.getInstance();
        if (mc.screen!=null || !canRender(mc) || !TutorialRules.introDone(PROGRESS.confirmed())) return null;
        var step=worldStep(mc,PROGRESS.confirmed());
        if (step==null) return null;
        Shop.Station station=switch(step) { case HILL_SHOP,SELL -> Shop.Station.HILL;case DOC -> Shop.Station.MEDICAL;case EDIK -> Shop.Station.EDIK;default -> null; };
        if (station==null) return null;
        var at=station.position();
        String title=switch(station) { case HILL -> "Бодян • обучение";case MEDICAL -> "Док • обучение";case EDIK -> "Эдик • обучение";default -> "Обучение"; };
        return new Pin(at.getX(),at.getY(),at.getZ(),0xffa6c58e,title,true);
    }
    @SubscribeEvent public static void worldHud(RenderGuiEvent.Post event) {
        var mc=Minecraft.getInstance(); var g=event.getGuiGraphics(); var surface=NewPlayerHud.Surface.WORLD;
        if (mc.screen!=null || !playable || mc.player==null || !mc.player.isAlive() || mc.options.hideGui
                || SpawnCurtain.active() || !mc.isWindowActive()) { NewPlayerHud.clear(surface); return; }
        boolean protectedPlayer=StoryClient.onboarding();
        if (protectedPlayer) NewPlayerHud.protection(g); // independent of Smart Hints
        else if (!mc.options.renderDebug) TabletMapState.renderProtection(g);
        int y=27;
        if (!PROGRESS.active() || mc.player.isUsingItem()) { NewPlayerHud.clear(surface); return; }
        long now=Util.getMillis();
        boolean holding=holdingBandage(mc) && !TutorialRules.done(PROGRESS.effective(),Step.MED_USE);
        if (holding && !holdingMedical && now>=nextMedicalHint) {
            medicalUntil=now+6000; nextMedicalHint=now+20000;
        }
        if (!holding) medicalUntil=0;
        holdingMedical=holding;
        boolean medical=holding && now<medicalUntil;
        String story=StoryClient.hint();
        if (story!=null && StoryClient.warning()) {
            NewPlayerHud.render(g,surface,new NewPlayerHud.Hint("ВАЖНО",StoryClient.title(),worldKeys(story),"",NewPlayerHud.WARNING),8,y,196,Integer.MAX_VALUE); return;
        }
        if (medical) {
            draw(g,surface,Step.MED_USE,worldKeys(Step.MED_USE.text),196,8,y,Integer.MAX_VALUE); return;
        }
        if (now<suppressedUntil) { NewPlayerHud.clear(surface); return; }
        if (story!=null) {
            NewPlayerHud.render(g,surface,new NewPlayerHud.Hint(StoryClient.chapterCaption(),StoryClient.title(),worldKeys(story),StoryClient.chapter()+"/6",NewPlayerHud.GOLD),8,y,196,Integer.MAX_VALUE); return;
        }
        Step step=worldStep(mc,PROGRESS.effective(),false);
        if (step==null) { NewPlayerHud.render(g,surface,null,8,y,196,Integer.MAX_VALUE); return; }
        String message=step.text;
        if (step==Step.TABLET && TutorialRules.done(PROGRESS.effective(),Step.TABLET)) message="Нажмите TAB, чтобы завершить знакомство с планшетом.";
        if (step==Step.CROWBAR && !hasCrowbar) message="Монтировка вскрывает промышленные ящики. Найдите её или купите у Бодяна, если есть в наличии.";
        if (step==Step.EDIK) message=hasToken?"У вас есть жетон. Идите к Эдику и выберите доступный приём.":
                "Идите к Эдику. 2 предохранителя или 1 аккумулятор можно обменять на жетон для изучения приёма.";
        draw(g,surface,step,worldKeys(message),196,8,y,Integer.MAX_VALUE);
    }
    private static String worldKeys(String message) {
        var options=Minecraft.getInstance().options;
        return message.replace("ПКМ",options.keyUse.getTranslatedKeyMessage().getString())
                .replace("Shift",options.keyShift.getTranslatedKeyMessage().getString());
    }
    @SubscribeEvent public static void tabletHud(ScreenEvent.Render.Post event) {
        var mc=Minecraft.getInstance();
        var surface=NewPlayerHud.Surface.TABLET;
        if (!canRender(mc)) { NewPlayerHud.clear(surface); return; }
        if (event.getScreen() instanceof TabletPrototypeScreen screen && TabletPrototypeClient.isOpen()) {
            var step=PROGRESS.next(true);
            if (step==null) { NewPlayerHud.render(event.getGuiGraphics(),surface,null,8,8,196,Integer.MAX_VALUE); return; }
            String message=step==Step.HILL_SHOP?"Планшет освоен. Закройте его (TAB) и идите к Бодяну по метке. Shift + ПКМ — магазин.":
                    step.map() && !screen.map().panel.isMap()?"Откройте вкладку «Карта». "+step.text:step.text;
            draw(event.getGuiGraphics(),surface,step,step==Step.HILL_SHOP?worldKeys(message):message,196,8,8,Integer.MAX_VALUE);
        } else NewPlayerHud.clear(surface);
    }
    /** Trainer tips in free margin only: never cover Codex's tree or action buttons. */
    public static void trainerHud(GuiGraphics g,int left,int top) {
        var mc=Minecraft.getInstance();
        if (!canRender(mc) || !StoryClient.training() || !(mc.player.containerMenu instanceof TrainingMenu menu)) return;
        var data=menu.snapshot();
        if (data==null) return;
        if (data.supported()==0) { trainerUnavailable=true; return; }
        // The story requires one new skill after the parcel, even if an earlier skill was learned.
        Step step=data.tokens()>0?Step.SKILL:Step.TOKEN;
        // A lost reward token can be replaced via the existing Edik exchange.
        if (left>=120) draw(g,NewPlayerHud.Surface.TRAINER,step,step.text,Math.min(196,left-12),8,8,g.guiHeight()-16);
        else if (top>=58) draw(g,NewPlayerHud.Surface.TRAINER,step,step.text,Math.min(330,g.guiWidth()-16),8,4,top-6);
        else NewPlayerHud.clear(NewPlayerHud.Surface.TRAINER);
    }
    private static boolean canRender(Minecraft mc) {
        return playable && PROGRESS.active() && mc.player!=null && mc.player.isAlive() && !mc.options.hideGui
                && !SpawnCurtain.active() && mc.isWindowActive() && Util.getMillis()>=suppressedUntil;
    }
    private static void draw(GuiGraphics g,NewPlayerHud.Surface surface,Step step,String message,int maxWidth,int x,int y,int maxHeight) {
        String counter=TutorialRules.introDone(PROGRESS.effective())?TutorialRules.completed(PROGRESS.effective())+"/"+TutorialRules.COUNT:
                Integer.bitCount(PROGRESS.effective()&TutorialRules.INTRO)+"/"+Integer.bitCount(TutorialRules.INTRO);
        String category=step==Step.MED_USE?"ЛЕЧЕНИЕ":step==Step.CROWBAR || step==Step.MARKET_DATA || step==Step.MARKET_HISTORY?"СОВЕТ":"ОБУЧЕНИЕ";
        NewPlayerHud.render(g,surface,new NewPlayerHud.Hint(category,step.title,message,counter,NewPlayerHud.OLIVE),x,y,maxWidth,maxHeight);
    }
}
