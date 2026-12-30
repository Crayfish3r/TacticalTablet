package com.makar.utopia.client;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.Waypoints;
import com.makar.utopia.shop.Waypoints.Pin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Mod.EventBusSubscriber(modid=Utopia.MOD_ID,value=Dist.CLIENT)
public final class MapMarkers {
    private static final int[] COLORS={0xff5fe6ca,0xffffc25e,0xffff6558,0xff85c4ff,0xffb49aff,0xffb8e76d,0xffff92ca,0xfff0f5ff};
    private static final int TEXT=0xffedf5f4, SUB=0xffa3bbc1;
    private static List<Pin> saved=List.of();
    private static String dimension="";
    private static long revision;
    private static long nextArrival;
    private static final float MENU_SCALE=MarkerProjection.MENU_SCALE;
    private static Pin ping;
    private static long pingUntil;
    private static String pingDimension="";
    private record Label(float u,float v,Pin pin,int distance) {}
    private static final List<Label> labels=new ArrayList<>();
    private record Hit(int x,int y,Pin pin,boolean own,UUID player) {}
    private UUID selectedPlayer;
    private final List<Hit> hits=new ArrayList<>();
    private Pin current;
    private boolean own,editing;
    private int left,top,color;
    private String name="";

    public static void receive(String dim,List<Pin> pins) {
        dimension=dim;
        saved=pins;
        revision++;
    }
    static void clear() { receive("",List.of()); labels.clear(); ping=null; nextArrival=0; }
    @SubscribeEvent public static void arrivalTick(net.minecraftforge.event.TickEvent.ClientTickEvent event) {
        if (event.phase!=net.minecraftforge.event.TickEvent.Phase.END) return;
        var mc=Minecraft.getInstance();
        if (mc.player==null || mc.getConnection()==null || mc.screen!=null || !mc.player.isAlive()
                || mc.player.isSpectator() || SpawnCurtain.active() || !sameLevel() || mc.player.tickCount%10!=0) return;
        long now=net.minecraft.Util.getMillis();
        if (now<nextArrival) return;
        for (Pin pin:saved) if (pin.visible() && com.makar.utopia.tutorial.TutorialRules.near(
                mc.player.getX(),mc.player.getY(),mc.player.getZ(),pin.x(),pin.y(),pin.z())) {
            nextArrival=now+2000;
            com.makar.utopia.shop.TutorialNetwork.arrived();
            return;
        }
    }
    static long revision() {
        if (ping!=null && net.minecraft.Util.getMillis()>=pingUntil) { ping=null; revision++; }
        return revision;
    }
    static boolean sameLevel() {
        var level=Minecraft.getInstance().level;
        return level!=null && dimension.equals(level.dimension().location().toString());
    }
    static List<Pin> ownPins() { return sameLevel()?saved:List.of(); }
    static List<Pin> pins() {
        if (!sameLevel()) return List.of();
        if (ping==null || !dimension.equals(pingDimension) || net.minecraft.Util.getMillis()>=pingUntil) return saved;
        var pins=new ArrayList<>(saved);
        pins.add(ping);
        return pins;
    }
    boolean open() { return current!=null; }
    void close() { current=null; selectedPlayer=null; name=""; editing=false; revision++; }
    void resetHits() { hits.clear(); }
    void hit(int x,int y,int wx,int wz,String title,int rgb,boolean mine) {
        playerHit(x,y,wx,wz,title,rgb,null);
    }
    void invalidatePlayer(UUID id) {
        hits.removeIf(hit->id.equals(hit.player));
        if (id.equals(selectedPlayer)) close();
    }
    void playerHit(int x,int y,int wx,int wz,String title,int rgb,UUID player) {
        if (title.isBlank()) return;
        var pin=saved.stream().filter(p->p.x()==wx && p.z()==wz).findFirst().orElse(null);
        hits.add(new Hit(x,y,pin==null?new Pin(wx,wz,rgb,title.substring(0,Math.min(title.length(),32)),false):pin,pin!=null,player));
    }

