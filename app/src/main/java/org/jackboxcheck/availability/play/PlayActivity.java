package org.jackboxcheck.availability.play;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.util.Rational;
import android.app.AlertDialog;
import android.content.Context;
import android.content.ClipData;
import android.content.ClipboardManager;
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
import android.view.WindowInsetsController;
import android.graphics.drawable.GradientDrawable;
import org.jackboxcheck.availability.RecentSessions;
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
    public static final String CONTROLLER="controller_id", BACKEND="backend_id", ROOM_CODE="room_code", NICKNAME="nickname", AUTO_JOIN="auto_join";
    private Endpoint controller,backend;
    private RecoveryPolicy recovery=new RecoveryPolicy();
    private WebView web;
    private ControllerChromeClient chrome;
    private FrameLayout frame;
    private LinearLayout root,toolbar,statusBar;
    private TextView title,status;
    private Button retry,reserve,floatingMenu;
    private boolean fullScreen=true,joinPending,prefillPending;
    private ConnectivityManager manager;
    private ConnectivityManager.NetworkCallback monitor;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private boolean started,active,loadFailed,rendererDead,networkLost,pipRequested;
    private int beforePipToolbar=View.VISIBLE,beforePipStatus=View.GONE;
    private Runnable retryTask,reminderTask,formTask;
    private long formGeneration;
    private long monitorGeneration;
    Endpoint controller(){return controller;}
    boolean isCurrent(WebView view){return view!=null&&web==view&&!isFinishing()&&!isDestroyed();}
    boolean hasVisibleDocument(){return recovery.exposed();}
    boolean canAcceptSiteRequests(){
        return started && !pipRequested && !isInPictureInPictureMode() && !isFinishing() && web!=null && !rendererDead &&
                ControllerPolicy.trusted(controller,web.getUrl());
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if(state!=null){
            getIntent().putExtra(CONTROLLER,state.getString(CONTROLLER)).putExtra(BACKEND,state.getString(BACKEND))
                .putExtra(ROOM_CODE,state.getString(ROOM_CODE)).putExtra(NICKNAME,state.getString(NICKNAME));
            fullScreen=state.getBoolean("fullscreen",true);
        }
        controller=ControllerPolicy.byId(getIntent().getStringExtra(CONTROLLER));
        backend=Compatibility.backend(getIntent().getStringExtra(BACKEND));
        joinPending=state==null&&getIntent().getBooleanExtra(AUTO_JOIN,false);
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
        title=new TextView(this);title.setText(controller.name);title.setTextSize(15);title.setTypeface(null,Typeface.BOLD);title.setTextColor(color(R.color.text));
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
            installGameMenu();applyFullscreen();
            rendererDead=true;message("Предыдущий сеанс завершён. Откройте контроллер заново.",true);
        }
    }
    @Override protected void onSaveInstanceState(Bundle out){
        super.onSaveInstanceState(out);
        if(controller==null)return;
        out.putString(CONTROLLER,controller.id);out.putString(BACKEND,backend==null?null:backend.id);
        out.putString(ROOM_CODE,getIntent().getStringExtra(ROOM_CODE));out.putString(NICKNAME,getIntent().getStringExtra(NICKNAME));
        out.putBoolean("fullscreen",fullScreen);
    }
    @android.annotation.TargetApi(33) private void registerBack(){
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::confirmExit);
    }
    private void openController(){
        cancelTimers();recovery=new RecoveryPolicy();loadFailed=false;rendererDead=false;networkLost=false;
        prefillPending=hasPreparedInput();
        disposeWeb();frame.removeAllViews();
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
                recovery.interaction();joinPending=false;prefillPending=false;cancelForm();cancelInitialRetry();
            }return false;});
            web.setOnKeyListener((v,key,event)->{recovery.interaction();joinPending=false;prefillPending=false;cancelForm();cancelInitialRetry();return false;});
            frame.addView(web,new FrameLayout.LayoutParams(-1,-1));
            installGameMenu();applyFullscreen();
            message("Загружаем "+controller.host+"…",false);
            web.loadUrl(ControllerPolicy.home(controller));
        } catch(RuntimeException error) {
            disposeWeb();installGameMenu();applyFullscreen();rendererDead=true;message("Системный WebView недоступен. Откройте сайт в браузере.",true);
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
    void pageStarted(){cancelForm();if(chrome!=null)chrome.cancelRequests();}
    void documentVisible(){recovery.documentVisible();cancelInitialRetry();}
    void pageFinished(){
        if(!loadFailed && !rendererDead){recovery.documentVisible();cancelInitialRetry();
            if(!networkLost) hideMessage();
            if(prefillPending&&web!=null&&active){
                boolean submit=joinPending;
                joinPending=false;prefillPending=false;fillPrepared(submit);
            }
        }
    }
    private boolean hasPreparedInput(){
        String nick=getIntent().getStringExtra(NICKNAME);
        return RoomInput.code(getIntent().getStringExtra(ROOM_CODE))!=null&&nick!=null&&!nick.trim().isEmpty();
    }
    private void cancelForm(){
        ++formGeneration;
        if(formTask!=null)handler.removeCallbacks(formTask);
        formTask=null;
    }
    private void fillPrepared(boolean submit){
        cancelForm();
        if(!active||web==null||rendererDead||loadFailed||networkLost||!ControllerPolicy.trusted(controller,web.getUrl()))return;
        String script=JoinForm.script(controller,getIntent().getStringExtra(ROOM_CODE),getIntent().getStringExtra(NICKNAME),submit);
        if(script==null)return;
        long generation=formGeneration;
        attemptForm(web,script,generation,SystemClock.elapsedRealtime()+15000);
    }
    private void attemptForm(WebView target,String script,long generation,long deadline){
        if(generation!=formGeneration||!isCurrent(target)||!active||networkLost||rendererDead||loadFailed||
                !ControllerPolicy.trusted(controller,target.getUrl()))return;
        target.evaluateJavascript(script,value->{
            if(generation!=formGeneration||!isCurrent(target)||!active)return;
            if("\"submitted\"".equals(value)){
                Toast.makeText(this,"Запрос входа отправлен · ждём ответ игры",Toast.LENGTH_SHORT).show();
            }else if("\"filled\"".equals(value)){
                Toast.makeText(this,"Код и ник заполнены. Подтвердите вход.",Toast.LENGTH_LONG).show();
            }else if("\"waiting\"".equals(value)&&SystemClock.elapsedRealtime()<deadline){
                formTask=()->{formTask=null;attemptForm(target,script,generation,deadline);};
                handler.postDelayed(formTask,350);
            }else{
                Toast.makeText(this,"Форма не распознана. Можно повторить заполнение из меню.",Toast.LENGTH_LONG).show();
            }
        });
    }
    void pageError(boolean temporary,String description){
        if(rendererDead)return;cancelForm();loadFailed=true;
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
        if(hasPreparedInput()&&web!=null&&!rendererDead&&!loadFailed)menu.getMenu().add("Заполнить код и ник");
        if(RoomInput.code(getIntent().getStringExtra(ROOM_CODE))!=null)menu.getMenu().add("Скопировать код");
        if(getIntent().getStringExtra(NICKNAME)!=null)menu.getMenu().add("Скопировать ник");
        menu.getMenu().add("Перезагрузить страницу");
        menu.getMenu().add("Другой контроллер");
        menu.getMenu().add(fullScreen?"Показать панель":"Полный экран");
        menu.getMenu().add("Сохранить данные сеанса");
        menu.getMenu().add("Ориентация экрана");
        if(getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)&&recovery.exposed()&&web!=null&&!rendererDead)
            menu.getMenu().add("Картинка в картинке");
        menu.getMenu().add("Выйти из игры");
        menu.setOnMenuItemClickListener(item->{
            switch(item.getTitle().toString()){
                case "Открыть контроллер в браузере":
                    new AlertDialog.Builder(this).setTitle("Внешний браузер").setMessage("Может потребоваться заново ввести код и ник.").setNegativeButton("Отмена",null)
                            .setPositiveButton("Открыть",(d,w)->external(ControllerPolicy.home(controller))).show();break;
                case "Заполнить код и ник":fillPrepared(false);break;
                case "Скопировать код":copyPrepared(RoomInput.code(getIntent().getStringExtra(ROOM_CODE)));break;
                case "Скопировать ник":copyPrepared(getIntent().getStringExtra(NICKNAME));break;
                case "Перезагрузить страницу":confirmReload();break;
                case "Другой контроллер":offerReserve();break;
                case "Показать панель":case "Полный экран":fullScreen=!fullScreen;applyFullscreen();break;
                case "Сохранить данные сеанса":saveSession();break;
                case "Ориентация экрана":chooseOrientation();break;
                case "Картинка в картинке":pictureInPicture();break;
                case "Выйти из игры":confirmExit();break;
                default:return false;
            }return true;
        });menu.show();
    }
    private void copyPrepared(String value){
        if(value==null||value.isEmpty())return;
        ClipboardManager cb=(ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
        if(cb!=null)cb.setPrimaryClip(ClipData.newPlainText("Jackbox Client",value));
    }
    @android.annotation.SuppressLint("SourceLockedOrientationActivity")
    private void chooseOrientation(){
        String[] names={"Автоматически","Портретная","Альбомная"};
        int[] values={ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE};
        new AlertDialog.Builder(this).setTitle("Ориентация").setItems(names,(d,i)->setRequestedOrientation(values[i]))
            .setNegativeButton("Отмена",null).show();
    }
    private void pictureInPicture(){
        if(web==null||rendererDead||!recovery.exposed())return;
        pipRequested=true;
        try{
            if(!enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational(9,16)).build()))pipRequested=false;
        }catch(RuntimeException e){pipRequested=false;Toast.makeText(this,"Режим недоступен",Toast.LENGTH_SHORT).show();}
    }
    @Override public void onPictureInPictureModeChanged(boolean inPip,Configuration configuration){
        super.onPictureInPictureModeChanged(inPip,configuration);
        if(inPip){
            beforePipToolbar=toolbar.getVisibility();beforePipStatus=statusBar.getVisibility();
            if(chrome!=null)chrome.onBackground();
            toolbar.setVisibility(View.GONE);statusBar.setVisibility(View.GONE);
            for(int i=0;i<frame.getChildCount();i++){View v=frame.getChildAt(i);if(v!=web)v.setVisibility(View.GONE);}
        }else{
            toolbar.setVisibility(beforePipToolbar);statusBar.setVisibility(networkLost||loadFailed||rendererDead?View.VISIBLE:beforePipStatus);
            for(int i=0;i<frame.getChildCount();i++){View v=frame.getChildAt(i);if(v!=web)v.setVisibility(View.VISIBLE);}
            pipRequested=false;applyFullscreen();
        }
    }
    private void installGameMenu(){
        floatingMenu=new Button(this);floatingMenu.setText("⋮");floatingMenu.setTextSize(22);floatingMenu.setAllCaps(false);
        floatingMenu.setPadding(0,0,0,0);floatingMenu.setTextColor(0xffffffff);floatingMenu.setMinWidth(0);floatingMenu.setMinimumWidth(0);
        floatingMenu.setContentDescription("Меню игры");
        GradientDrawable bg=new GradientDrawable();bg.setShape(GradientDrawable.OVAL);bg.setColor(0xd91b2939);floatingMenu.setBackground(bg);
        FrameLayout.LayoutParams params=new FrameLayout.LayoutParams(dp(46),dp(46),Gravity.TOP|Gravity.END);
        params.setMargins(dp(8),dp(8),dp(8),dp(8));frame.addView(floatingMenu,params);
        floatingMenu.setOnClickListener(v->showMenu(floatingMenu));
    }
    @SuppressWarnings("deprecation") private void applyFullscreen(){
        if(isInPictureInPictureMode())return;
        if(floatingMenu!=null)floatingMenu.setVisibility(fullScreen?View.VISIBLE:View.GONE);
        toolbar.setVisibility(fullScreen?View.GONE:View.VISIBLE);
        if(Build.VERSION.SDK_INT>=30){
            WindowInsetsController c=getWindow().getInsetsController();
            if(c!=null){c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if(fullScreen)c.hide(WindowInsets.Type.systemBars());else c.show(WindowInsets.Type.systemBars());}
        }else getWindow().getDecorView().setSystemUiVisibility(fullScreen?(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION):0);
        root.requestApplyInsets();
    }
    @Override public void onWindowFocusChanged(boolean focused){super.onWindowFocusChanged(focused);if(focused&&root!=null)applyFullscreen();}
    private void saveSession(){
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(24),dp(8),dp(24),0);
        EditText code=new EditText(this);code.setHint("Код комнаты");code.setSingleLine(true);code.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4),new android.text.InputFilter.AllCaps()});code.setText(getIntent().getStringExtra(ROOM_CODE));form.addView(code);
        EditText nick=new EditText(this);nick.setHint("Ник");nick.setSingleLine(true);nick.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(32)});nick.setText(getIntent().getStringExtra(NICKNAME));form.addView(nick);
        new AlertDialog.Builder(this).setTitle("Данные сеанса").setView(form).setNegativeButton("Отмена",null)
            .setPositiveButton("Сохранить",(d,w)->{
                String c=RoomInput.code(code.getText().toString()),n=nick.getText().toString().trim();
                getIntent().putExtra(ROOM_CODE,c).putExtra(NICKNAME,n);
                android.content.SharedPreferences prefs=getSharedPreferences("play_settings",MODE_PRIVATE);
                if(prefs.getBoolean("remember_nick",true))prefs.edit().putString("nickname",n).apply();
                new RecentSessions(this).record(controller,backend,c,n);
            }).show();
    }
    private void offerReserve(){
        List<Endpoint> candidates=new ArrayList<>();
        for(Endpoint e:ControllerPolicy.controllers(ControllerPolicy.official(controller)))
            if(!e.id.equals(controller.id) && Compatibility.recommended(backend==null?null:backend.id,e,ControllerPolicy.official(controller)))candidates.add(e);
        if(candidates.isEmpty()){
            new AlertDialog.Builder(this).setTitle("Нет подтверждённого резерва")
                .setMessage("Для выбранного сервера нет другого известного совместимого контроллера. Можно сохранить текущую страницу или повторно открыть тот же сайт.")
                .setPositiveButton("ОК",null).show();return;
        }
        String[] names=new String[candidates.size()];
        for(int i=0;i<names.length;i++)names[i]=candidates.get(i).host;
        new AlertDialog.Builder(this).setTitle("Ручной выбор резерва")
            .setItems(names,(d,i)->{
                Endpoint chosen=candidates.get(i);
                new AlertDialog.Builder(this).setTitle(chosen.host)
                    .setMessage(Compatibility.evidence(backend==null?null:backend.id,chosen)+" Текущая страница будет закрыта. Код и ник сохранятся, но игровой токен, ход и рисунок нельзя перенести между сайтами. Вход нужно подтвердить заново.")
                    .setNegativeButton("Отмена",null).setPositiveButton("Открыть",(q,w)->{
                        joinPending=false;controller=chosen;getIntent().putExtra(CONTROLLER,controller.id);title.setText(controller.name);
                        new RecentSessions(this).record(controller,backend,getIntent().getStringExtra(ROOM_CODE),getIntent().getStringExtra(NICKNAME));
                        getSharedPreferences("play_settings",MODE_PRIVATE).edit().putString("controller",controller.id)
                            .putString("room_backend",backend==null?"":backend.id).apply();
                        openController();
                    }).show();
            }).setNegativeButton("Отмена",null).show();
    }
    private void confirmReload(){
        new AlertDialog.Builder(this).setTitle("Открыть контроллер заново?")
            .setMessage("Код, ник, незавершённый ответ и рисунок могут потеряться. Мы не повторяем отправку ответа.")
            .setNegativeButton("Отмена",null).setPositiveButton("Открыть заново",(d,w)->{joinPending=false;openController();}).show();
    }
    private void confirmExit(){
        new AlertDialog.Builder(this).setTitle("Выйти из игры?").setMessage("Текущая страница и незавершённый ход будут закрыты.")
            .setNegativeButton("Продолжить игру",null).setPositiveButton("Выйти",(d,w)->finish()).show();
    }
    // API 33+ uses the platform dispatcher registered in onCreate; this override is for API 26–32.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @SuppressWarnings("deprecation") @Override public void onBackPressed(){confirmExit();}
    private void cancelInitialRetry(){recovery.cancelRetry();if(retryTask!=null)handler.removeCallbacks(retryTask);retryTask=null;}
    private void cancelTimers(){cancelForm();cancelInitialRetry();if(reminderTask!=null)handler.removeCallbacks(reminderTask);reminderTask=null;}
    private void message(String value,boolean showRetry){status.setText(value);if(!isInPictureInPictureMode())statusBar.setVisibility(View.VISIBLE);retry.setVisibility(showRetry?View.VISIBLE:View.GONE);reserve.setVisibility(showRetry?View.VISIBLE:View.GONE);}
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
                    message("Связь восстановлена. Если игра зависла, используйте меню.",true);
            };
            handler.postDelayed(reminderTask,8000);
        }
    }
    @Override protected void onStart(){super.onStart();started=true;observeNetwork();}
    @Override protected void onResume(){
        super.onResume();active=true;
        if(getSharedPreferences("play_settings",MODE_PRIVATE).getBoolean("keep_screen",true)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(web!=null){web.onResume();if(prefillPending&&recovery.exposed()&&!loadFailed){boolean submit=joinPending;prefillPending=false;joinPending=false;fillPrepared(submit);}}
        if(loadFailed && !networkLost && !rendererDead)message("Если страница не восстановилась, откройте контроллер заново.",true);
    }
    @Override protected void onPause(){active=false;joinPending=false;prefillPending=false;cancelForm();cancelInitialRetry();getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);if(web!=null && !pipRequested && !isInPictureInPictureMode())web.onPause();super.onPause();}
    @Override protected void onStop(){
        if(chrome!=null)chrome.onBackground();
        if(web!=null)web.onPause();pipRequested=false;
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
