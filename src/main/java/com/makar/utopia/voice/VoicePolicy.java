package com.makar.utopia.voice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Release profile. Read-only diagnostics; SVC owns enforcement and configuration. */
public final class VoicePolicy {
    private static final Map<String,String> EXPECTED;
    static {
        var values=new LinkedHashMap<String,String>();
        values.put("max_voice_distance","25.0");
        values.put("whisper_distance","5.0");
        values.put("broadcast_range","-1.0");
        values.put("enable_groups","false");
        values.put("allow_recording","false");
        values.put("spectator_interaction","false");
        values.put("spectator_player_possession","false");
        values.put("force_voice_chat","true");
        EXPECTED=Collections.unmodifiableMap(values);
    }
    private VoicePolicy() {}
    public static Map<String,String> expected(){return EXPECTED;}
    public static List<String> differences(Function<String,String> read){
        var result=new ArrayList<String>();
        for(var e:EXPECTED.entrySet()){
            String actual=read.apply(e.getKey());
            if(!matches(e.getValue(),actual))result.add(e.getKey()+" (expected "+e.getValue()+")");
        }
        return List.copyOf(result);
    }
    private static boolean matches(String expected,String actual){
        if(actual==null)return false;
        if(expected.equals("true")||expected.equals("false"))return expected.equalsIgnoreCase(actual);
        try{return Double.parseDouble(actual)==Double.parseDouble(expected);}
        catch(NumberFormatException ex){return false;}
    }
}
