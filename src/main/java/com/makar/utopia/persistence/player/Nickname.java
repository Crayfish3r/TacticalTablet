package com.makar.utopia.persistence.player;

import java.util.Locale;
import java.util.regex.Pattern;

/** Policy candidate; launcher authentication is deliberately not implemented here. */
public record Nickname(String spelling) {
    private static final Pattern ALLOWED=Pattern.compile("[A-Za-z0-9_]{3,16}");
    private static final Pattern RESERVED=Pattern.compile("(?i:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])");
    public Nickname {
        if(spelling==null||!ALLOWED.matcher(spelling).matches()||RESERVED.matcher(spelling).matches())
            throw new IllegalArgumentException("Invalid or reserved nickname");
    }
    public String key(){return spelling.toLowerCase(Locale.ROOT);}
    public String fileName(){return spelling+".json";}
}
