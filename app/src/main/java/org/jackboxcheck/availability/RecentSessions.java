package org.jackboxcheck.availability;

import android.content.Context;
import android.content.SharedPreferences;
import org.jackboxcheck.availability.core.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/** Local history of controller launches, not evidence of a finished or joined game. */
public final class RecentSessions {
    private static final String HISTORY="recent_sessions";
    private static final int LIMIT=30;
    public static final class Entry {
        public final long when;
        public final String controller,backend,code,nick;
        Entry(long when,String controller,String backend,String code,String nick){
            this.when=when;this.controller=controller;this.backend=backend;this.code=code;this.nick=nick;
        }
    }
    private final SharedPreferences prefs;
    public RecentSessions(Context context){prefs=context.getSharedPreferences("play_settings",Context.MODE_PRIVATE);}
    public boolean enabled(){return prefs.getBoolean("history_enabled",true);}
    public void setEnabled(boolean enabled){prefs.edit().putBoolean("history_enabled",enabled).apply();}
    public List<Entry> read(){
        List<Entry> list=new ArrayList<>();
        try{
            JSONArray json=new JSONArray(prefs.getString(HISTORY,"[]"));
            for(int i=0;i<json.length()&&list.size()<LIMIT;i++){
                JSONObject o=json.optJSONObject(i);if(o==null)continue;
                String controller=o.optString("controller");
                if(ControllerPolicy.byId(controller)==null)continue;
                String backend=o.optString("backend");
                if(Compatibility.backend(backend)==null)backend="";
                String code=RoomInput.code(o.optString("code"));
                list.add(new Entry(o.optLong("when"),controller,backend,code==null?"":code,cleanNick(o.optString("nick"))));
            }
        }catch(Exception ignored){}
        return list;
    }
    private static String cleanNick(String s){
        if(s==null)return "";
        String value=s.trim();
        return value.length()>32?value.substring(0,32):value;
    }
    public void record(Endpoint controller,Endpoint backend,String code,String nick){
        if(!enabled()||!ControllerPolicy.playable(controller))return;
        String valid=RoomInput.code(code), b=backend==null?"":backend.id;
        Entry entry=new Entry(System.currentTimeMillis(),controller.id,b,valid==null?"":valid,cleanNick(nick));
        List<Entry> list=read();
        list.removeIf(e->e.controller.equals(entry.controller)&&e.backend.equals(entry.backend)&&e.code.equals(entry.code)&&e.nick.equals(entry.nick));
        list.add(0,entry);write(list);
    }
    public void remove(Entry entry){
        List<Entry> list=read();
        list.removeIf(e->e.when==entry.when&&e.controller.equals(entry.controller)&&e.code.equals(entry.code)&&e.nick.equals(entry.nick));write(list);
    }
    public void clear(){prefs.edit().remove(HISTORY).apply();}
    private void write(List<Entry> list){
        JSONArray json=new JSONArray();
        for(int i=0;i<Math.min(LIMIT,list.size());i++)try{
            Entry e=list.get(i);JSONObject o=new JSONObject();
            o.put("when",e.when).put("controller",e.controller).put("backend",e.backend).put("code",e.code).put("nick",e.nick);
            json.put(o);
        }catch(Exception ignored){}
        prefs.edit().putString(HISTORY,json.toString()).apply();
    }
}
