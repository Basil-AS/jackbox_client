package org.jackboxcheck.availability.play;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.*;
import org.jackboxcheck.availability.R;
import org.jackboxcheck.availability.core.*;
import java.util.ArrayList;
import java.util.List;

/** A single live WebView. No player data or page HTML is read, persisted, or exported by the app. */
public final class PlayActivity extends Activity {
    public static final String CONTROLLER="controller_id", BACKEND="backend_id";
    private Endpoint controller,backend;
    private RecoveryPolicy recovery=new RecoveryPolicy();
    private WebView web;
    private ControllerChromeClient chrome;
    private FrameLayout frame;
    private LinearLayout root,toolbar,statusBar;
    private TextView title,status;
    private Button retry,reserve;
    private ConnectivityManager manager;
    private ConnectivityManager.NetworkCallback monitor;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private boolean started,active,loadFailed,rendererDead,networkLost;
    private Runnable retryTask,reminderTask;
    private long monitorGeneration;
    Endpoint controller(){return controller;}
    boolean hasVisibleDocument(){return recovery.exposed();}
    boolean canAcceptSiteRequests(){
        return started && !isFinishing() && web!=null && !rendererDead &&
                ControllerPolicy.trusted(controller,web.getUrl());
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        controller=ControllerPolicy.byId(getIntent().getStringExtra(CONTROLLER));
        backend=Compatibility.backend(getIntent().getStringExtra(BACKEND));
        if(controller==null){finish();return;}
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(color(R.color.background));setContentView(root);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            int top,bottom,left,right;
            if(Build.VERSION.SDK_INT>=30){
                android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
                top=bars.top;bottom=bars.bottom;left=bars.left;right=bars.right;
            }else{
                top=insets.getSystemWindowInsetTop();bottom=insets.getSystemWindowInsetBottom();
                left=insets.getSystemWindowInsetLeft();right=insets.getSystemWindowInsetRight();
            }
            root.setPadding(left,top,right,bottom);return insets;
        });
        toolbar=new LinearLayout(this);toolbar.setGravity(Gravity.CENTER_VERTICAL);toolbar.setPadding(dp(6),0,dp(6),0);
        Button exit=button("‹");exit.setContentDescription("Выйти из игры");exit.setOnClickListener(v->confirmExit());
        toolbar.addView(exit,new LinearLayout.LayoutParams(dp(48),dp(48)));
        title=new TextView(this);title.setText(controller.host);title.setTextSize(15);title.setTypeface(null,Typeface.BOLD);title.setTextColor(color(R.color.text));
        title.setSingleLine(true);toolbar.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        Button menu=button("⋮");menu.setContentDescription("Меню игры");menu.setOnClickListener(v->showMenu(menu));
        toolbar.addView(menu,new LinearLayout.LayoutParams(dp(48),dp(48)));root.addView(toolbar);
        statusBar=new LinearLayout(this);statusBar.setGravity(Gravity.CENTER_VERTICAL);statusBar.setPadding(dp(12),dp(3),dp(5),dp(3));statusBar.setBackgroundColor(color(R.color.surface));
        status=new TextView(this);status.setTextSize(13);status.setTextColor(color(R.color.text));statusBar.addView(status,new LinearLayout.LayoutParams(0,-2,1));
        retry=button("Повторить");retry.setOnClickListener(v->confirmReload());statusBar.addView(retry);
        reserve=button("Резерв");reserve.setOnClickListener(v->offerReserve());statusBar.addView(reserve);
        root.addView(statusBar);
        frame=new FrameLayout(this);root.addView(frame,new LinearLayout.LayoutParams(-1,0,1));
        root.requestApplyInsets();
        if(Build.VERSION.SDK_INT>=33) registerBack();
        if(state==null) openController();else {
            rendererDead=true;message("Предыдущий сеанс завершён. Откройте контроллер заново.",true);
        }
    }
    @android.annotation.TargetApi(33) private void registerBack(){
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::confirmExit);
    }
    private void openController(){
        cancelTimers();recovery=new RecoveryPolicy();loadFailed=false;rendererDead=false;networkLost=false;
        disposeWeb();toolbar.setVisibility(View.VISIBLE);frame.removeAllViews();
        try {
            web=new WebView(this);
            WebSettings settings=web.getSettings();
            // The chosen trusted controller needs JS and DOM storage. No native JS interface.
            settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);
            settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);
            settings.setAllowFileAccessFromFileURLs(false);settings.setAllowUniversalAccessFromFileURLs(false);
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            settings.setSafeBrowsingEnabled(true);settings.setSupportMultipleWindows(false);
            settings.setJavaScriptCanOpenWindowsAutomatically(false);
            settings.setMediaPlaybackRequiresUserGesture(true);
            CookieManager.getInstance().setAcceptThirdPartyCookies(web,false);
            WebView.setWebContentsDebuggingEnabled(false);
            chrome=new ControllerChromeClient(this);
            web.setWebViewClient(new ControllerWebViewClient(this));web.setWebChromeClient(chrome);
            web.setOnTouchListener((v,event)->{if(event.getAction()==MotionEvent.ACTION_DOWN){
                recovery.interaction();cancelInitialRetry();
            }return false;});
            web.setOnKeyListener((v,key,event)->{recovery.interaction();cancelInitialRetry();return false;});
            frame.addView(web,new FrameLayout.LayoutParams(-1,-1));
            message("Загружаем "+controller.host+"…",false);
            web.loadUrl(ControllerPolicy.home(controller));
        } catch(RuntimeException error) {
            disposeWeb();rendererDead=true;message("Системный WebView недоступен. Откройте сайт в браузере.",true);
        }
    }
    private void disposeWeb(){
        if(chrome!=null)chrome.cancelRequests();chrome=null;
        if(web!=null){WebView old=web;web=null;ViewGroup parent=(ViewGroup)old.getParent();if(parent!=null)parent.removeView(old);old.stopLoading();old.destroy();}
    }
    void rendererGone(WebView damaged){
        if(web!=damaged)return;
        cancelTimers();if(chrome!=null)chrome.cancelRequests();chrome=null;web=null;
        ViewGroup parent=(ViewGroup)damaged.getParent();if(parent!=null)parent.removeView(damaged);
        damaged.destroy();rendererDead=true;loadFailed=true;recovery.terminalError();
        message("Процесс WebView завершён. Нужен повторный вход.",true);
    }
    void pageStarted(){if(chrome!=null)chrome.cancelRequests();}
    void documentVisible(){recovery.documentVisible();cancelInitialRetry();}
    void pageFinished(){
        if(!loadFailed && !rendererDead){recovery.documentVisible();cancelInitialRetry();
            if(!networkLost) hideMessage();
        }
    }
    void pageError(boolean temporary,String description){
        if(rendererDead)return;loadFailed=true;
        if(!temporary){recovery.terminalError();cancelInitialRetry();}
        message(description,true);
        if(temporary && !networkLost && active && recovery.canAutoRetry()){
            long delay=recovery.temporaryInitialError(SystemClock.elapsedRealtime());
            if(delay>=0){
                message(description+" · повтор через "+(delay/1000)+" с",true);
                retryTask=()->{
                    retryTask=null;
                    if(web!=null && active && recovery.takeRetry(SystemClock.elapsedRealtime())){
                        loadFailed=false;message("Повторная загрузка…",false);
                        web.loadUrl(ControllerPolicy.home(controller));
                    }
                };
                handler.postDelayed(retryTask,delay);
            }
        }
    }
    void blockedNavigation(String url,boolean explicit){
        if(!explicit || !ControllerPolicy.safeExternal(url)){
            pageError(false,"Переход с выбранного домена заблокирован.");return;
        }
        new AlertDialog.Builder(this).setTitle("Открыть внешнюю ссылку?")
            .setMessage("Открыть "+ControllerPolicy.safeHost(url)+" в браузере?")
            .setNegativeButton("Отмена",null).setPositiveButton("Открыть",(d,w)->external(url)).show();
    }
    private void external(String url){
        if(!ControllerPolicy.safeExternal(url))return;
        try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}
        catch(RuntimeException error){message("Браузер не найден.",true);}
    }
    private void showMenu(View anchor){
        PopupMenu menu=new PopupMenu(this,anchor);
        menu.getMenu().add("Открыть контроллер в браузере");
        menu.getMenu().add("Перезагрузить страницу");
        if(recovery.mayOfferReserve()) menu.getMenu().add("Другой контроллер");
        menu.getMenu().add("Свернуть панель");
        menu.getMenu().add("Выйти из игры");
        menu.setOnMenuItemClickListener(item->{
            switch(item.getTitle().toString()){
                case "Открыть контроллер в браузере":
                    new AlertDialog.Builder(this).setTitle("Внешний браузер").setMessage("Может потребоваться заново ввести код и ник.").setNegativeButton("Отмена",null)
                            .setPositiveButton("Открыть",(d,w)->external(ControllerPolicy.home(controller))).show();break;
                case "Перезагрузить страницу":confirmReload();break;
                case "Другой контроллер":offerReserve();break;
                case "Свернуть панель":toggleToolbar();break;
                case "Выйти из игры":confirmExit();break;
                default:return false;
            }return true;
        });menu.show();
    }
    // A compact toolbar is always recoverable with the floating menu button.
    private void toggleToolbar(){
        toolbar.setVisibility(View.GONE);
        Button reveal=button("⋮");reveal.setContentDescription("Показать панель игры");
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(dp(44),dp(44),Gravity.TOP|Gravity.END);
        p.setMargins(0,dp(6),dp(6),0);frame.addView(reveal,p);
        reveal.setOnClickListener(v->{frame.removeView(reveal);toolbar.setVisibility(View.VISIBLE);});
    }
    private void offerReserve(){
        if(!recovery.mayOfferReserve())return;
        List<Endpoint> candidates=new ArrayList<>();
        for(Endpoint e:ControllerPolicy.controllers(ControllerPolicy.official(controller)))
            if(!e.id.equals(controller.id) && Compatibility.recommended(backend==null?null:backend.id,e,ControllerPolicy.official(controller)))candidates.add(e);
        if(candidates.isEmpty()){message("Подтверждённого резерва для этой связки нет.",true);return;}
        String[] names=new String[candidates.size()];
        for(int i=0;i<names.length;i++)names[i]=candidates.get(i).host;
        new AlertDialog.Builder(this).setTitle("Ручной выбор резерва")
            .setItems(names,(d,i)->{
                if(!recovery.mayOfferReserve())return;
                Endpoint chosen=candidates.get(i);
                new AlertDialog.Builder(this).setTitle(chosen.host)
                    .setMessage(Compatibility.evidence(backend==null?null:backend.id,chosen)+" Код комнаты и данные входа не переносятся.")
                    .setNegativeButton("Отмена",null).setPositiveButton("Открыть",(q,w)->{
                        if(!recovery.mayOfferReserve())return;
                        controller=chosen;title.setText(controller.host);
                        getSharedPreferences("play_settings",MODE_PRIVATE).edit().putString("controller",controller.id).apply();
                        openController();
                    }).show();
            }).setNegativeButton("Отмена",null).show();
    }
    private void confirmReload(){
        new AlertDialog.Builder(this).setTitle("Открыть контроллер заново?")
            .setMessage("Код, ник, незавершённый ответ и рисунок могут потеряться. Мы не повторяем отправку ответа.")
            .setNegativeButton("Отмена",null).setPositiveButton("Открыть заново",(d,w)->openController()).show();
    }
    private void confirmExit(){
        new AlertDialog.Builder(this).setTitle("Выйти из игры?").setMessage("Текущая страница и незавершённый ход будут закрыты.")
            .setNegativeButton("Продолжить игру",null).setPositiveButton("Выйти",(d,w)->finish()).show();
    }
    // API 33+ uses the platform dispatcher registered in onCreate; this override is for API 26–32.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @SuppressWarnings("deprecation") @Override public void onBackPressed(){confirmExit();}
    private void cancelInitialRetry(){recovery.cancelRetry();if(retryTask!=null)handler.removeCallbacks(retryTask);retryTask=null;}
    private void cancelTimers(){cancelInitialRetry();if(reminderTask!=null)handler.removeCallbacks(reminderTask);reminderTask=null;}
    private void message(String value,boolean showRetry){status.setText(value);statusBar.setVisibility(View.VISIBLE);retry.setVisibility(showRetry?View.VISIBLE:View.GONE);reserve.setVisibility(showRetry && recovery.mayOfferReserve()?View.VISIBLE:View.GONE);}
    private void hideMessage(){statusBar.setVisibility(View.GONE);}
    private void observeNetwork(){
        manager=(ConnectivityManager)getSystemService(Context.CONNECTIVITY_SERVICE);
        if(manager==null)return;
        final long gen=++monitorGeneration;
        monitor=new ConnectivityManager.NetworkCallback(){
            @Override public void onAvailable(Network n){handler.post(()->{if(gen==monitorGeneration)refreshNetwork();});}
            @Override public void onLost(Network n){handler.postDelayed(()->{if(gen==monitorGeneration)refreshNetwork();},300);}
            @Override public void onCapabilitiesChanged(Network n,NetworkCapabilities cap){handler.post(()->{if(gen==monitorGeneration)refreshNetwork();});}
        };
        try{manager.registerDefaultNetworkCallback(monitor);}catch(RuntimeException e){monitor=null;}
        refreshNetwork();
    }
    private void refreshNetwork(){
        if(manager==null)return;
        Network n=manager.getActiveNetwork();
        NetworkCapabilities cap=n==null?null:manager.getNetworkCapabilities(n);
        boolean available=cap!=null && cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        boolean returned=recovery.network(available,SystemClock.elapsedRealtime());
        if(!available){
            networkLost=true;cancelTimers();message("Связь потеряна · сохраняем страницу",false);
        }else if(returned || networkLost){
            networkLost=false;message("Сеть вернулась · ждём восстановления сайта",false);
            if(reminderTask!=null)handler.removeCallbacks(reminderTask);
            reminderTask=()->{
                reminderTask=null;
                if(!networkLost && recovery.recoveryReminderDue(SystemClock.elapsedRealtime()))
                    message("Если игра не восстановилась, откройте контроллер заново.",true);
            };
            handler.postDelayed(reminderTask,8000);
        }
    }
    @Override protected void onStart(){super.onStart();started=true;observeNetwork();}
    @Override protected void onResume(){
        super.onResume();active=true;
        if(getSharedPreferences("play_settings",MODE_PRIVATE).getBoolean("keep_screen",true)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(web!=null)web.onResume();
        if(loadFailed && !networkLost && !rendererDead)message("Если страница не восстановилась, откройте контроллер заново.",true);
    }
    @Override protected void onPause(){active=false;cancelInitialRetry();getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);if(web!=null)web.onPause();super.onPause();}
    @Override protected void onStop(){
        if(chrome!=null)chrome.onBackground();
        started=false;++monitorGeneration;
        if(monitor!=null && manager!=null)try{manager.unregisterNetworkCallback(monitor);}catch(RuntimeException ignored){}
        monitor=null;cancelTimers();super.onStop();
    }
    @Override public void onConfigurationChanged(Configuration configuration){super.onConfigurationChanged(configuration);root.requestApplyInsets();}
    @Override protected void onDestroy(){cancelTimers();disposeWeb();handler.removeCallbacksAndMessages(null);super.onDestroy();}
    @SuppressWarnings("deprecation") @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results){
        super.onRequestPermissionsResult(code,permissions,results);
        if(code==ControllerChromeClient.MEDIA && chrome!=null)chrome.mediaResult();
    }
    @SuppressWarnings("deprecation") @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==ControllerChromeClient.FILE && chrome!=null)chrome.fileResult(result,data);
    }
    private int color(int res){return getColor(res);}
    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private Button button(String text){Button b=new Button(this);b.setText(text);b.setAllCaps(false);b.setTextColor(color(R.color.primary));b.setMinWidth(dp(44));return b;}
}
