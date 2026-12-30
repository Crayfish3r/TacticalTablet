package com.makar.utopia.client;

import com.makar.utopia.Utopia;
import com.makar.utopia.shop.ContractBook;
import com.makar.utopia.shop.ContractNetwork;
import com.makar.utopia.shop.QuestType;
import com.makar.utopia.shop.ContractNetwork.*;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;

@Mod.EventBusSubscriber(modid = Utopia.MOD_ID, value = Dist.CLIENT)
public final class ContractPanel {
    private static final int PAPER=0xffe6f0ed, MUTED=0xffa4bbb8, GOLD=0xffffd383, GREEN=0xff89e4aa;
    private static final int BG=0xff101c20, TILE=0xff213337, ON=0xff345453;
    private static final String[] NAMES={"Бодян","Медик","Чёрный рынок"};
    private static final String[] FILTERS={"Активные","Доступные","Сданы"};
    private static Board board;
    private static String notice="";
    private static int noticeColor=GOLD;
    private static long received, timeout, revision;
    private final int trader;
    private int tab, filter, scroll, detail;
    private final MarketPanel market=new MarketPanel();
    void marketAccept(com.makar.utopia.shop.EconomyNetwork.Brief packet) { if (tab==3) market.acceptView(packet); }
    void marketTick() { if (tab==3) market.tick(); }
    private String selected="", confirm="";
    private long confirmUntil,confirmRevision;
    private int width, height;

    public ContractPanel(int trader) {
        this.trader=trader;
        filter=trader < 0 || board!=null && board.cards().stream().anyMatch(c ->
                c.trader()==trader && c.status()==Status.READY) ? 0 : 1;
    }

    private record RunKey(String id,long attempt) {}
    private static final java.util.Map<RunKey,Integer> warnings=new java.util.HashMap<>();
    private static final java.util.Deque<String> hints=new java.util.ArrayDeque<>();
    private static long nextCheck;

    private static RunKey key(Card c) {
        return new RunKey(c.id(),c.attempt()>0?c.attempt():-c.expires());
    }

    private static void hint(String value) {
        if (hints.size()<16) hints.add(value);
    }

    private static void transitions(Board data) {
        for (int i=0;i<3;i++) {
            int rep=data.reps().get(i);
            if (ContractBook.level(rep)>ContractBook.level(board.reps().get(i)))
                hint(NAMES[i]+" • "+ContractBook.LEVELS.get(ContractBook.level(rep))+
                        ". Скидка на покупки "+ContractBook.discount(rep)+"%.");
        }
        var old=tracked();
        if (old==null || data.cards().stream().anyMatch(c->active(c) && (c.tracked() || c.id().equals(old.id()))))
            return; // A manual unpin leaves the same active card in place.
        data.cards().stream().filter(c->active(c) && !c.id().equals("broadcast")
                        && (c.expires()==0 || c.expires()>data.now()))
                .min(java.util.Comparator.comparingLong(c->c.expires()==0?Long.MAX_VALUE:c.expires()))
                .ifPresent(c->hint("Можно отслеживать «"+c.title()+"» в активных контрактах."));
    }

    @SubscribeEvent
    public static void deadlines(net.minecraftforge.event.TickEvent.ClientTickEvent event) {
        if (event.phase!=net.minecraftforge.event.TickEvent.Phase.END || board==null) return;
        long time=Util.getMillis();
        if (time<nextCheck) return;
        nextCheck=time+1000;
        long elapsed=Math.max(0,time-received);
        var due=new java.util.ArrayList<String>();
        for (var c:board.cards()) {
            if (!active(c) || c.expires()<=0) continue;
            long left=c.expires()-board.now()-elapsed;
            if (left<=0 || left>300_000) continue;
            int stage=left<=60_000?2:1;
            var key=key(c);
            if (warnings.getOrDefault(key,0)>=stage) continue;
            warnings.put(key,stage);
            due.add(c.title()+(stage==2?" • до 1 мин":" • до 5 мин"));
        }
        if (!due.isEmpty()) {
            notice=String.join("\n",due);
            noticeColor=GOLD;
        } else if (time>=timeout && !hints.isEmpty()) {
            notice=hints.removeFirst();
            noticeColor=GREEN;
        } else return;
        timeout=time+5000;
        revision++;
    }

