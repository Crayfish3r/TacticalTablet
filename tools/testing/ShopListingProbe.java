package com.makar.utopia.shop.client;

import java.nio.file.Files;
import java.util.*;

import static com.makar.utopia.shop.client.ShopListing.*;

public final class ShopListingProbe {
    private static int checks;
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Check "+(checks+1));
        checks++;
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        check(normalize("  Ёж\t  I\u00a0  ").equals("еж i"));
        check(!inStock(0,29,30) && !inStock(1,29,30) && inStock(1,30,30));
        String gun = "tacz:modern_kinetic_gun";
        String used = key("HILL",gun,"tacz:a",true,1);
        String other = key("HILL",gun,"tacz:b",true,1);
        String normal = key("HILL",gun,"tacz:a",false,1);
        check(!used.equals(normal) && !used.equals(other) && !used.equals(key("MARKET",gun,"tacz:a",true,1)));
        check(used.equals(key("HILL",gun,"tacz:a",true,6)) && !normal.equals(key("HILL",gun,"tacz:a",false,6)));
        var entries = List.of(
                new Entry(0,200,normal,0,"Ёж I","",false,true,200),
                new Entry(1,30,"pack",1,"Ammo","",false,false,30),
                new Entry(256,9,used,0,"Ёж I","С рук: Ёж I",true,true,350),
                new Entry(257,11,used,0,"Ёж I","С рук: Один",true,true,150),
                new Entry(258,15,other,0,"Ёж I","С рук: Ёж I",true,true,150));
        var none = Set.<String>of();
        var all = new Filter(0,"",false,false,false,Sort.DEFAULT);
        var closed = new ShopListing(entries,all,200,none,none);
        check(closed.rows.size()==3 && closed.rows.get(0).offer().id()==0);
        check(closed.rows.get(1).group() && closed.rows.get(1).lots()==2 && closed.rows.get(1).cents()==150);
        check(!closed.retains(256,9,used));
        var open = new ShopListing(entries,new Filter(1,normalize(" ЕЖ  i"),true,false,false,Sort.ASC),200,none,Set.of(used));
        check(open.rows.size()==5 && open.rows.get(0).key().equals(used));
        check(open.rows.get(1).offer().id()==257 && open.rows.get(2).offer().id()==256);
        check(open.inWindow(256,1,2) && !open.inWindow(256,3,2));
        check(open.retains(256,9,used) && !open.retains(256,10,used) && !open.retains(256,9,other));
        var fewer = new ShopListing(entries.subList(3,5),all,200,none,Set.of(used));
        check(!fewer.retains(256,9,used) && fewer.retains(257,11,used));
        var filtered = new ShopListing(entries,new Filter(0,"",true,true,true,Sort.DESC),150,Set.of(normal,other),Set.of(used));
        check(filtered.rows.size()==3 && filtered.rows.get(0).key().equals(other));
        check(filtered.rows.get(1).lots()==1 && !filtered.retains(256,9,used));
        check(new ShopListing(entries,new Filter(1,"",true,false,false,Sort.NAME),100,Set.of("pack"),none).noMatches);
        check(!new ShopListing(entries,new Filter(2,"",false,false,false,Sort.NAME),100,none,none).noMatches);
        check(new ShopListing(entries,new Filter(0,"tacz:a",false,false,false,Sort.NAME),100,none,none).noMatches);
        check(new ShopListing(entries,new Filter(-1,"",false,false,false,Sort.NAME),100,none,none).rows.get(0).name().equals("Ammo"));
        check(new ShopListing(entries,new Filter(-1,"",false,false,false,Sort.DESC),100,none,none).rows.get(0).cents()==200);
        var dir = Files.createTempDirectory("shop-favorites-test");
        var favorites = new ShopFavorites(dir,"user","one");
        check(favorites.toggle(used)==ShopFavorites.Result.SAVED);
        check(new ShopFavorites(dir,"user","one").keys().equals(Set.of(used)));
        check(new ShopFavorites(dir,"other","one").keys().isEmpty() && new ShopFavorites(dir,"user","two").keys().isEmpty());
        check(favorites.toggle(used)==ShopFavorites.Result.SAVED && favorites.keys().isEmpty());
        java.nio.file.Path file;
        try (var files=Files.list(dir)) { file=files.findFirst().orElseThrow(); }
        var keys = new ArrayList<String>();
        for (int i=0;i<256;i++) keys.add(key("HILL",gun,"tacz:test"+i,true,1));
        Files.write(file,keys);
        favorites = new ShopFavorites(dir,"user","one");
        check(favorites.keys().size()==256 && favorites.toggle(used)==ShopFavorites.Result.FULL);
        Files.writeString(file,"broken");
        check(new ShopFavorites(dir,"user","one").keys().isEmpty() && Files.readString(file).equals("broken"));
        var failure = new ShopFavorites(file,"user","one");
        check(failure.toggle(used)==ShopFavorites.Result.FAILED && failure.keys().isEmpty());
        System.out.println("Shop listing: "+checks+" checks passed (expected read/write warnings above)");
    }
}
