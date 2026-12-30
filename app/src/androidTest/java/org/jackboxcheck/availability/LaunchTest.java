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
    @Test public void initialScreenOffersSingleTapCheckWithoutAutoNetwork() {
        android.app.Instrumentation inst=InstrumentationRegistry.getInstrumentation();
        Intent intent=new Intent(inst.getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity activity=(MainActivity)inst.startActivitySync(intent);
        try {
            inst.runOnMainSync(()->{
                assertTrue(findCheckButton(activity.findViewById(android.R.id.content)));
                assertFalse(((CheckerApplication)activity.getApplication()).running);
            });
        } finally { inst.runOnMainSync(activity::finish); }
    }
    private boolean findCheckButton(View v) {
        if(v instanceof Button && ((Button)v).getText().toString().equals("Проверить всё")) return true;
        if(v instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++)if(findCheckButton(group.getChildAt(i)))return true;
        }
        return false;
    }
}