    public static void receive(Board data) {
        if (board!=null) {
            if (data.revision()<=board.revision()) return;
            transitions(data);
        }
        var activeKeys=new java.util.HashSet<RunKey>();
        for (var c:data.cards()) if (active(c)) activeKeys.add(key(c));
        warnings.keySet().retainAll(activeKeys);
        board=data;
        received=Util.getMillis();
        revision++;
        if (!data.notice().isBlank()) {
            notice=data.notice();
            noticeColor=notice.startsWith("Репутация •") ? QuestType.TRUST.color :
                    notice.startsWith("Открытый эфир") || notice.startsWith("Эфир закрыт") ? QuestType.EVENT.color : GOLD;
            for (var c:data.cards()) if (notice.startsWith(c.title()+" •") || notice.contains("«"+c.title()+"»")) {
                noticeColor=color(c);
                break;
            }
            timeout=received+4000;
        }
    }

    static void clear() { board=null; timeout=nextCheck=0; hints.clear(); warnings.clear(); revision++; }
    long frameKey() { return revision + Util.getMillis()/1000 + (tab==3?market.revision():0); }
    boolean isMap() { return tab==0; }
    static boolean tutorialStage(String id,int step) {
        if (board==null) return false;
        for (var c:board.cards()) if (c.id().equals(id) && active(c) && c.step()==step) return true;
        return false;
    }

    @SubscribeEvent
    public static void found(net.minecraftforge.event.entity.player.ItemTooltipEvent event) {
        if (event.getItemStack().is(Utopia.RECEIVER.get()))
            event.getToolTip().add(Component.translatable("tooltip.utopia.antenna"));
        if (com.makar.utopia.shop.AmbulanceQuest.bound(event.getItemStack())) {
            event.getToolTip().add(Component.literal("Срочная заправка • "+(event.getItemStack().is(
                    com.makar.utopia.shop.QuestItem.MASTER_KEY.item())?"Открывает дверь скорой":"Доставьте Доку"))
                    .withStyle(net.minecraft.ChatFormatting.GOLD));
            return;
        }
        if (event.getItemStack().is(com.makar.utopia.shop.QuestItem.MASTER_KEY.item()))
            event.getToolTip().add(Component.translatable("tooltip.utopia.key"));
        var tag = event.getItemStack().getTag();
        if (tag!=null && tag.contains("Shipment")) event.getToolTip().add(Component.literal(
                tag.getString("Shipment").equals("cold_chain")?"Доставь Доку до истечения срока":"Сдай заказчику или Shift + ПКМ — вскрыть без выплаты"));
        if (tag!=null && tag.hasUUID(com.makar.utopia.shop.DocRules.KEY))
            event.getToolTip().add(Component.translatable("tooltip.utopia.doc_order").withStyle(net.minecraft.ChatFormatting.GOLD));
        else if (tag != null && tag.getBoolean("UtopiaFound"))
            event.getToolTip().add(Component.translatable("tooltip.utopia.found").withStyle(net.minecraft.ChatFormatting.GREEN));
    }

    public static String rank(int t) {
        int rep=board==null ? 0 : board.reps().get(t);
        return (ContractBook.level(rep)+1)+" ур. • "+rep+" реп. • −"+ContractBook.discount(rep)+"%";
    }

    private static Font font() { return Minecraft.getInstance().font; }
    private static void text(GuiGraphics g,String text,int x,int y,int w,int color) {
        g.drawString(font(),font().plainSubstrByWidth(text,Math.max(1,w)),x,y,color,false);
    }

    private static void button(GuiGraphics g,int x,int y,int w,String title,boolean active) {
        g.fill(x,y,x+w-2,y+18,active?ON:TILE);
        if (active) g.fill(x,y+16,x+w-2,y+18,GOLD);
        var s=font().plainSubstrByWidth(title,w-6);
        text(g,s,x+(w-font().width(s))/2,y+5,w,active?GOLD:PAPER);
    }

