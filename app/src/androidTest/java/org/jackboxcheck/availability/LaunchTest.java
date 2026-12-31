package org.jackboxcheck.availability;

import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class LaunchTest {
    @Test public void initialScreenOffersPlayAndNoAutomaticNetworkScan() {
        android.app.Instrumentation inst=InstrumentationRegistry.getInstrumentation();
        Intent intent=new Intent(inst.getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity activity=(MainActivity)inst.startActivitySync(intent);
        try {
            inst.runOnMainSync(()->{
                View root=activity.findViewById(android.R.id.content);
                assertNotNull(findButton(root,"Играть",true));
                assertNull(findButton(root,"Проверить серверы и контроллеры",true));
                assertFalse(((CheckerApplication)activity.getApplication()).running);
                Button diagnostics=findButton(root,"Диагностика",true);
                assertNotNull(diagnostics);diagnostics.performClick();
                assertNotNull(findButton(root,"Проверить серверы и контроллеры",true));
                assertFalse(((CheckerApplication)activity.getApplication()).running);
                Button settings=findButton(root,"Настройки",true);
                assertNotNull(settings);settings.performClick();
                assertNotNull(findButton(root,"Проверить обновление на GitHub",true));
                assertNotNull(findButton(root,"Очистить игровые данные",true));
            });
        } finally { inst.runOnMainSync(activity::finish); }
    }
    @Test public void recentInputAndConnectionAreRestoredWithoutJoining() {
        android.app.Instrumentation inst=InstrumentationRegistry.getInstrumentation();
        android.content.Context context=inst.getTargetContext();
        android.content.SharedPreferences prefs=context.getSharedPreferences("play_settings",android.content.Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        new RecentSessions(context).record(
            org.jackboxcheck.availability.core.ControllerPolicy.byId("ru"),
            org.jackboxcheck.availability.core.Compatibility.backend("klucva"),"ABCD","Sample");
        MainActivity activity=(MainActivity)inst.startActivitySync(new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try{
            inst.runOnMainSync(()->{
                View root=activity.findViewById(android.R.id.content);
                Button repeat=findButton(root,"Повторить",true);assertNotNull(repeat);repeat.performClick();
                android.widget.EditText room=(android.widget.EditText)findDescription(root,"Код комнаты");
                android.widget.EditText nick=(android.widget.EditText)findDescription(root,"Имя игрока");
                assertNotNull(room);assertNotNull(nick);
                assertEquals("ABCD",room.getText().toString());assertEquals("Sample",nick.getText().toString());
                assertEquals("ru",prefs.getString("controller",""));assertEquals("klucva",prefs.getString("room_backend",""));
                assertTrue(findButton(root,"Войти в игру",true).isEnabled());
                findButton(root,"Диагностика",true).performClick();
                findButton(root,"Играть",true).performClick();
                assertEquals("ABCD",room.getText().toString());assertEquals("Sample",nick.getText().toString());
                room.setText("1234");assertFalse(findButton(root,"Открыть контроллер",true).isEnabled());
                assertFalse(((CheckerApplication)activity.getApplication()).running);
            });
        }finally{inst.runOnMainSync(activity::finish);prefs.edit().clear().commit();}
    }
    private View findDescription(View v,String description){
        if(description.contentEquals(v.getContentDescription()==null?"":v.getContentDescription()))return v;
        if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++){View found=findDescription(group.getChildAt(i),description);if(found!=null)return found;}
        }
        return null;
    }
    private Button findButton(View v,String text,boolean visible) {
        if(visible && !v.isShown())return null;
        if(v instanceof Button && ((Button)v).getText().toString().equals(text))return (Button)v;
        if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++){
                Button found=findButton(group.getChildAt(i),text,visible);if(found!=null)return found;
            }
        }
        return null;
    }
}
