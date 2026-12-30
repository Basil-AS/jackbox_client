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
                assertNull(findButton(root,"Проверить всё",true));
                assertFalse(((CheckerApplication)activity.getApplication()).running);
                Button diagnostics=findButton(root,"Диагностика",true);
                assertNotNull(diagnostics);diagnostics.performClick();
                assertNotNull(findButton(root,"Проверить всё",true));
                assertFalse(((CheckerApplication)activity.getApplication()).running);
                Button settings=findButton(root,"Настройки",true);
                assertNotNull(settings);settings.performClick();
                assertNotNull(findButton(root,"Очистить игровые данные",true));
            });
        } finally { inst.runOnMainSync(activity::finish); }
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