    @SubscribeEvent
    public static void hud(RenderGuiEvent.Post event) {
        var mc=Minecraft.getInstance();
        if (mc.screen!=null || mc.options.hideGui || Util.getMillis()>=timeout) return;
        int x=Math.max(122,event.getWindow().getGuiScaledWidth()-208);
        var g=event.getGuiGraphics();
        var lines=font().split(Component.literal(notice),180);
        g.fill(x,9,x+198,34+lines.size()*10,0xef101c20);
        g.fill(x,9,x+2,34+lines.size()*10,noticeColor);
        text(g,"КОНТРАКТЫ",x+9,15,180,noticeColor);
        for (int i=0;i<lines.size();i++) g.drawString(font(),lines.get(i),x+9,28+i*10,PAPER,false);
    }

    private static boolean active(Card c) { return c.status()==Status.ACTIVE || c.status()==Status.READY; }
    private static String trainerName(Card c) { return c.id().equals("training055")?"Эдик":NAMES[c.trader()]; }
    private List<Card> list() {
        if (board==null) return List.of();
        return board.cards().stream().filter(c -> trader<0 || c.trader()==trader)
                .filter(c -> filter==0 ? active(c) : filter==1 ? c.status()==Status.OFFER || c.status()==Status.LOCKED : c.status()==Status.DONE).toList();
    }

    private Card current(List<Card> cards) {
        for (var c:cards) if (selected.equals(c.id())) return c;
        for (var c:cards) if (c.status()==Status.READY) return c;
        return cards.isEmpty()?null:cards.get(0);
    }

    static Card tracked() {
        if (board!=null) {
            if (StoryClient.onboarding()) for (Card c:board.cards())
                if (c.chapter()>0 && c.status()!=Status.DONE && c.tracked() && c.radius()>0) return c;
            for (Card c:board.cards()) if (active(c) && c.tracked()) return c;
        }
        return null;
    }

    static Card broadcast() {
        if (board!=null) for (var c:board.cards()) if (c.id().equals("broadcast")) return c;
        return null;
    }

    void tablet(GuiGraphics g,int h) {
        if (tab==3) market.draw(g,h);
        else if (tab!=0) {
            g.fill(0,0,384,h,BG);
            long count=board==null ? 0 : board.cards().stream().filter(c->active(c) && c.chapter()==0 && !personal(c)
                    && QuestType.of(c.id())!=QuestType.EVENT).count();
            text(g,tab==1 ? "ПОРУЧЕНИЯ    "+count+"/3" : "РЕПУТАЦИЯ",8,7,160,GOLD);
            if (tab==1) draw(g,5,21,374,h-44);
            else reputation(g);
        } else {
            var c=tracked();
            if (c==null) c=broadcast();
            if (c!=null) {
                int y=h-51;
                g.fill(5,y,235,y+28,0xee101c20);
                text(g,c.title(),10,y+4,218,color(c));
                text(g,c.status()==Status.READY ? (personal(c)?"Разговор • ":"Сдать • ")+trainerName(c) : c.lines().get(Math.min(c.step(),c.lines().size()-1)),
                        10,y+16,218,PAPER);
            }
        }
        for (int i=0;i<4;i++) button(g,96*i,h-19,96,List.of("Карта","Контракты","Репутация","Рынок").get(i),tab==i);
    }

    private void reputation(GuiGraphics g) {
        if (board==null) return;
        for (int i=0;i<3;i++) {
            int y=24+49*i;
            int rep=board.reps().get(i),lvl=ContractBook.level(rep);
            var thresholds=ContractBook.THRESHOLDS;
            boolean max=lvl+1>=thresholds.size();
            int base=thresholds.get(lvl),next=max?base:thresholds.get(lvl+1);
            int filled=max?354:(int)(354L*Math.max(0,rep-base)/Math.max(1,next-base));
            g.fill(7,y,377,y+45,TILE);
            text(g,NAMES[i],15,y+6,115,PAPER);
            text(g,ContractBook.LEVELS.get(lvl),135,y+6,110,GREEN);
            text(g,rank(i),15,y+20,202,MUTED);
            text(g,max?"Максимум":"Ещё "+(next-rep)+" реп. • −"+ContractBook.discount(next)+"%",220,y+20,150,GOLD);
            g.fill(15,y+34,369,y+38,BG);
            g.fill(15,y+34,15+filled,y+38,GREEN);
        }
        text(g,"Скидка снижает цену покупок у этого торговца.",10,176,364,MUTED);
        text(g,"На стоимость выкупа репутация не влияет.",10,190,364,GOLD);
    }

