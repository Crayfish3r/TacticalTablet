package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Bounded, duplicate-rejecting JSON for the standalone foundation and offline probe. */
final class StrictJson {
    static final int LIMIT = 16 * 1024 * 1024, DEPTH = 128, NODES = 1_000_000;
    private final String s;
    private int pos, nodes;
    private StrictJson(String s) { this.s = s; }
    static Object parse(byte[] bytes) throws IOException {
        if (bytes.length > LIMIT) throw new IOException("JSON size limit");
        var p = new StrictJson(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
        Object v = p.value(0); p.ws(); if (p.pos != p.s.length()) throw p.bad(); return v;
    }
    private IOException bad() { return new IOException("Invalid JSON at offset " + pos); }
    private void ws() { while (pos < s.length() && " \n\r\t".indexOf(s.charAt(pos)) >= 0) pos++; }
    private boolean take(char c) { ws(); if (pos < s.length() && s.charAt(pos)==c) {pos++;return true;} return false; }
    private void need(char c) throws IOException { if (!take(c)) throw bad(); }
    private Object value(int depth) throws IOException {
        if (++nodes > NODES || depth > DEPTH) throw new IOException("JSON complexity limit");
        ws(); if (pos >= s.length()) throw bad(); char c=s.charAt(pos);
        if (c=='{') {
            pos++; Map<String,Object> m=new LinkedHashMap<>(); if(take('}'))return m;
            do { ws(); String k=string(); need(':'); if(m.containsKey(k))throw new IOException("Duplicate JSON key: "+k); m.put(k,value(depth+1)); } while(take(',')); need('}');return m;
        }
        if(c=='[') {pos++; List<Object> a=new ArrayList<>(); if(take(']'))return a; do {a.add(value(depth+1));}while(take(','));need(']');return a;}
        if(c=='"')return string();
        for(String literal:List.of("null","true","false")) if(s.startsWith(literal,pos)){pos+=literal.length();return literal.equals("null")?null:Boolean.valueOf(literal);}
        int start=pos; if(c=='-')pos++;
        if(pos>=s.length())throw bad();
        if(s.charAt(pos)=='0')pos++; else {if(s.charAt(pos)<'1'||s.charAt(pos)>'9')throw bad();digits();}
        if(pos<s.length()&&s.charAt(pos)=='.'){pos++;int n=pos;digits();if(n==pos)throw bad();}
        if(pos<s.length()&&(s.charAt(pos)=='e'||s.charAt(pos)=='E')){pos++;if(pos<s.length()&&(s.charAt(pos)=='+'||s.charAt(pos)=='-'))pos++;int n=pos;digits();if(n==pos)throw bad();}
        if(pos-start>128)throw bad();
        try { return new BigDecimal(s.substring(start,pos)); } catch(NumberFormatException e){throw bad();}
    }
    private void digits(){while(pos<s.length()&&s.charAt(pos)>='0'&&s.charAt(pos)<='9')pos++;}
    private String string() throws IOException {
        if(pos>=s.length()||s.charAt(pos++)!='"')throw bad(); StringBuilder b=new StringBuilder();
        while(pos<s.length()){char c=s.charAt(pos++);if(c=='"')return b.toString();if(c<32)throw bad();
            if(c!='\\'){b.append(c);continue;} if(pos>=s.length())throw bad(); c=s.charAt(pos++);
            switch(c){case '"','\\','/'->b.append(c);case 'b'->b.append('\b');case 'f'->b.append('\f');case 'n'->b.append('\n');case 'r'->b.append('\r');case 't'->b.append('\t');case 'u'->{if(pos+4>s.length())throw bad();int code=0;for(int i=0;i<4;i++){char h=s.charAt(pos++);int d="0123456789abcdef".indexOf(Character.toLowerCase(h));if(d<0)throw bad();code=code*16+d;}b.append((char)code);}default->throw bad();}
        }throw bad();
    }
    static byte[] encode(Object v) throws IOException {var b=new StringBuilder();emit(v,b,0);b.append('\n');byte[] bytes=b.toString().getBytes(StandardCharsets.UTF_8);if(bytes.length>LIMIT)throw new IOException("JSON size limit");return bytes;}
    private static void quote(String s,StringBuilder b){b.append('"');for(int i=0;i<s.length();i++){char c=s.charAt(i);switch(c){case '"'->b.append("\\\"");case '\\'->b.append("\\\\");case '\n'->b.append("\\n");case '\r'->b.append("\\r");case '\t'->b.append("\\t");default->{if(c<32||Character.isSurrogate(c))b.append(String.format(Locale.ROOT,"\\u%04x",(int)c));else b.append(c);}}}b.append('"');}
    private static void emit(Object v,StringBuilder b,int d)throws IOException{
        if(d>DEPTH||b.length()>LIMIT)throw new IOException("JSON complexity limit");
        if(v==null){b.append("null");return;}if(v instanceof String s){quote(s,b);return;}if(v instanceof Number||v instanceof Boolean){b.append(v);return;}
        if(v instanceof Map<?,?> m){b.append('{');boolean first=true;for(var e:m.entrySet()){if(!first)b.append(',');first=false;b.append('\n').append("  ".repeat(d+1));quote((String)e.getKey(),b);b.append(": ");emit(e.getValue(),b,d+1);}if(!first)b.append('\n').append("  ".repeat(d));b.append('}');return;}
        if(v instanceof List<?> a){b.append('[');boolean first=true;for(Object e:a){if(!first)b.append(", ");first=false;emit(e,b,d+1);}b.append(']');return;}throw new IOException("Unsupported JSON value");
    }
    @SuppressWarnings("unchecked") static Map<String,Object> object(Object v)throws IOException{if(!(v instanceof Map<?,?>))throw new IOException("Expected object");return (Map<String,Object>)v;}
    @SuppressWarnings("unchecked") static List<Object> array(Object v)throws IOException{if(!(v instanceof List<?>))throw new IOException("Expected array");return (List<Object>)v;}
    static String string(Object v)throws IOException{if(!(v instanceof String s))throw new IOException("Expected string");return s;}
    static long integer(Object v)throws IOException{try{if(v instanceof BigDecimal n)return n.longValueExact();if(v instanceof Byte||v instanceof Short||v instanceof Integer||v instanceof Long)return ((Number)v).longValue();}catch(ArithmeticException ignored){}throw new IOException("Expected exact signed 64-bit integer");}
    static void keys(Map<String,Object> m,String... expected)throws IOException{if(!m.keySet().equals(Set.of(expected)))throw new IOException("Unexpected or missing fields: "+m.keySet());}
}
