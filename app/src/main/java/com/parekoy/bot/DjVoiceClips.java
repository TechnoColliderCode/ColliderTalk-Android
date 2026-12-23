package com.parekoy.bot;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Asset-backed DJ voice cues. Missing files are skipped; text templates stay separate. */
public final class DjVoiceClips {
    public interface Assets { InputStream open(String path) throws Exception; }
    public interface Decoder { short[] decode(byte[] bytes) throws Exception; }
    private final Assets assets;
    private final Decoder decoder;
    private final Map<String,Object> manifest;
    public DjVoiceClips(Assets assets, Decoder decoder, Map<String,Object> manifest) { this.assets=assets; this.decoder=decoder; this.manifest=manifest; }
    @SuppressWarnings("unchecked")
    public List<String> breakAssets(String dj) {
        Object slots=manifest.get("slots"); if(!(slots instanceof Map)) return Collections.emptyList();
        String key=dj==null?"":dj.toLowerCase(java.util.Locale.ROOT).replace("pastor ","");
        Object entry=((Map<?,?>)slots).get(key); if(!(entry instanceof Map)) return Collections.emptyList();
        Object breaks=((Map<?,?>)entry).get("breaks"); if(!(breaks instanceof List)) return Collections.emptyList();
        List<String> out=new ArrayList<>(); for(Object p:(List<?>)breaks) if(p instanceof String) out.add((String)p); return out;
    }
    @SuppressWarnings("unchecked")
    public List<List<String>> topicAssets(String dj) {
        Object slots=manifest.get("slots"); if(!(slots instanceof Map)) return Collections.emptyList();
        String key=dj==null?"":dj.toLowerCase(java.util.Locale.ROOT).replace("pastor ","");
        Object entry=((Map<?,?>)slots).get(key); if(!(entry instanceof Map)) return Collections.emptyList();
        Object topics=((Map<?,?>)entry).get("topics"); if(!(topics instanceof List)) return Collections.emptyList();
        List<List<String>> out=new ArrayList<>();
        for(Object topic:(List<?>)topics) {
            Object parts=topic instanceof Map?((Map<?,?>)topic).get("parts"):topic;
            if(!(parts instanceof List)) { out.add(Collections.emptyList()); continue; }
            List<String> ordered=new ArrayList<>(); for(Object p:(List<?>)parts) if(p instanceof String) ordered.add((String)p);
            out.add(Collections.unmodifiableList(ordered));
        }
        return Collections.unmodifiableList(out);
    }
    public int topicCount(String dj) { return topicAssets(dj).size(); }
    public int topicPartCount(String dj, int topicIndex) { List<List<String>> all=topicAssets(dj); return topicIndex<0||topicIndex>=all.size()?0:all.get(topicIndex).size(); }
    public String topicPartAsset(String dj, int topicIndex, int partIndex) {
        List<List<String>> topics=topicAssets(dj); if(topicIndex<0||topicIndex>=topics.size()) return null;
        List<String> parts=topics.get(topicIndex); if(partIndex<0||partIndex>=parts.size()) return null;
        String path=parts.get(partIndex); if(path.startsWith("dj/")) path=path.substring(3);
        if(path.startsWith("/")||path.contains("..")||path.contains("\\")) return null;
        return path;
    }
    @SuppressWarnings("unchecked")
    public List<String> sharedAssets(String kind) {
        Object shared=manifest.get("shared"); if(!(shared instanceof Map)) return Collections.emptyList();
        Object values=((Map<?,?>)shared).get(kind);
        if(!(values instanceof List)) values=((Map<?,?>)shared).get("station_ids".equals(kind)?"stationIds":kind);
        if(!(values instanceof List)) return Collections.emptyList();
        List<String> out=new ArrayList<>(); for(Object p:(List<?>)values) if(p instanceof String) { String path=(String)p; if(path.startsWith("dj/")) path=path.substring(3); if(path.startsWith("/")||path.contains("..")||path.contains("\\")) continue; out.add(path); }
        return Collections.unmodifiableList(out);
    }
    @SuppressWarnings("unchecked")
    public String cueAsset(String dj, String kind, int breakIndex) {
        Object slots=manifest.get("slots"); if(!(slots instanceof Map)) return null;
        String key=dj==null?"":dj.toLowerCase(java.util.Locale.ROOT).replace("pastor ","");
        Object entry=((Map<?,?>)slots).get(key); if(!(entry instanceof Map)) return null;
        Object v=((Map<?,?>)entry).get(kind);
        if("breaks".equals(kind)) { Object b=((Map<?,?>)entry).get("breaks"); if(!(b instanceof List) || breakIndex<0 || breakIndex>=((List<?>)b).size()) return null; v=((List<?>)b).get(breakIndex); }
        if(!(v instanceof String)) return null;
        String path=(String)v;
        if(path.startsWith("dj/")) path=path.substring(3);
        if(path.startsWith("/") || path.contains("..") || path.contains("\\")) return null;
        return path;
    }
    public short[] load(String dj, String kind, int breakIndex) { return loadPath(cueAsset(dj,kind,breakIndex)); }
    public short[] loadPath(String path) {
        if(path==null) return null; if(path.startsWith("dj/")) path=path.substring(3);
        if(path.startsWith("/")||path.contains("..")||path.contains("\\")) return null;
        try(InputStream in=assets.open("dj/"+path)) { java.io.ByteArrayOutputStream b=new java.io.ByteArrayOutputStream(); byte[] chunk=new byte[8192]; int n; while((n=in.read(chunk))>0) { b.write(chunk,0,n); if(b.size()>8*1024*1024) return null; } return decoder.decode(b.toByteArray()); }
        catch(Throwable ignored) { return null; }
    }
    public static Map<String,Object> readManifest(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream(); byte[] b=new byte[4096]; int n;
        while((n=in.read(b))>0) { out.write(b,0,n); if(out.size()>65536) throw new IllegalArgumentException("manifest too large"); }
        Object v=Json.parse(new String(out.toByteArray(),StandardCharsets.UTF_8));
        if(v instanceof Map) return (Map<String,Object>)v;
        return Collections.emptyMap();
    }
}
