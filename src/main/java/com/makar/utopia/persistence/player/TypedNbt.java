package com.makar.utopia.persistence.player;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Lossless typed tree for legacy NBT. Float/double values are raw IEEE bits in JSON. */
public final class TypedNbt {
    private TypedNbt() {}
    public static final int MAX_BYTES=32*1024*1024, MAX_DEPTH=40, MAX_NODES=200_000;
    public record Tag(int type,Object value) { }
    public record Sequence(int elementType,List<Tag> elements) { }
    public static Tag compound(Map<String,Tag> children){return new Tag(10,Collections.unmodifiableMap(new LinkedHashMap<>(children)));}
    @SuppressWarnings("unchecked") public static Map<String,Tag> children(Tag t)throws IOException{if(t==null||t.type!=10||!(t.value instanceof Map))throw new IOException("Expected NBT compound");return (Map<String,Tag>)t.value;}
    public static Tag get(Tag t,String name)throws IOException{return children(t).get(name);}
    public static long number(Tag t,int type)throws IOException{if(t==null||t.type!=type)throw new IOException("Unexpected NBT numeric type");return StrictJson.integer(t.value);}
    public static UUID uuid(Tag t)throws IOException{
        if(t==null||t.type!=11||!(t.value instanceof List<?> a)||a.size()!=4)throw new IOException("Expected NBT UUID int[4]");
        long[] x=new long[4];for(int i=0;i<4;i++)x[i]=((int)StrictJson.integer(a.get(i)))&0xffffffffL;
        return new UUID(x[0]<<32|x[1],x[2]<<32|x[3]);
    }
    private static int type(long n,boolean end)throws IOException{if(n<(end?0:1)||n>12)throw new IOException("Invalid NBT type "+n);return (int)n;}
    private static long range(Object v,long min,long max)throws IOException{long x=StrictJson.integer(v);if(x<min||x>max)throw new IOException("NBT numeric overflow");return x;}
    private static String bits(Object v,int len)throws IOException{String s=StrictJson.string(v);if(s.length()!=len||!s.matches("[0-9a-f]+"))throw new IOException("Invalid float/double bits");return s;}
    private static void utf(String s)throws IOException{try(var out=new DataOutputStream(OutputStream.nullOutputStream())){out.writeUTF(s);}}
    private static final class Budget{int nodes;void check(int d)throws IOException{if(d>MAX_DEPTH||++nodes>MAX_NODES)throw new IOException("NBT complexity limit");}void count(int n)throws IOException{if(n<0||n>MAX_NODES-nodes)throw new IOException("NBT array/list size limit");}}
    public static Tag readCompressed(Path path)throws IOException{
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.size(path)>MAX_BYTES)throw new IOException("Invalid NBT file "+path);
        try(var in=new GZIPInputStream(Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS))){byte[] b=in.readNBytes(MAX_BYTES+1);if(b.length>MAX_BYTES)throw new IOException("Decompressed NBT size limit");return read(b);}
    }
    public static Tag read(byte[] b)throws IOException{
        if(b.length>MAX_BYTES)throw new IOException("NBT size limit");try(var in=new DataInputStream(new ByteArrayInputStream(b))){if(in.readUnsignedByte()!=10)throw new IOException("Expected compound root");in.readUTF();Tag t=readTag(in,10,new Budget(),0);if(in.read()!=-1)throw new IOException("Trailing NBT bytes");return t;}
    }
    private static Tag readTag(DataInputStream in,int t,Budget budget,int d)throws IOException{
        budget.check(d);Object v;
        switch(t){
            case 1->v=(long)in.readByte();case 2->v=(long)in.readShort();case 3->v=(long)in.readInt();case 4->v=in.readLong();
            case 5->v=String.format(Locale.ROOT,"%08x",in.readInt());case 6->v=String.format(Locale.ROOT,"%016x",in.readLong());case 8->v=in.readUTF();
            case 7,11,12->{int n=in.readInt();budget.count(n);budget.nodes+=n;var a=new ArrayList<Long>(n);for(int i=0;i<n;i++)a.add(t==7?(long)in.readByte():t==11?(long)in.readInt():in.readLong());v=List.copyOf(a);}
            case 9->{int et=type(in.readUnsignedByte(),true),n=in.readInt();budget.count(n);if(et==0&&n!=0)throw new IOException("Nonempty TAG_End list");var a=new ArrayList<Tag>(n);for(int i=0;i<n;i++)a.add(readTag(in,et,budget,d+1));v=new Sequence(et,List.copyOf(a));}
            case 10->{var m=new LinkedHashMap<String,Tag>();for(int et;(et=in.readUnsignedByte())!=0;){type(et,false);String key=in.readUTF();if(m.containsKey(key))throw new IOException("Duplicate NBT key");m.put(key,readTag(in,et,budget,d+1));}v=Collections.unmodifiableMap(m);}
            default->throw new IOException("Invalid NBT type");
        }return new Tag(t,v);
    }
    static Object json(Tag t)throws IOException{return json(t,new Budget(),0);}
    private static Object json(Tag t,Budget budget,int depth)throws IOException{
        budget.check(depth);if(t==null)throw new IOException("Null NBT tag");
        var m=new LinkedHashMap<String,Object>();m.put("type",t.type);Object v=t.value;
        if(t.type==10){var out=new LinkedHashMap<String,Object>();for(var e:children(t).entrySet())out.put(e.getKey(),json(e.getValue(),budget,depth+1));v=out;}
        if(t.type==9){var seq=(Sequence)v;var a=new ArrayList<>();budget.count(seq.elements.size());for(var e:seq.elements)a.add(json(e,budget,depth+1));var sequence=new LinkedHashMap<String,Object>();sequence.put("elementType",seq.elementType);sequence.put("elements",a);v=sequence;}
        m.put("value",v);return m;
    }
    static Tag fromJson(Object v)throws IOException{return fromJson(v,new Budget(),0);}
    private static Tag fromJson(Object o,Budget b,int d)throws IOException{
        b.check(d);var m=StrictJson.object(o);StrictJson.keys(m,"type","value");int t=type(StrictJson.integer(m.get("type")),false);Object raw=m.get("value"),v;
        switch(t){
            case 1->v=range(raw,Byte.MIN_VALUE,Byte.MAX_VALUE);case 2->v=range(raw,Short.MIN_VALUE,Short.MAX_VALUE);case 3->v=range(raw,Integer.MIN_VALUE,Integer.MAX_VALUE);case 4->v=StrictJson.integer(raw);
            case 5->v=bits(raw,8);case 6->v=bits(raw,16);case 8->{String s=StrictJson.string(raw);utf(s);v=s;}
            case 7,11,12->{var a=StrictJson.array(raw);b.count(a.size());b.nodes+=a.size();var out=new ArrayList<Long>();for(var e:a)out.add(range(e,t==7?Byte.MIN_VALUE:t==11?Integer.MIN_VALUE:Long.MIN_VALUE,t==7?Byte.MAX_VALUE:t==11?Integer.MAX_VALUE:Long.MAX_VALUE));v=List.copyOf(out);}
            case 9->{var s=StrictJson.object(raw);StrictJson.keys(s,"elementType","elements");int et=type(StrictJson.integer(s.get("elementType")),true);var a=StrictJson.array(s.get("elements"));b.count(a.size());var out=new ArrayList<Tag>();for(var e:a){Tag tag=fromJson(e,b,d+1);if(tag.type!=et)throw new IOException("Mixed NBT list types");out.add(tag);}v=new Sequence(et,List.copyOf(out));}
            case 10->{var out=new LinkedHashMap<String,Tag>();for(var e:StrictJson.object(raw).entrySet()){utf(e.getKey());out.put(e.getKey(),fromJson(e.getValue(),b,d+1));}v=Collections.unmodifiableMap(out);}
            default->throw new IOException("Invalid NBT type");
        }return new Tag(t,v);
    }
    public static byte[] write(Tag t)throws IOException{
        t=fromJson(json(t));if(t.type!=10)throw new IOException("Expected compound root");var b=new ByteArrayOutputStream();try(var out=new DataOutputStream(b)){out.writeByte(10);out.writeUTF("");writeTag(out,t);}if(b.size()>MAX_BYTES)throw new IOException("NBT size limit");return b.toByteArray();
    }
    private static void writeTag(DataOutputStream out,Tag t)throws IOException{
        switch(t.type){case 1->out.writeByte((int)(long)(Long)t.value);case 2->out.writeShort((int)(long)(Long)t.value);case 3->out.writeInt((int)(long)(Long)t.value);case 4->out.writeLong((Long)t.value);case 5->out.writeInt((int)Long.parseUnsignedLong((String)t.value,16));case 6->out.writeLong(Long.parseUnsignedLong((String)t.value,16));case 8->out.writeUTF((String)t.value);
            case 7,11,12->{var a=(List<?>)t.value;out.writeInt(a.size());for(var x:a){long n=(Long)x;if(t.type==7)out.writeByte((int)n);else if(t.type==11)out.writeInt((int)n);else out.writeLong(n);}}
            case 9->{var s=(Sequence)t.value;out.writeByte(s.elementType);out.writeInt(s.elements.size());for(var e:s.elements)writeTag(out,e);}
            case 10->{for(var e:children(t).entrySet()){out.writeByte(e.getValue().type);out.writeUTF(e.getKey());writeTag(out,e.getValue());}out.writeByte(0);}
            default->throw new IOException("Invalid NBT type");}
    }
}