    private int rows() { return Math.max(1,(height-36)/22); }
    private int split() { return width*38/100; }
    static int color(Card c) { return QuestType.of(c.id()).color; }
    private static boolean personal(Card c) { return QuestType.of(c.id())==QuestType.TRUST; }
    private boolean conversation(Card c) {
        return trader>=0 && (personal(c) || c.chapter()>0 && c.status()==Status.OFFER);
    }

    private static void lock(GuiGraphics g,int x,int y,int color) {
        g.renderOutline(x+1,y,5,6,color);
        g.fill(x,y+4,x+7,y+9,color);
        g.fill(x+3,y+5,x+4,y+8,BG);
    }

    public void draw(GuiGraphics g,int left,int top,int w,int h) {
        width=w; height=h;
        g.pose().pushPose();
        g.pose().translate(left,top,0);
        g.fill(0,0,w,h,BG);
        for (int i=0;i<3;i++) button(g,i*w/3,0,w/3,FILTERS[i],filter==i);
        var cards=list();
        var c=current(cards);
        scroll=Math.min(scroll,Math.max(0,cards.size()-rows()));
        for (int i=0;i<rows() && i+scroll<cards.size();i++) {
            var row=cards.get(i+scroll);
            int y=21+i*22;
            g.fill(0,y,split()-3,y+21,row==c ? ON:TILE);
            g.fill(0,y,2,y+21,color(row));
            boolean locked=row.status()==Status.LOCKED;
            if (locked) lock(g,5,y+2,MUTED);
            int start=locked?16:5;
            text(g,(row.tracked()?"◆ ":"")+row.title(),start,y+2,split()-start-5,locked?MUTED:color(row));
            String sub=row.status()==Status.READY ? (personal(row)?"Разговор":"Сдать"):trainerName(row);
            if (locked) sub=QuestType.of(row.id()).label+" • "+sub;
            text(g,sub,5,y+12,split()-10,MUTED);
        }
        if (cards.size()>rows()) {
            int y=21+rows()*22*scroll/cards.size();
            g.fill(split()-3,y,split()-1,y+rows()*22*rows()/cards.size(),GOLD);
        }
        if (c==null && filter==1 && StoryClient.onboarding()) {
            var lines=font().split(Component.literal("Дополнительные контракты станут доступны после завершения вступительной истории."),Math.max(1,w-18));
            for (int i=0;i<lines.size() && 36+i*10<h-12;i++) g.drawString(font(),lines.get(i),9,36+i*10,MUTED,false);
        } else if (c==null && filter==1 && board!=null) {
            text(g,"Свободных поручений пока нет",9,36,w-18,MUTED);
            if (trader>=0) text(g,rotationGap(trader),9,48,w-18,MUTED);
        } else if (c==null) text(g,filter==0 ? "Работу выдают лично. См. «Доступные»" : "Здесь пока пусто",9,36,w-18,MUTED);
        else details(g,c);
        if (Util.getMillis()<timeout) text(g,notice.replace('\n',' '),3,h-10,w-5,noticeColor);
        else if (filter==1 && StoryClient.onboarding()) text(g,"Доп. контракты доступны после обучения",3,h-10,w-5,MUTED);
        else if (filter==1 && board!=null) {
            String gap=c==null?"":rotationGap(c.trader());
            String refresh=offerRefresh();
            if (!gap.isEmpty()) {
                if (trader<0) gap=trainerName(c)+" • "+gap;
                refresh=gap+"  •  "+refresh.replace("Обновление через ","");
            }
            text(g,refresh,3,h-10,w-5,GOLD);
        }
        else if (c!=null) text(g,QuestType.of(c.id()).label+"  •  "+footer(c),3,h-10,w-5,color(c));
        g.pose().popPose();
    }

