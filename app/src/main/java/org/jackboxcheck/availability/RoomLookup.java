package org.jackboxcheck.availability;

import org.jackboxcheck.availability.core.*;
import org.json.JSONObject;
import javax.net.ssl.HttpsURLConnection;
import java.net.URL;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** One read-only probe of a user-supplied code and one explicitly chosen backend. */
final class RoomLookup {
    static final class Result {
        final boolean confirmed;
        final String message,game;
        Result(boolean confirmed,String message,String game){this.confirmed=confirmed;this.message=message;this.game=game;}
    }
    private static Result fail(String message){return new Result(false,message,"");}
    static String gameName(JSONObject json) {
        String tag=json.optString("appTag",json.optString("gameName","")).trim();
        if(!tag.matches("[a-zA-Z0-9_ .-]{1,60}"))return "";
        switch(tag.toLowerCase(java.util.Locale.ROOT)){
            case "triviamurderparty":
            case "triviadeath": return "Смертельная вечеринка";
            case "triviamurderparty2":
            case "trivia_murder_party_2":
            case "triviadeath2": return "Смертельная вечеринка 2";
            case "jokeboat": return "Корабль шуток";
            case "quiplash": return "Смехлыст";
            case "quiplash2": return "Смехлыст 2";
            case "quiplash3": return "Смехлыст 3";
            case "drawful": return "Рисовач";
            case "drawful_2":
            case "drawful2": return "Рисовач 2";
            default: return tag;
        }
    }
    static Result check(Endpoint backend,Endpoint controller,String raw) {
        String code=RoomInput.code(raw);
        if(code==null||backend==null||backend.kind!=Endpoint.Kind.BACKEND||!ControllerPolicy.playable(controller))
            return fail("Укажите свой код и сервер комнаты.");
        HttpsURLConnection connection=null;
        try{
            String path="official-blobcast".equals(backend.id)?"/room/":"/api/v2/rooms/";
            connection=(HttpsURLConnection)new URL("https://"+backend.host+path+code).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(3500);connection.setReadTimeout(3500);
            connection.setUseCaches(false);
            String origin="https://"+controller.host;
            connection.setRequestProperty("Origin",origin);
            connection.setRequestProperty("Accept","application/json");
            connection.setRequestProperty("Connection","close");
            int status=connection.getResponseCode();
            if(status!=200)return fail("HTTP "+status+" · существование комнаты не подтверждено.");
            try(InputStream input=connection.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buffer=new byte[4096];int n;long started=android.os.SystemClock.elapsedRealtime();
                while((n=input.read(buffer))!=-1){
                    if(out.size()+n>65536 || android.os.SystemClock.elapsedRealtime()-started>3500)
                        return fail("Ответ превышает лимит · комната не подтверждена.");
                    out.write(buffer,0,n);
                }
                JSONObject json=new JSONObject(new String(out.toByteArray(),StandardCharsets.UTF_8));
                JSONObject wrapped=json.optJSONObject("body");if(wrapped!=null)json=wrapped;
                String game=gameName(json);
                boolean match=code.equals(RoomInput.code(json.optString("code","")));
                String cors=connection.getHeaderField("Access-Control-Allow-Origin");
                boolean allowed=origin.equals(cors)||"*".equals(cors);
                return new Result(match&&allowed,(match?"API вернул тот же код комнаты.":"API не подтвердил код комнаты.")
                        +" CORS: "+(origin.equals(cors)||"*".equals(cors)?"разрешён":"не подтверждён")
                        +(match&&!game.isEmpty()?" · Игра: "+game:"")
                        +". Это не проверка игрового подключения.",match?game:"");
            }
        }catch(Exception e){return fail("Не удалось подтвердить комнату: сеть, TLS или формат ответа.");}
        finally{if(connection!=null)connection.disconnect();}
    }
}