    void menu(int x,int y,int wx,int wz,int height) {
        var p=Minecraft.getInstance().player;
        if (p==null) return;
        Hit best=null;
        double distance=10;
        for (var hit:hits) {
            double d=Math.hypot(x-hit.x,y-hit.y);
            if (d<=distance) { best=hit; distance=d; }
        }
        selectedPlayer=best==null?null:best.player;
        own=best!=null && best.own;
        current=best==null?new Pin(wx,wz,COLORS[0],"",true):best.pin;
        color=current.color();
        name=current.title();
        editing=best==null;
        left=Math.max(4,Math.min(384-5-(int)Math.ceil(190*MENU_SCALE),x-6));
        top=Math.max(26,Math.min(height-22-(int)Math.ceil(100*MENU_SCALE),y-4));
        revision++;
    }
    private void save(boolean show,boolean delete) {
        String title=name.isBlank()?"Метка":name.strip();
        String dim=Minecraft.getInstance().level.dimension().location().toString();
        Waypoints.edit(dim,new Pin(current.x(),current.z(),color,title,show),delete);
        close();
    }
    void type(char c) {
        if (editing && name.length()<32 && net.minecraft.SharedConstants.isAllowedChatCharacter(c)) {
            name+=c;
            revision++;
        }
    }
    void key(int key) {
        if (key==GLFW.GLFW_KEY_ESCAPE) close();
        else if (key==GLFW.GLFW_KEY_ENTER || key==GLFW.GLFW_KEY_KP_ENTER) save(editing || !current.visible(),false);
        else if (editing && key==GLFW.GLFW_KEY_BACKSPACE && !name.isEmpty()) {
            name=name.substring(0,name.offsetByCodePoints(name.length(),-1));
            revision++;
        }
    }
    void click(int mx,int my) {
        int x=(int)Math.floor((mx-left)/MENU_SCALE),y=(int)Math.floor((my-top)/MENU_SCALE);
        if (x<0 || x>=190 || y<0 || y>=100) { close(); return; }
        if (editing) {
            if (y>=25 && y<44 && x>=8 && x<184) color=COLORS[(x-8)/22];
            if (y>=73 && y<94) save(true,false);
        } else if (y>=25 && y<46) save(!current.visible(),false);
        else if (y>=49 && y<70) editing=true;
        else if (own && y>=73 && y<94) save(false,true);
        revision++;
    }
    private void button(GuiGraphics g,int y,String text,int tint) {
        g.fill(left+7,top+y,left+183,top+y+20,0xff22383e);
        g.drawCenteredString(Minecraft.getInstance().font,text,left+95,top+y+6,tint);
    }
    void draw(GuiGraphics g) {
        if (!open()) return;
        g.pose().pushPose();
        g.pose().translate(left,top,0);
        g.pose().scale(MENU_SCALE,MENU_SCALE,1);
        g.pose().translate(-left,-top,0);
        try { drawMenu(g); } finally { g.pose().popPose(); }
    }
    private void drawMenu(GuiGraphics g) {
        var font=Minecraft.getInstance().font;
        int x=left,y=top;
        g.fill(x-2,y-2,x+192,y+102,0xaa030709);
        g.fill(x,y,x+190,y+100,0xff0f1d22);
        g.fill(x,y,x+190,y+2,color);
        g.drawString(font,editing?"МЕТКА":font.plainSubstrByWidth(name,87),x+8,y+9,color,false);
        String coords=current.x()+" / "+current.z();
        g.drawString(font,coords,x+181-font.width(coords),y+9,SUB,false);
        if (!editing) {
            button(g,25,current.visible()?"Скрыть в мире":"Отображать в мире",color);
            button(g,49,"Цвет и название",TEXT);
            if (own) button(g,73,"Удалить метку",0xffff857a);
            return;
        }
        for (int i=0;i<COLORS.length;i++) {
            int a=x+8+22*i;
            if (color==COLORS[i]) g.fill(a,y+24,a+19,y+43,TEXT);
            g.fill(a+2,y+26,a+17,y+41,COLORS[i]);
        }
        g.fill(x+8,y+48,x+182,y+68,0xff203138);
        g.drawString(font,name.isBlank()?"Введите название…":font.plainSubstrByWidth(name,156,true)+"_",x+13,y+54,name.isBlank()?SUB:TEXT,false);
        button(g,73,"Сохранить и показать",color);
    }