    private String rotationGap(int owner) {
        int mask=board.rotationGaps();
        boolean rare=(mask&ContractNetwork.categoryBit(owner,QuestType.RARE))!=0;
        boolean hard=(mask&ContractNetwork.categoryBit(owner,QuestType.HARD))!=0;
        if (rare && hard) return "Вне ротации • редкие и сложные";
        return rare?"Редкие вне ротации":hard?"Сложные вне ротации":"";
    }

    private String offerRefresh() {
        long at=trader>=0 && trader<3?board.nextOffers().get(trader):board.nextOffers().stream().mapToLong(Long::longValue).min().orElse(board.now());
        long left=Math.max(0,(at-board.now()-Math.max(0,Util.getMillis()-received)+999)/1000);
        return left==0?"Обновление предложений…":"Обновление через %02d:%02d:%02d".formatted(left/3600,left/60%60,left%60);
    }

    private String footer(Card c) {
        if (c.status()==Status.DONE) return "Завершено";
        if (c.expires()==0) return "Лично • "+trainerName(c);
        long left=Math.max(0,(c.expires()-board.now()-Util.getMillis()+received)/1000);
        String label=switch (c.status()) {
            case OFFER -> "Обновление через";
            case READY -> "Сдать за";
            default -> "Осталось";
        };
        return label+"  %02d:%02d:%02d".formatted(left/3600,left/60%60,left%60);
    }

    private void details(GuiGraphics g,Card c) {
        int x=split()+4,w=width-x-3;
        if (c.status()==Status.LOCKED) {
            lock(g,x,24,color(c));
            text(g,c.title(),x+11,24,w-11,color(c));
            text(g,QuestType.of(c.id()).label+" • Закрыто",x,36,w,color(c));
            var content=new java.util.ArrayList<net.minecraft.util.FormattedCharSequence>();
            for (String line:c.lines()) content.addAll(font().split(Component.literal(line),w-5));
            content.addAll(font().split(Component.literal(c.reward()).withStyle(net.minecraft.ChatFormatting.GOLD),w-5));
            content.addAll(font().split(Component.literal(c.brief()).withStyle(net.minecraft.ChatFormatting.GRAY),w-5));
            drawLines(g,content,x,height-66);
            return;
        }
        text(g,c.title(),x,24,w,color(c));
        text(g,c.reward(),x,36,w,GOLD);
        var lines=new java.util.ArrayList<net.minecraft.util.FormattedCharSequence>();
        var brief=Component.literal(c.brief()).withStyle(style -> style.withColor(MUTED & 0xffffff));
        if (c.status()==Status.OFFER) lines.addAll(font().split(brief,w-5));
        for (int i=0;i<c.lines().size();i++) {
            if (c.lines().get(i).isBlank()) continue;
            boolean done=i<c.step() || c.status()==Status.READY && !personal(c);
            var line=Component.literal((done?"✓ ":i==c.step()?"› ":"  ")+c.lines().get(i));
            int ink=done ? GREEN : i==c.step() ? PAPER : MUTED;
            line.withStyle(style -> style.withColor(ink & 0xffffff));
            lines.addAll(font().split(line,w-5));
        }
        if (c.status()!=Status.OFFER) lines.addAll(font().split(brief,w-5));
        if (confirming(c)) {
            lines.clear();
            lines.addAll(font().split(Component.literal(c.cancellation()).withStyle(net.minecraft.ChatFormatting.GOLD),w-5));
        }
        drawLines(g,lines,x,height-85);
        int y=height-32;
        if (conversation(c) && c.status()!=Status.DONE) {
            button(g,x,y,w,"Разговор",true);
            return;
        }
        if (c.status()==Status.OFFER) {
            if (trader<0 || c.chapter()>0) text(g,"Лично • "+trainerName(c),x,y+4,w,color(c));
            else button(g,x,y,w,ContractBook.fee(c.id())>0?"Купить частоту • $"+ContractBook.fee(c.id()):"Принять",true);
        }
        if (!active(c)) return;
        int n=buttons(c).size();
        for (int i=0;i<n;i++) button(g,x+i*w/n,y,w/n,buttons(c).get(i),i==0);
    }

