package com.makar.utopia.shop;

import java.util.List;
import java.util.random.RandomGenerator;

/** Data only: immutable, exact map coordinates; no Minecraft dependencies. */
final class HillRules {
    record Site(int x,int y,int z,int mapX,int mapZ,int radius) {}
    static final List<Site> FIRST=List.of(
            new Site(85,71,220,87,219,15),
            new Site(116,71,184,120,181,15),
            new Site(89,70,166,91,165,15),
            new Site(114,71,166,120,167,15),
            new Site(96,71,246,98,247,15));
    static final Site SNACKS=new Site(-146,64,-144,-142,-137,50);
    static final Site MECHANISM=new Site(66,86,154,66,154,15);
    static final Site PART=new Site(126,75,254,126,254,15);
    static final List<Site> PATROL=List.of(
            new Site(34,71,-183,34,-193,50), new Site(32,71,-184,34,-193,50),
            new Site(25,71,-186,34,-193,50), new Site(26,71,-192,34,-193,50),
            new Site(47,75,-183,34,-193,50), new Site(37,75,-184,34,-193,50),
            new Site(23,75,-196,34,-193,50));
    static final List<String> SUSPECTS=List.of("ОПГ «Север»","Док","Спектр","Мужик из лагеря");
    static final List<List<String>> CLUES=List.of(
            List.of("На ящике грубо выцарапана буква С.","В пыли — следы нескольких пар ботинок.","На обрывке накладной: «Север. Склад наш»."),
            List.of("Рядом обрывок медицинской упаковки.","Исчезли именно чистые продукты и расходники.","Под ящиком записка: «Доку. В медпункт»."),
            List.of("Остался аккуратный срез пломбы.","На таре метки расчёта за товар.","В накладной: «Спектру. Оплата на рынке»."),
            List.of("В пыли только одна цепочка следов.","Рядом пустая бутылка и мешок из лагеря.","На картонке: «Забрал себе. Не сдавайте меня в лагере»."));
    private HillRules() {}
    static int[] select(int size,RandomGenerator random) {
        if (size<3 || size>30) throw new IllegalArgumentException("site pool");
        int[] values=new int[size];
        for (int i=0;i<size;i++) values[i]=i;
        for (int i=0;i<3;i++) {
            int j=i+random.nextInt(size-i),v=values[i]; values[i]=values[j]; values[j]=v;
        }
        return java.util.Arrays.copyOf(values,3);
    }
    static int selectedMask(int[] selected,int size) {
        if (selected.length!=3) return 0;
        int mask=0;
        for (int i:selected) {
            if (i<0 || i>=size || (mask&(1<<i))!=0) return 0;
            mask|=1<<i;
        }
        return mask;
    }
    static int next(int[] selected,int seen,int size) {
        if (selectedMask(selected,size)==0) return -1;
        for (int i:selected) if ((seen&(1<<i))==0) return i;
        return -1;
    }
    static String clues(int suspect,int count) {
        if (suspect<0 || suspect>=CLUES.size()) return "";
        return String.join(" ",CLUES.get(suspect).subList(0,Math.max(0,Math.min(3,count))));
    }
}
