package com.makar.utopia.shop;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static com.makar.utopia.shop.TrustStory.*;

public final class TrustStoryProbe {
    private static void check(boolean ok,String label) {
        if (!ok) throw new AssertionError(label);
    }
    private static void board(CompoundTag journal,int count) {
        var cards=new ArrayList<ContractNetwork.Card>();
        TrustTasks.cards(journal,cards);
        check(cards.size()==count,"late or premature cards");
        for (var c:cards) {
            check(c.id().length()<=32 && c.title().length()<=48 && c.brief().length()<=180
                    && c.lines().stream().allMatch(l->l.length()<=128),"packet bounds "+c.id());
            boolean running=c.status()==ContractNetwork.Status.ACTIVE || c.status()==ContractNetwork.Status.READY;
            check(c.radius()>0 && (c.expires()>0)==running && c.step()<=c.lines().size(),"tracking "+c.id());
            check(QuestType.of(c.id())==QuestType.TRUST && !c.reward().contains("$"),"reward");
        }
        var state=state(journal);
        if (state.phase()==Phase.WAITING || state.phase()==Phase.DONE) return;
        var scene=TrustTasks.scene(state);
        check(scene.text().length()<600 && scene.options().size()<=5 &&
                scene.options().stream().allMatch(o->o.label().length()<=64),"dialogue packet");
        check(scene.options().stream().anyMatch(o->o.id().equals("read"))==(state.phase()==Phase.READY),"document scope");
    }
    public static void main(String[] args) throws Exception {
        Path defaults=Path.of("src/main/resources/defaults/utopia");
        Contracts.book=ContractBook.parse(Files.readString(defaults.resolve("contracts.json"))).withPartners();
        var story=StoryBook.parse(Files.readString(defaults.resolve("story.json")));
        var colors=EnumSet.noneOf(QuestType.class);
        for (var job:Contracts.book.jobs()) {
            var type=QuestType.of(job.id());
            colors.add(type);
            check(!job.story() || type==QuestType.TRAINING,"training");
        }
        colors.add(QuestType.of(ALL.get(0).id()));
        check(colors.size()==7 && colors.stream().map(t->t.color).distinct().count()==7,"palette");
        check(QuestType.of("broadcast")==QuestType.EVENT && QuestType.of("signal_event")==QuestType.EVENT,"global events");
        check(QuestType.of("last")==QuestType.RARE && QuestType.of("restricted")==QuestType.HARD,"special jobs");
        check(QuestType.of("junk")==QuestType.MEDIUM && QuestType.of("stocks")==QuestType.MEDIUM,"normal jobs");
        for (boolean quiet:List.of(false,true)) {
            var j=new CompoundTag();
            j.putString(Delivery.KEY,"PORT");
            j.putString("origin","family");
            for (int i=0;i<8;i++) work(j,true,0);
            board(j,0);
            j.putString(Delivery.KEY,"END");
            long now=200000;
            int n=0;
            for (var e:ALL) {
                check(story.documents().containsKey(e.paper()),"paper "+e.paper());
                check(state(j).phase()==Phase.WAITING && !accept(j,e.id(),e.from()),"cannot chain");
                board(j,n);
                work(j,false,now);
                work(j,false,now);
                check(j.getCompound(KEY).getInt("work")==1,"split trade");
                now+=90001;
                int gap=e.gap()-1;
                while(gap>0) {
                    check(state(j).phase()==Phase.WAITING,"pacing");
                    work(j,true,now); gap-=2;
                }
                check(state(j).phase()==Phase.OFFER && !accept(j,e.id(),"wrong"),"offer");
                board(j,++n);
                check(accept(j,e.id(),e.from()) && !accept(j,e.id(),e.from()),"single acceptance");
                board(j,n);
                check(TrustTasks.trackable(j,e.id()) && !progress(j,e.goal(),"wrong"),"target");
                check(!finish(j,e.id(),e.to(),false),"no skipping");
                for (int i=0;i<10;i++) work(j,true,now);
                j=TagParser.parseTag(j.toString());
                if (quiet && e.id().equals("trust_ward")) order(j,"MEDICAL",now);
                else check(progress(j,e.goal(),e.target()),"objective");
                check(state(j).phase()==Phase.READY && !progress(j,e.goal(),e.target()),"single objective");
                board(j,n);
                int old=j.getInt("rep_"+e.to());
                check(!finish(j,e.id(),"wrong",false),"station");
                check(finish(j,e.id(),e.to(),quiet && e.id().equals("trust_letter")),"finish");
                check(!finish(j,e.id(),e.to(),false) && j.getInt("rep_"+e.to())==old+e.rep(),"no replay");
                check(j.getCompound("active").isEmpty() && !j.contains("track"),"does not take daily slot");
                board(j,n);
            }
            check(state(j).phase()==Phase.DONE && j.getCompound(KEY).getBoolean("privateLetter")==quiet,"final");
            check(j.getString("origin").equals("family"),"old journal");
        }
        System.out.println("TRUST_STORY_PROBE PASSED • six episodes, two endings, seven categories");
    }
}
