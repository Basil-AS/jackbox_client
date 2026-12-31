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
    static String check(Endpoint backend,Endpoint controller,String raw) {
        String code=RoomInput.code(raw);
        if(code==null||backend==null||backend.kind!=Endpoint.Kind.BACKEND||!ControllerPolicy.playable(controller))
            return "Укажите свой код и сервер комнаты.";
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
            if(status!=200)return "HTTP "+status+" · существование комнаты не подтверждено.";
            try(InputStream input=connection.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buffer=new byte[4096];int n;long started=android.os.SystemClock.elapsedRealtime();
                while((n=input.read(buffer))!=-1){
                    if(out.size()+n>65536 || android.os.SystemClock.elapsedRealtime()-started>3500)
                        return "Ответ превышает лимит · комната не подтверждена.";
                    out.write(buffer,0,n);
                }
                JSONObject json=new JSONObject(new String(out.toByteArray(),StandardCharsets.UTF_8));
                JSONObject wrapped=json.optJSONObject("body");if(wrapped!=null)json=wrapped;
                boolean match=code.equals(RoomInput.code(json.optString("code","")));
                String cors=connection.getHeaderField("Access-Control-Allow-Origin");
                return (match?"API вернул тот же код комнаты.":"API не подтвердил код комнаты.")
                        +" CORS: "+(origin.equals(cors)||"*".equals(cors)?"разрешён":"не подтверждён")
                        +". Это не проверка игрового подключения.";
            }
        }catch(Exception e){return "Не удалось подтвердить комнату: сеть, TLS или формат ответа.";}
        finally{if(connection!=null)connection.disconnect();}
    }
}
