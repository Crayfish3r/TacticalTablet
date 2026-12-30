package com.makar.utopia.shop;

import com.google.gson.Gson;
import java.util.*;
import java.util.regex.Pattern;

/** Data-only rules, independent of Minecraft and its registries. */
public record ContractBook(Map<String, Point> points, List<Job> jobs, int format) {
    public ContractBook(Map<String,Point> points,List<Job> jobs) { this(points,jobs,0); }

    public enum Kind { TABLET, TALK, BUY, VISIT, ZONE, OPEN, ITEM, TAGS, NIGHT, HAND, GIFT, FIELD }
    public record Point(int x, int z, int radius) {
        public boolean contains(double px, double pz) {
            return Math.hypot(px - x, pz - z) <= radius;
        }
    }
    public record Step(Kind kind, String target, int count, String text, String cargo) {
        public boolean delivery() { return kind == Kind.ITEM || kind == Kind.TAGS; }
        public boolean matches(Kind event, String key) {
            return kind == event && (target.equals(key) || target.equals("*") ||
                    kind == Kind.OPEN && target.equals("RED") && (key.equals("PIER") || key.equals("FACTORY")));
        }
    }
    public record Progress(int step, int count) {}
    public record Job(String id, String trader, String title, String brief, int chapter, int dollars, int reputation,
                      boolean oneLife, int minutes, String reward, int amount, List<Step> steps) {
        public boolean story() { return chapter > 0; }
        public Step step(int n) { return n < steps.size() ? steps.get(n) : null; }
        public boolean expired(long acceptedDay, long until, long now) {
            return deadlinePassed(until,now);
        }
        public int duration() {
            if (minutes > 0) return Math.max(15,Math.min(90,minutes));
            return switch (QuestType.of(id)) {
                case EASY -> 15;
                case HARD -> 60;
                case RARE -> 90;
                default -> 35;
            };
        }
        public Progress advance(Progress before, Kind event, String key, int amount) {
            Step current = step(before.step);
            if (current == null || current.delivery() || !current.matches(event,key) || amount <= 0) return before;
            return amount >= current.count - before.count
                    ? new Progress(before.step+1,0) : new Progress(before.step,before.count+amount);
        }
    }

    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_]{0,31}");
    private static final Pattern ITEM = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    public static final List<String> TRADERS = List.of("HILL", "MEDICAL", "MARKET");
    public static final List<String> LEVELS = List.of("Незнакомец", "Знакомый", "Проверенный", "Доверенный", "Свой человек");
    public static final List<Integer> THRESHOLDS = List.of(0,100,250,500,1000);
    private static final int[] DISCOUNT = {0,3,5,8,12};

    public static int level(int rep) {
        int n = 0;
        while (n+1 < THRESHOLDS.size() && rep >= THRESHOLDS.get(n + 1)) n++;
        return n;
    }

    public static int discount(int rep) { return DISCOUNT[level(rep)]; }
    public static long price(long cents, int rep) {
        return Math.max(1, (cents * (100 - discount(rep)) + 50) / 100);
    }

    static final long MINUTE=60_000L, ROTATION=180*MINUTE;
    private static final long OFFSET=120*MINUTE;

    public static long day(long millis) { return Math.floorDiv(millis + OFFSET, 86_400_000L); }
    static long rotationAt(long millis) { return Math.floorDiv(millis + OFFSET,ROTATION); }
    static long rotationEnd(long rotation) { return (rotation+1)*ROTATION-OFFSET; }
    static boolean deadlinePassed(long until,long now) { return until>0 && now>=until; }

    public static ContractBook parse(String json) {
        var book = new Gson().fromJson(json, ContractBook.class);
        require(book.format==0 || book.format==2,"format (expected 2 or absent for legacy worlds)");
        require(book.jobs.size() <= 96 && book.points.size() <= 128, "catalog size");
        book.points.forEach((id,p) -> require(ID.matcher(id).matches() && Math.abs((long)p.x) <= 29999984
                && Math.abs((long)p.z) <= 29999984 && p.radius > 0 && p.radius <= 128, id));
        var ids = new HashSet<String>();
        var chapters = new HashSet<Integer>();
        for (Job job : book.jobs) {
            String id = job.id;
            require(ID.matcher(id).matches() && ids.add(id) && TRADERS.contains(job.trader)
                    && job.brief != null && (!job.brief.isBlank() || id.equals("pressure") && book.format==2)
                    && job.brief.length() <= 180
                    && job.dollars > 0 && job.dollars <= 100000 && job.reputation > 0 && job.reputation <= 1000
                    && job.chapter >= 0 && (!job.story() || chapters.add(job.chapter))
                    && job.minutes >= 0 && job.minutes <= 1440 && (!job.story() || job.minutes == 0)
                    && !job.title.isBlank() && job.title.length() <= 48 && !job.steps.isEmpty() && job.steps.size() <= 8
                    && (job.reward == null || ITEM.matcher(job.reward).matches() && job.amount > 0 && job.amount <= 64), id);
            if (book.format==2) validateMechanic(job);
            boolean carrying = false;
            for (int i = 0; i < job.steps.size(); i++) {
                Step s = job.steps.get(i);
                require(s.count >= 1 && s.count <= 512 && !s.text.isBlank() && s.text.length() <= 80
                        && s.target != null && (!s.delivery() || i == job.steps.size()-1)
                        && switch (s.kind) {
                            case TALK, HAND -> TRADERS.contains(s.target);
                            case VISIT -> book.points.containsKey(s.target);
                            case ZONE -> Set.of("PORT","HILL","MARKET","TISHINA","PIER","FACTORY","CAMP").contains(s.target);
                            case OPEN -> Set.of("*","PORT","TISHINA","PIER","FACTORY","RED").contains(s.target);
                            case BUY, ITEM -> ITEM.matcher(s.target).matches();
                            default -> s.target.equals("*");
                        }, id);
                if (s.kind == Kind.HAND) {
                    require(carrying && s.count == 1, id);
                    carrying = false;
                }
                if (s.cargo != null) {
                    require(!carrying && (s.kind == Kind.VISIT || s.kind == Kind.TALK)
                            && !s.cargo.isBlank() && s.cargo.length() <= 48, id);
                    carrying = true;
                }
            }
        }
        for (int i=1; i<=chapters.size(); i++) require(chapters.contains(i), "chapter " + i);
        for (String t : TRADERS) require(book.jobs.stream().filter(j -> !j.story() && t.equals(j.trader)).count() >= 3, t);
        return book;
    }

    private static void require(boolean valid, String field) {
        if (!valid) throw new IllegalArgumentException("Invalid contract configuration: " + field);
    }

    public Job find(String id) {
        for (Job job : jobs) if (job.id.equals(id)) return job;
        return null;
    }

    // Outside the random draw to preserve the original nine board offers.
    static final Map<String,String> PARTNER = Map.of("delivery_hill","HILL","delivery_doc","MEDICAL","delivery_market","MARKET");
    static final Set<String> FIELD=Set.of("signal_hill","signal_market","cold_chain","signal_event");
    static final Set<String> SALVAGE=Set.of("relay_fuse","clinic_power");
    public static final String AMBULANCE="doc_ambulance";

    public static int fee(String id) { return switch(id) { case "signal_hill" -> 4; case "signal_market" -> 6; default -> 0; }; }

    // Validate assumptions made by the Java handlers instead of rewriting the author's steps.
    private static void validateMechanic(Job job) {
        String id=job.id;
        require(!id.equals("doc_last_signal") && !id.equals("broadcast") && !id.equals("personal_cache"),id);
        require(job.minutes==0 || job.minutes>=15 && job.minutes<=90,id+" minutes");
        Step first=job.step(0);
        boolean field=first.kind==Kind.FIELD && first.count==1;
        switch (id) {
            case "stocks","quiet","pressure","pharmacy" -> {
                String owner=id.equals("pharmacy")?"MEDICAL":"HILL";
                require(!job.story() && job.trader.equals(owner) && field && job.steps.size()==1,id+" FIELD");
            }
            case "junk" -> require(!job.story() && job.trader.equals("HILL") && job.steps.size()==1
                    && first.kind==Kind.ITEM && "minecraft:gunpowder".equals(first.target),id+" ITEM");
            case "sterile_gauze","israeli_bandage","pfizer_ibuprofen","saline_iv_500ml" ->
                    require(!job.story() && job.trader.equals("MEDICAL") && field && job.steps.size()==2
                            && job.step(1).kind==Kind.ITEM && ("moderndamage:"+id).equals(job.step(1).target),id+" courier");
        }
    }

    /** Compatibility only. Unversioned worlds keep their effective pre-0.5.4 definitions. */
    private static Job reviseLegacy(Job job) {
        if (job.story()) return job;
        var steps=new ArrayList<>(job.steps);
        String title=job.title,brief=job.brief;
        switch(job.id) {
            case "stocks","quiet" -> {
                if (!job.trader.equals("HILL")) return job;
                boolean stocks=job.id.equals("stocks");
                return new Job(job.id,job.trader,title,stocks
                        ? "В Порту пересчитай сосновые ящики. Shift + ПКМ пустой рукой — подсчёт, ПКМ — взять груз поставки. Сдать можно с первого ящика. За отчёт ниже 60% — штраф 10 реп."
                        : "На северной окраине ЖК «Тишина» спрятан свёрток. Проверь бочки, принеси мне содержимое тайника. Мелочь из бочек можешь оставить себе.",
                        0,job.dollars,job.reputation,false,35,null,0,
                        List.of(new Step(Kind.FIELD,"*",1,stocks
                                ? "Shift + ПКМ пустой рукой по сосновым ящикам в Порту • каждый один раз"
                                : "ПКМ по бочкам на северной окраине ЖК «Тишина»",null)));
            }
            case "junk" -> {
                if (!job.trader.equals("HILL")) return job;
                return new Job(job.id,job.trader,title,
                        "Возьми карту напрокат. Вскрой монтировкой два ящика и верни карту с порохом. Утеря или просрочка — $30. До оплаты Бодян не торгует и не разговаривает.",
                        0,job.dollars,job.reputation,false,35,job.reward,job.amount,
                        List.of(new Step(Kind.ITEM,"minecraft:gunpowder",320,"Порох со склада и карта Бодяну",null)));
            }
            case "pressure" -> {
                if (!job.trader.equals("HILL")) return job;
                return new Job(job.id,job.trader,title,"",0,job.dollars,job.reputation,false,90,job.reward,job.amount,
                        List.of(new Step(Kind.FIELD,"*",1,"Проверь квартиру на четвёртом этаже",null)));
            }
            case "restricted" -> {
                if (steps.size()!=2 || !steps.stream().allMatch(s->s.kind==Kind.ZONE)) return job;
                steps.set(0,new Step(Kind.OPEN,"PIER",1,"Вскрыть ящик на Причале",null));
                steps.set(1,new Step(Kind.OPEN,"FACTORY",1,"Вскрыть ящик на Заводе",null));
                brief="Проверь обе поставки за одну жизнь. Подойдут и редкие ящики.";
            }
            case "patients","patrol" -> {
                if (steps.size()!=3 || !steps.stream().allMatch(s->s.kind==Kind.VISIT)) return job;
                boolean med=job.id.equals("patients");
                title=med?"Комплект для поста":"Следы разгрузки";
                brief=med?"Осмотри пост и найди груз. В аптеке оставь отметку.":"Сверь первую метку, вскрой ящик в ЖК и найди место разгрузки.";
                steps.set(1,new Step(Kind.OPEN,med?"*":"TISHINA",1,"Вскрыть промышленный ящик",null));
            }
            case "sterile_gauze","israeli_bandage","pfizer_ibuprofen","saline_iv_500ml" -> {
                if (!job.trader.equals("MEDICAL")) return job;
                var goods=steps.get(steps.size()-1);
                require(goods.kind==Kind.ITEM && goods.target.equals("moderndamage:"+job.id),job.id);
                String label=switch(job.id) {
                    case "sterile_gauze" -> "стерильную марлю";
                    case "israeli_bandage" -> "израильские бандажи";
                    case "pfizer_ibuprofen" -> "ибупрофен";
                    default -> "физраствор 500 мл";
                };
                return new Job(job.id,job.trader,title,
                        "Курьер везёт медикаменты. Встреть его у отметки на карте и принеси мне всю посылку. Если его нет, подожди на месте. Я свяжусь с тобой.",
                        0,job.dollars,job.reputation,false,15,job.reward,job.amount,List.of(
                        new Step(Kind.FIELD,"*",1,"Встреть курьера у метки",null),
                        new Step(Kind.ITEM,goods.target,goods.count,"Передай Доку "+label,null)));
            }
            case "pharmacy" -> {
                if (!job.trader.equals("MEDICAL")) return job;
                return new Job(job.id,job.trader,title,
                        "Найди старую аптеку в «Тишине». Проверь сосновые ящики и принеси всё, что в них найдёшь. Начну платить с первого ящика. За полный сбор дам больше.",
                        0,50,20,false,35,null,0,List.of(new Step(Kind.FIELD,"*",1,"ПКМ по сосновым ящикам в аптеке",null)));
            }
            default -> { return job; }
        }
        return new Job(job.id,job.trader,title,brief,job.chapter,job.dollars,job.reputation,job.oneLife,
                job.minutes,job.reward,job.amount,List.copyOf(steps));
    }

    private static Job field(String id,String trader,String title,int pay,int rep,String brief,String start) {
        int minutes=switch (id) {
            case "cold_chain" -> 18;
            case "signal_market" -> 60;
            default -> 45;
        };
        return new Job(id,trader,title,brief,0,pay,rep,false,minutes,null,0,
                List.of(new Step(Kind.FIELD,"*",1,start,null),new Step(Kind.FIELD,"*",1,"Найти особый груз и нажать ПКМ",null)));
    }

    ContractBook withPartners() {
        var all=new ArrayList<>(jobs);
        if (format==0) all.replaceAll(ContractBook::reviseLegacy);
        for (String id:FIELD) require(find(id)==null,id);
        for (Job job:jobs) require(QuestType.of(job.id())!=QuestType.TRUST,job.id());
        for (String id:SALVAGE) require(find(id)==null,id);
        require(find(AMBULANCE)==null,AMBULANCE);
        all.add(new Job(AMBULANCE,"MEDICAL","Срочная заправка",
                "У брошенной скорой остался ящик с редкими лекарствами. Доставь его содержимое Доку.",
                0,20,30,false,20,null,0,List.of(
                new Step(Kind.FIELD,"*",1,"Осмотрите дверь скорой • 206 74 -270",null),
                new Step(Kind.FIELD,"*",1,"Ключи должны быть где-то рядом!",null),
                new Step(Kind.FIELD,"*",1,"Откройте дверь скорой ключами в основной руке",null),
                new Step(Kind.FIELD,"*",1,"Заберите содержимое соснового ящика",null))));
        all.add(new Job("relay_fuse","HILL","Ремонт реле","В старых промышленных ящиках ищи предохранитель. Взамен дам связку ключей для редкого ящика.",
                0,5,4,false,0,"utopia:master_key",1,List.of(new Step(Kind.ITEM,"utopia:electric_fuse",1,"Принести найденный предохранитель",null))));
        all.add(new Job("clinic_power","MEDICAL","Резервное питание","Без питания в медпункте пропадут лекарства. Найди промышленный аккумулятор в обычном ящике.",
                0,17,6,false,0,null,0,List.of(new Step(Kind.ITEM,"utopia:industrial_battery",1,"Принести найденный аккумулятор",null))));
        all.add(field("signal_hill","HILL","Частота Бодяна",42,9,
                "Частота $4. Купи антенну в снаряжении. Отдай груз или вскрой сам. Отмена без возврата.",
                "Установите антенну у метки • 18 с"));
        all.add(field("signal_market","MARKET","Частота Спектра",58,12,
                "Частота $6. Антенна продаётся отдельно. Тайник по сигналу. Сдай или вскрой сам. Отмена без возврата.",
                "Установите антенну у метки • 18 с"));
        all.add(field("cold_chain","MEDICAL","Частота Дока",38,10,
                "Установи антенну у метки, забери термоконтейнер и довези его Доку за 18 минут.",
                "Установите антенну у метки • 18 с"));
        all.add(field("signal_event","MARKET","Открытый эфир",65,13,
                "Один груз для всех. Спектр выкупит закрытую партию. Можно вскрыть её самостоятельно.",
                "Антенна на крыше «Тишины» • 18 с"));
        for (String id:PARTNER.keySet()) require(find(id)==null,id);
        all.add(new Job("delivery_hill","HILL","Запас на завтра","Для поставщиков Бодяна. Найдите груз в Порту.",
                0,12,4,false,0,null,0,List.of(new Step(Kind.OPEN,"PORT",2,"Вскрыть ящики в Порту",null))));
        all.add(new Job("delivery_doc","MEDICAL","Перевязочная","Для помощников Дока. Подойдут найденные в ящиках бандажи.",
                0,14,5,false,0,null,0,List.of(new Step(Kind.ITEM,"moderndamage:israeli_bandage",2,"Принести найденные бандажи",null))));
        all.add(new Job("delivery_market","MARKET","Обратная загрузка","Для курьеров Спектра. Принесите посылку со склада в Порту.",
                0,28,6,false,0,null,0,List.of(new Step(Kind.VISIT,"warehouse",1,"Получить посылку на складе","Посылка для Спектра"),
                new Step(Kind.ZONE,"MARKET",1,"Доставить на Чёрный рынок",null))));
        var places=new HashMap<>(points);
        places.putIfAbsent("warehouse",new Point(132,163,8));
        return new ContractBook(Map.copyOf(places),List.copyOf(all),format);
    }

    public List<Job> rotation(UUID player, long period) {
        var result = new ArrayList<Job>();
        for (String trader : TRADERS) {
            var pool = new ArrayList<Job>();
            for (Job job : jobs) if (!job.story() && !job.id().equals(AMBULANCE) && !FIELD.contains(job.id()) && !SALVAGE.contains(job.id())
                    && !PARTNER.containsKey(job.id()) && trader.equals(job.trader)) pool.add(job);
            Collections.shuffle(pool, new Random(player.getMostSignificantBits() ^ player.getLeastSignificantBits()
                    ^ (period * 0x9E3779B97F4A7C15L) ^ trader.hashCode()));
            result.addAll(pool.subList(0, Math.min(3,pool.size())));
        }
        return result;
    }

    List<Job> rotation(UUID player,long period,int completed,java.util.function.ToIntFunction<String> reputation,
                       java.util.function.Predicate<Job> allowed) {
        return rotation(player,period,completed,reputation,allowed,job->false);
    }

    List<Job> rotation(UUID player,long period,int completed,java.util.function.ToIntFunction<String> reputation,
                       java.util.function.Predicate<Job> allowed,java.util.function.Predicate<Job> retired) {
        var result=new ArrayList<Job>();
        for (String trader:TRADERS) {
            // Shuffle a fixed catalogue. Optional integrations and supply allegiance
            // may exclude entries, but never change the order of the other entries.
            var pool=jobs.stream().filter(j->!j.story() && trader.equals(j.trader())).toList();
            var random=new Random(player.getMostSignificantBits() ^ player.getLeastSignificantBits()
                    ^ (period * 0x9E3779B97F4A7C15L) ^ trader.hashCode());
            int tier=ContractOfferPolicy.tier(completed,reputation.applyAsInt(trader));
            result.addAll(ContractOfferPolicy.select(pool,j->QuestType.of(j.id()),tier,random,
                    j->!allowed.test(j) || retired.test(j)));
        }
        return List.copyOf(result);
    }
}
