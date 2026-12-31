package org.jackboxcheck.availability;

import android.content.Intent;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.jackboxcheck.availability.core.RecoveryPolicy;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

/** Offline fixture: the recovery policy must not request a reload after a document was exposed. */
@RunWith(AndroidJUnit4.class)
public class LocalWebViewTest {
    @Test public void gameMetadataUsesOnlySafeTag() throws Exception {
        assertEquals("Смертельная вечеринка 2",RoomLookup.gameName(new org.json.JSONObject("{\"appTag\":\"TriviaDeath2\"}")));
        assertEquals("UnknownTag",RoomLookup.gameName(new org.json.JSONObject("{\"appTag\":\"UnknownTag\"}")));
        assertEquals("",RoomLookup.gameName(new org.json.JSONObject("{\"appTag\":\"<script>\"}")));
    }
    @Test public void visibleFormAndCanvasRemainWithoutReload() throws Exception {
        android.app.Instrumentation inst=InstrumentationRegistry.getInstrumentation();
        MainActivity activity=(MainActivity)inst.startActivitySync(new Intent(inst.getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        AtomicReference<WebView> ref=new AtomicReference<>();
        CountDownLatch loaded=new CountDownLatch(1);
        try{
            inst.runOnMainSync(()->{
                WebView web=new WebView(activity);ref.set(web);activity.setContentView(web);
                web.getSettings().setJavaScriptEnabled(true);
                web.setWebViewClient(new WebViewClient(){
                    @Override public void onPageFinished(WebView view,String url){loaded.countDown();}
                });
                web.loadDataWithBaseURL("https://example.invalid/","<!doctype html><meta charset=utf-8><input id='nick'><canvas id='paper' width='20' height='20'></canvas>","text/html","UTF-8",null);
            });
            assertTrue("fixture loaded",loaded.await(15,TimeUnit.SECONDS));
            WebView web=ref.get();
            evaluate(inst,web,"document.getElementById('nick').value='fixture';document.getElementById('paper').getContext('2d').fillRect(0,0,10,10);true");
            RecoveryPolicy policy=new RecoveryPolicy();policy.documentVisible();policy.network(false,0);policy.network(true,1200);
            assertFalse(policy.takeRetry(2000));assertEquals(-1,policy.temporaryInitialError(2100));
            assertEquals("true",evaluate(inst,web,"document.getElementById('nick').value==='fixture' && document.getElementById('paper').getContext('2d').getImageData(1,1,1,1).data[3]===255"));
        }finally{
            inst.runOnMainSync(()->{WebView web=ref.get();if(web!=null){android.view.ViewGroup parent=(android.view.ViewGroup)web.getParent();if(parent!=null)parent.removeView(web);web.destroy();}activity.finish();});
        }
    }
    @Test public void guardedJoinUsesOnlyOneRecognizedForm() throws Exception {
        android.app.Instrumentation inst=InstrumentationRegistry.getInstrumentation();
        MainActivity activity=(MainActivity)inst.startActivitySync(new Intent(inst.getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        AtomicReference<WebView> ref=new AtomicReference<>();CountDownLatch loaded=new CountDownLatch(1);
        try{
            inst.runOnMainSync(()->{
                WebView web=new WebView(activity);ref.set(web);activity.setContentView(web);web.getSettings().setJavaScriptEnabled(true);
                web.setWebViewClient(new WebViewClient(){@Override public void onPageFinished(WebView v,String url){loaded.countDown();}});
                web.loadDataWithBaseURL("https://jackbox.fun/","<!doctype html><meta charset=utf-8><div id='app'></div>","text/html","UTF-8",null);
            });
            assertTrue(loaded.await(15,TimeUnit.SECONDS));
            WebView web=ref.get();
            String script=org.jackboxcheck.availability.play.JoinForm.script(org.jackboxcheck.availability.core.ControllerPolicy.byId("wi"),"ABCD","Sample",true);
            assertEquals("\"waiting\"",evaluate(inst,web,script));
            evaluate(inst,web,"document.getElementById('app').innerHTML=\"<div><input id='roomcode' maxlength='4' placeholder='Room Code'></div><div><input id='nickname' placeholder='Your Name'></div><button type='button' onclick='window.clicks=(window.clicks||0)+1'>Play</button>\"");
            assertEquals("\"waiting\"",evaluate(inst,web,script));
            assertEquals("\"submitted\"",evaluate(inst,web,script));
            assertEquals("\"submitted\"",evaluate(inst,web,script));
            assertEquals("true",evaluate(inst,web,"window.clicks===1 && document.getElementById('roomcode').value==='ABCD' && document.getElementById('nickname').value==='Sample'"));
            String foreign=org.jackboxcheck.availability.play.JoinForm.script(org.jackboxcheck.availability.core.ControllerPolicy.byId("ru"),"EFGH","Other",true);
            assertEquals("\"unsupported\"",evaluate(inst,web,foreign));
            assertEquals("true",evaluate(inst,web,"window.clicks===1"));
            String fill=org.jackboxcheck.availability.play.JoinForm.script(org.jackboxcheck.availability.core.ControllerPolicy.byId("wi"),"EFGH","Recovery",false);
            assertEquals("\"filled\"",evaluate(inst,web,fill));
            assertEquals("true",evaluate(inst,web,"window.clicks===1 && document.getElementById('roomcode').value==='EFGH' && document.getElementById('nickname').value==='Recovery'"));
        }finally{
            inst.runOnMainSync(()->{WebView web=ref.get();if(web!=null){android.view.ViewGroup parent=(android.view.ViewGroup)web.getParent();if(parent!=null)parent.removeView(web);web.destroy();}activity.finish();});
        }
    }
    private String evaluate(android.app.Instrumentation inst,WebView web,String script) throws Exception {
        CountDownLatch done=new CountDownLatch(1);AtomicReference<String> result=new AtomicReference<>();
        inst.runOnMainSync(()->web.evaluateJavascript(script,value->{result.set(value);done.countDown();}));
        assertTrue("local evaluation completed",done.await(10,TimeUnit.SECONDS));return result.get();
    }
}
