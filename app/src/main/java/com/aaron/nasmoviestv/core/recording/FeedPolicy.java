package com.aaron.nasmoviestv.core.recording;

import java.util.Locale;
import java.util.regex.Pattern;

/** Conservative matching. Keep callsigns, regions, station numbers, time shifts and languages. */
public final class FeedPolicy {
    private static final Pattern QUALITY = Pattern.compile(
        "(?<![\\p{L}\\p{N}])(?:4k|uhd|fhd|hd|sd|2160p?|1080[pi]?|720p?|480p?|backup|alternate)(?![\\p{L}\\p{N}])");
    static String key(String value) {
        return QUALITY.matcher(value.toLowerCase(Locale.ROOT)).replaceAll(" ")
            .replaceAll("[\\s\\[\\]()|:_]+", " ").trim();
    }
    public static boolean station(String a, String b) {
        String station = key(a);
        return !station.isEmpty() && station.equals(key(b));
    }
    private static String id(String s) {
        if (s == null) return "";
        String v = s.trim().toLowerCase(Locale.ROOT);
        return v.matches("0|none|null|n/a|unknown|-") || v.startsWith("xt:") ? "" : v;
    }
    public static boolean allowed(String sourceId, String candidateId, boolean guidePresent, boolean sameShow) {
        String a = id(sourceId), b = id(candidateId);
        if (!a.isEmpty() && !b.isEmpty() && !a.equals(b)) return false;
        return guidePresent ? sameShow : !a.isEmpty() && a.equals(b);
    }
    public static int quality(String name) {
        String s = name.toLowerCase(Locale.ROOT);
        if (s.matches(".*\\b(4k|uhd|2160p?)\\b.*")) return 4;
        if (s.matches(".*\\b(fhd|1080[pi]?)\\b.*")) return 3;
        if (s.matches(".*\\b(hd|720p?)\\b.*")) return 2;
        return 1;
    }
    /** Single-packet PAT and PMT. Unknown layouts are not eligible for splicing. */
    public static String layout(byte[] data, int size) {
        int table = -1;
        for (int pos=0; pos+188<=size; pos+=188) {
            if (data[pos]!=0x47) return null;
            int pid=((data[pos+1]&31)<<8)|(data[pos+2]&255);
            if ((pid!=0 && pid!=table) || (data[pos+1]&0xc0)!=0x40 || (data[pos+3]&0xd0)!=0x10) continue;
            int p=pos+4, end=pos+188;
            if ((data[pos+3]&32)!=0) p+=1+(data[p]&255);
            if (p>=end) continue;
            p+=1+(data[p]&255);
            if (p+12>end) continue;
            int limit=p+3+((data[p+1]&15)<<8)+(data[p+2]&255)-4;
            if (limit+4>end || limit<p+8) continue;
            if (pid==0 && data[p]==0) {
                for (int i=p+8;i+4<=limit;i+=4) {
                    if (data[i]!=0 || data[i+1]!=0) {
                        table=((data[i+2]&31)<<8)|(data[i+3]&255);
                        break;
                    }
                }
            } else if (pid==table && data[p]==2 && limit>=p+12) {
                StringBuilder signature=new StringBuilder().append(table).append('/').append(data[p+8]).append('/').append(data[p+9]);
                int i=p+12+((data[p+10]&15)<<8)+(data[p+11]&255);
                boolean video=false;
                while (i+5<=limit) {
                    int type=data[i]&255;
                    if (type==2 || type==27 || type==36) video=true;
                    signature.append(':').append(type).append('/').append(((data[i+1]&31)<<8)|(data[i+2]&255));
                    i+=5+((data[i+3]&15)<<8)+(data[i+4]&255);
                }
                if (video && i==limit) return signature.toString();
            }
        }
        return null;
    }
}
