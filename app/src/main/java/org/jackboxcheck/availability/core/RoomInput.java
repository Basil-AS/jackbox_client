package org.jackboxcheck.availability.core;

import java.net.URI;
import java.util.Locale;

/** Untrusted QR data is never opened directly, submitted or copied automatically. */
public final class RoomInput {
    public final String code;
    public final Endpoint controller;
    private RoomInput(String code, Endpoint controller) {
        this.code=code; this.controller=controller;
    }
    public static String code(String value) {
        if(value==null) return null;
        String normalized=value.trim();
        return normalized.matches("[A-Za-z]{4}")?normalized.toUpperCase(Locale.ROOT):null;
    }
    public static RoomInput parse(String value,Endpoint selected) {
        if(value==null || value.length()>2048 || !ControllerPolicy.playable(selected))return null;
        String raw=value.trim();
        String direct=code(raw);
        if(direct!=null)return new RoomInput(direct,selected);
        Endpoint endpoint=null;
        for(Endpoint e:Endpoint.catalog())if(ControllerPolicy.trusted(e,raw)){endpoint=e;break;}
        if(endpoint==null)return null;
        try{
            URI uri=URI.create(raw);
            String candidate=null;
            String query=uri.getRawQuery();
            if(query!=null){
                for(String pair:query.split("&")){
                    String[] kv=pair.split("=",2);
                    if(kv.length==2 && ("code".equals(kv[0])||"room".equals(kv[0]))){
                        if(candidate!=null || code(kv[1])==null)return null;
                        candidate=code(kv[1]);
                    }
                }
            }
            if(candidate==null && uri.getRawPath()!=null && uri.getRawPath().matches("/[A-Za-z]{4}/?"))
                candidate=code(uri.getRawPath().replace("/",""));
            if(candidate!=null)return new RoomInput(candidate,endpoint);
        }catch(IllegalArgumentException ignored){}
        return null;
    }
}