    private void drawLines(GuiGraphics g,List<net.minecraft.util.FormattedCharSequence> lines,int x,int space) {
        int visible=Math.max(1,space/10);
        detail=Math.min(detail,Math.max(0,lines.size()-visible));
        for (int i=0;i<visible && i+detail<lines.size();i++)
            g.drawString(font(),lines.get(i+detail),x,51+i*10,PAPER,false);
        if (lines.size()>visible) g.fill(width-3,51+detail*10*visible/lines.size(),width-1,
                51+(detail+visible)*10*visible/lines.size(),MUTED);
    }

    private boolean confirming(Card c) {
        return confirm.equals(c.id()) && confirmRevision==board.revision() && Util.getMillis()<confirmUntil;
    }

    private List<String> buttons(Card c) {
        var titles=new java.util.ArrayList<String>();
        if (trader>=0 && c.status()==Status.READY) titles.add("Сдать");
        else titles.add(c.tracked()?"Снять":"Следить");
        if (trader<0 && c.radius()>0) titles.add("Карта");
        if (trader>=0 && c.chapter()==0 && (QuestType.of(c.id())!=QuestType.EVENT || c.status()==Status.READY))
            titles.add(confirming(c)?"Отказаться?":"Отказ");
        return titles;
    }

    boolean tabletClick(int x,int y,int h,TabletMapView map) {
        if (y>=h-20) {
            int old=tab; tab=Math.max(0,Math.min(3,x/96));
            if (tab==3 && old!=3) market.open();
            switch (tab) {
                case 1 -> TutorialClient.observe(com.makar.utopia.tutorial.TutorialRules.Step.CONTRACTS);
                case 2 -> TutorialClient.observe(com.makar.utopia.tutorial.TutorialRules.Step.REPUTATION);
                case 3 -> TutorialClient.observe(com.makar.utopia.tutorial.TutorialRules.Step.MARKET);
                default -> { }
            }
            revision++; return true;
        }
        if (tab==3) { market.click(x,y,h); return true; }
        if (tab==0) return false;
        if (tab==1 && y>=21) {
            var pin=click(x-5,y-21);
            if (pin!=null) { map.focus(pin.x(),pin.z()); tab=0; revision++; }
        }
        return true;
    }

    public Card click(int x,int y) {
        if (board==null || x<0 || y<0 || x>=width || y>=height) return null;
        revision++;
        if (y<18) {
            filter=Math.min(2,3*x/width);
            selected=confirm=""; scroll=detail=0;
            return null;
        }
        var cards=list();
        if (x<split() && y>=21) {
            int row=(y-21)/22;
            if (row<rows() && row+scroll<cards.size()) {
                selected=cards.get(row+scroll).id();
                confirm=""; detail=0;
            }
            return null;
        }
        var c=current(cards);
        if (c==null || c.status()==Status.LOCKED || x<split()+4 || y<height-32 || y>=height-14) return null;
        if (conversation(c) && c.status()!=Status.DONE) return c;
        if (c.status()==Status.OFFER) {
            if (c.chapter()>0 || trader<0) return null;
            send(c,Action.TAKE);
            filter=scroll=detail=0; selected=c.id();
        } else if (active(c)) {
            var buttons=buttons(c);
            int i=Math.min(buttons.size()-1,(x-split()-4)*buttons.size()/(width-split()-7));
            if (i==0) send(c,trader>=0 && c.status()==Status.READY ? Action.CLAIM:Action.TRACK);
            else if (i==1 && trader<0 && c.radius()>0) {
                if (!c.tracked()) send(c,Action.TRACK);
                return c;
            } else if (confirming(c)) {
                send(c,Action.CANCEL); confirm="";
            } else if (!c.cancellation().isEmpty()) {
                confirm=c.id(); confirmRevision=board.revision(); confirmUntil=Util.getMillis()+15000; detail=0;
            }
        }
        return null;
    }

    private void send(Card c,Action action) { ContractNetwork.request(action,c.id(),board.revision()); }

    public void scroll(double x,double delta) {
        if (tab==3) { market.scroll(delta); return; }
        if (x<split()) scroll=Math.max(0,scroll-(int)Math.signum(delta));
        else detail=Math.max(0,detail-(int)Math.signum(delta));
        revision++;
    }
}
