package com.makar.utopia.shop;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import static com.makar.utopia.shop.DocRules.*;

public final class DocRulesProbe {
    private static void check(boolean ok,String name) {
        if (!ok) throw new AssertionError(name);
    }

    public static void main(String[] args) throws Exception {
        var quantities=Map.of("sterile_gauze",6,"israeli_bandage",3,"pfizer_ibuprofen",2,"saline_iv_500ml",1);
        var json=Files.readString(Path.of("src/main/resources/defaults/utopia/contracts.json"));
        var book=ContractBook.parse(json).withPartners();
        var legacy=JsonParser.parseString(json).getAsJsonObject();
        legacy.remove("format");
        for (var entry:legacy.getAsJsonArray("jobs")) {
            var job=entry.getAsJsonObject();
            String id=job.get("id").getAsString();
            if (id.equals("pressure")) job.addProperty("brief","…");
            if (quantities.containsKey(id)) job.getAsJsonArray("steps").remove(0);
            if (PHARMACY.equals(id)) {
                var old=job.getAsJsonArray("steps").get(0).getAsJsonObject();
                old.addProperty("kind","VISIT");
                old.addProperty("target","pharmacy");
            }
        }
        var migrated=ContractBook.parse(legacy.toString()).withPartners();
        for (var id:quantities.keySet()) {
            var job=book.find(id);
            check(courier(id) && job.duration()==15 && job.equals(migrated.find(id)),id);
            check(job.step(0).kind()==ContractBook.Kind.FIELD && job.step(1).delivery(),"pickup before delivery");
            check(job.step(1).count()==quantities.get(id) && job.step(1).target().equals("moderndamage:"+id),"medicine");
        }
        check(book.find(PHARMACY).equals(migrated.find(PHARMACY)) && book.find(PHARMACY).duration()==35,"pharmacy");
        check(chooseSite(0,0,0)==0 && chooseSite(0,0,1)==1 && chooseSite(1,0,0)==1 && chooseSite(0,1,1)==0,"sites");
        check(SITES.get(0).smoke().equals(new Place(-140,106,-218)) && SITES.get(1).smoke().equals(new Place(221,91,-66)),"smoke");
        check(!waited(10,109) && waited(10,110) && PICKUP==4,"wait");
        check(AREA.contains(-188,-292) && AREA.contains(-130,-291) && AREA.contains(-170,-310),"inside");
        check(!AREA.contains(-188,-359) && !AREA.contains(-130,-359) && !AREA.contains(-129,-325),"outside");
        int sizes=0;
        for (int i=0;i<1000;i++) {
            var drops=loot(198L,i,6);
            int size=Arrays.stream(drops).sum();
            check(size>=1 && size<=3 && Arrays.equals(drops,loot(198L,i,6)),"stable loot");
            sizes|=1<<size;
        }
        check(sizes==14,"all quantities");
        check(payout(1,1).dollars()==50 && payout(1,1).reputation()==20,"single crate");
        for (int n=2;n<150;n++) {
            check(payout(1,n).dollars()==10 && payout(1,n).reputation()==4,"first crate");
            check(payout(n,n).dollars()==50 && payout(n,n).reputation()==20,"all crates");
            for (int k=1;k<n;k++) {
                var a=payout(k,n);
                var b=payout(k+1,n);
                check(a.dollars()<=b.dollars() && a.reputation()<=b.reputation() && a.dollars()<50,"partial");
                check(!a.reply().equals(payout(n,n).reply()),"responses");
            }
        }
        try { payout(0,4); throw new AssertionError(); } catch (IllegalArgumentException expected) {}
        System.out.println("DOC_RULES_PROBE PASSED");
    }
}