    @SubscribeEvent
    public static void ping(net.minecraftforge.client.event.InputEvent.MouseButton.Pre event) {
        var mc=Minecraft.getInstance();
        if (event.getButton()!=GLFW.GLFW_MOUSE_BUTTON_MIDDLE || event.getAction()!=GLFW.GLFW_PRESS
                || (event.getModifiers()&GLFW.GLFW_MOD_ALT)==0 || mc.screen!=null || mc.player==null
                || !mc.player.isAlive() || mc.player.isSpectator() || SpawnCurtain.active() || !sameLevel()) return;
        event.setCanceled(true);
        var hit=mc.player.pick(192,mc.getFrameTime(),false);
        if (!(hit instanceof net.minecraft.world.phys.BlockHitResult block)
                || hit.getType()!=net.minecraft.world.phys.HitResult.Type.BLOCK) return;
        var pos=block.getBlockPos();
        ping=new Pin(pos.getX(),pos.getY(),pos.getZ(),COLORS[1],"Пинг",true);
        pingUntil=net.minecraft.Util.getMillis()+20000L;
        pingDimension=dimension;
        revision++;
        mc.player.playSound(Utopia.BEEP.get(),0.65f,1);
    }

    // Forge 1.20.1 supplies the actual level view stack at the particle stage.
    // Keep x/y/w clipping, but ignore far-plane z so distant pins remain visible.
    @SubscribeEvent public static void project(RenderLevelStageEvent e) {
        if (e.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        labels.clear();
        var mc=Minecraft.getInstance();
        if (mc.screen!=null || mc.options.hideGui || mc.player==null || SpawnCurtain.active()) return;
        var eye=e.getCamera().getPosition();
        var viewProjection=new Matrix4f(e.getProjectionMatrix()).mul(e.getPoseStack().last().pose());
        var guide=StoryClient.active()?StoryClient.guide():TutorialClient.guide();
        if (guide!=null) projectPin(mc,viewProjection,eye,guide);
        if (sameLevel()) for (Pin pin:pins()) if (pin.visible()) {
            if (guide!=null && pin.x()==guide.x() && pin.y()==guide.y() && pin.z()==guide.z()) continue;
            projectPin(mc,viewProjection,eye,pin);
        }
    }

    private static void projectPin(Minecraft mc,Matrix4f projection,net.minecraft.world.phys.Vec3 eye,Pin pin) {
        if (com.makar.utopia.tutorial.TutorialRules.near(mc.player.getX(),mc.player.getY(),mc.player.getZ(),pin.x(),pin.y(),pin.z())) return;
        var at=MarkerProjection.project(projection,pin.x(),pin.y(),pin.z(),eye.x,eye.y,eye.z);
        if (at!=null) labels.add(new Label(at.u(),at.v(),pin,at.distance()));
    }

    @SubscribeEvent public static void hud(RenderGuiEvent.Post event) {
        var mc=Minecraft.getInstance();
        if (mc.screen!=null || mc.options.hideGui || mc.player==null || SpawnCurtain.active()) return;
        var g=event.getGuiGraphics();
        var font=mc.font;
        List<int[]> used=new ArrayList<>();
        for (Label point:labels) {
            String title=font.plainSubstrByWidth(point.pin.title(),100)+"  "+point.distance+" м";
            int w=font.width(title)/2+5, anchor=Math.round(point.u*g.guiWidth());
            int base=Math.round(point.v*g.guiHeight());
            int x=Math.max(w,Math.min(g.guiWidth()-w,anchor));
            int y=base>=26?base-21:base+11;
            for (int[] box:used)
                if (Math.abs(x-box[0])<w+box[2] && Math.abs(y-box[1])<15) y=box[1]-16;
            if (x-w<122 && y<28) {
                y=28;
                for (int[] box:used)
                    if (Math.abs(x-box[0])<w+box[2]) y=Math.max(y,box[1]+16);
            }
            if (y>=3 && y+11<g.guiHeight()) {
                used.add(new int[]{x,y,w});
                g.fill(x-w,y-3,x+w,y+11,0xd809151c);
                g.fill(x-w,y-3,x-w+2,y+11,point.pin.color());
                g.drawCenteredString(font,title,x,y,point.pin.color());
            }
            if (anchor>=122 || base>=28)
                g.drawCenteredString(font,"◆",anchor,base-4,point.pin.color());
        }
    }
}
