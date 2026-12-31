package org.jackboxcheck.availability;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebView;
import org.jackboxcheck.availability.play.PlayActivity;
import java.util.ArrayList;
import java.util.List;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.*;
import android.text.InputFilter;
import android.text.InputType;
import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;
import org.jackboxcheck.availability.core.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import javax.net.ssl.HttpsURLConnection;

public final class MainActivity extends Activity {
    private static final String REPO = "Basil-AS/jackbox_client";
    private static final String LATEST_RELEASE_API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final String ALLOWED_DL_PREFIX = "https://github.com/" + REPO + "/releases/download/";
    private static final String OBTAINIUM_LINK = "obtainium://add/https://github.com/" + REPO;
    private CheckerApplication app;
    private LinearLayout root, content, summary, groups, diagnostics;
    private ScrollView playPanel,settingsPanel;
    private Button playTab,diagnosticTab,settingsTab;
    private int page;
    private LinearLayout recentCard;
    private TextView connectionSummary, connectionEvidence, roomHint;
    private Button joinButton;
    private boolean joining, foreground, showExtra;
    private int joinAttempt;
    private String lastStoredNick;
    private Endpoint chosen;
    private Endpoint roomBackend;
    private EditText roomCode,nickname;
    private String pendingCode="",pendingNick="";
    private boolean rememberNick;
    private Switch rememberNickSwitch;
    private RecentSessions history;
    private SharedPreferences preferences;
    private ConnectivityManager manager;
    private ConnectivityManager.NetworkCallback monitor;
    private ScrollView scroll;
    private Button start, share;
    private CheckBox deep;
    private ProgressBar bar;
    private TextView progress, network;
    private final Set<String> expanded=new HashSet<>();
    private final Runnable observer=this::render;
    private int bg,surface,text,muted,primary,onPrimary,good,warn,bad,line;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        app=(CheckerApplication)getApplication();
        preferences=getSharedPreferences("play_settings",MODE_PRIVATE);
        chosen=ControllerPolicy.byId(preferences.getString("controller","wi"));
        if(chosen==null)chosen=ControllerPolicy.byId("wi");
        history=new RecentSessions(this);
        rememberNick=preferences.getBoolean("remember_nick",true);
        if(rememberNick)pendingNick=preferences.getString("nickname","");
        lastStoredNick=preferences.getString("nickname","");
        roomBackend=Compatibility.backend(preferences.getString("room_backend",""));
        if(roomBackend==null&&ControllerPolicy.official(chosen)&&!preferences.contains("room_backend"))roomBackend=Compatibility.backend("official-ecast");
        if(state!=null){
            pendingCode=state.getString("room_code","");
            pendingNick=state.getString("nickname",pendingNick);
            if(state.containsKey("backend"))roomBackend=Compatibility.backend(state.getString("backend"));
        }
        bg=color(R.color.background); surface=color(R.color.surface); text=color(R.color.text);
        muted=color(R.color.muted); primary=color(R.color.primary); onPrimary=color(R.color.on_primary);
        good=color(R.color.good); warn=color(R.color.warn); bad=color(R.color.bad); line=color(R.color.line);
        root=column();
        root.setBackgroundColor(bg);
        setContentView(root);
        root.setOnApplyWindowInsetsListener((view,insets)->{
            int top,bottom,left,right;
            if (Build.VERSION.SDK_INT>=30) {
                android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                top=bars.top; bottom=bars.bottom; left=bars.left; right=bars.right;
            } else {
                top=insets.getSystemWindowInsetTop(); bottom=insets.getSystemWindowInsetBottom();
                left=insets.getSystemWindowInsetLeft(); right=insets.getSystemWindowInsetRight();
            }
            root.setPadding(dp(16)+left,dp(10)+top,dp(16)+right,bottom);
            return insets;
        });
        root.requestApplyInsets();
        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark=new ImageView(this);mark.setImageResource(R.mipmap.ic_launcher);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(mark,new LinearLayout.LayoutParams(dp(42),dp(42)));
        LinearLayout headingBox=column();
        headingBox.setPadding(dp(10),0,0,0);
        headingBox.addView(label("Jackbox Client",24,text,true));
        network=label("",12,muted,false);headingBox.addView(network);
        header.addView(headingBox,new LinearLayout.LayoutParams(0,-2,1));root.addView(header);
        gap(root,14);
        LinearLayout nav=new LinearLayout(this);nav.setGravity(Gravity.CENTER);
        nav.setBackground(shape(surface,18,true));nav.setPadding(dp(4),dp(4),dp(4),dp(4));
        playTab=button("Играть",true);diagnosticTab=button("Диагностика",false);settingsTab=button("Настройки",false);
        for(Button tab:new Button[]{playTab,diagnosticTab,settingsTab}) {
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(54),1);lp.setMargins(dp(2),0,dp(2),0);nav.addView(tab,lp);
        }
        playTab.setOnClickListener(v->showPage(0));diagnosticTab.setOnClickListener(v->showPage(1));settingsTab.setOnClickListener(v->showPage(2));
        playPanel=makePlayPanel();
        root.addView(playPanel,new LinearLayout.LayoutParams(-1,0,1));
        settingsPanel=makeSettingsPanel();
        root.addView(settingsPanel,new LinearLayout.LayoutParams(-1,0,1));
        diagnostics=column();
        root.addView(diagnostics,new LinearLayout.LayoutParams(-1,0,1));
        start=button("Проверить серверы и контроллеры",true);
        start.setId(View.generateViewId());
        start.setContentDescription("Проверить серверы и контроллеры");
        start.setOnClickListener(v->{ if(app.running) app.stop(); else { expanded.clear(); app.start(deep.isChecked()); }});
        diagnostics.addView(start,new LinearLayout.LayoutParams(-1,dp(54)));
        deep=new CheckBox(this);
        deep.setText("Расширенный тест · 5 замеров");
        deep.setTextColor(muted); deep.setTextSize(14);
        deep.setButtonTintList(ColorStateList.valueOf(primary));
        diagnostics.addView(deep);
        bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        bar.setProgressTintList(ColorStateList.valueOf(primary)); bar.setProgressBackgroundTintList(ColorStateList.valueOf(line));
        diagnostics.addView(bar,new LinearLayout.LayoutParams(-1,dp(5)));
        progress=label("",13,muted,false);
        diagnostics.addView(progress);
        gap(diagnostics,10);
        scroll=new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.setClipToPadding(false);
        content=column(); content.setPadding(0,0,0,dp(20));
        scroll.addView(content,new ScrollView.LayoutParams(-1,-2));
        diagnostics.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        summary=column(); content.addView(summary);
        groups=column(); content.addView(groups);
        share=button("Поделиться результатом",false);
        share.setOnClickListener(v->{
            Intent i=new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,report());
            startActivity(Intent.createChooser(i,"Результаты проверки"));
        });
        diagnostics.addView(share,new LinearLayout.LayoutParams(-1,dp(46)));
        gap(root,8);root.addView(nav);gap(root,8);
        showPage(state==null?0:state.getInt("page",0));
    }
    @Override protected void onSaveInstanceState(Bundle out){super.onSaveInstanceState(out);out.putInt("page",page);out.putString("room_code",roomCode.getText().toString());
        out.putString("nickname",nickname.getText().toString());
        out.putString("backend",roomBackend==null?"":roomBackend.id);
    }
    @Override protected void onResume(){super.onResume();foreground=true;}
    @Override protected void onPause(){foreground=false;super.onPause();}
    @Override protected void onStart() {
        super.onStart();
        String storedNick=preferences.getString("nickname","");
        if(rememberNick && nickname!=null && !storedNick.equals(lastStoredNick))nickname.setText(storedNick);
        lastStoredNick=storedNick;
        Endpoint latest=ControllerPolicy.byId(preferences.getString("controller","wi"));
        if(latest!=null && !latest.id.equals(chosen.id)){
            chosen=latest; refreshConnection();
        }
        if(roomBackend!=null&&Compatibility.status(roomBackend.id,chosen)==Compatibility.Status.UNKNOWN){
            // Preserve explicit room selection. Do not silently change the host.
            refreshConnection();
        }
        refreshRecent();app.attach(observer);
        manager=(ConnectivityManager)getSystemService(Context.CONNECTIVITY_SERVICE);
        if(manager!=null){
            monitor=new ConnectivityManager.NetworkCallback(){
                @Override public void onAvailable(Network n){runOnUiThread(()->{if(monitor==this){app.networkObserved();render();}});}
                @Override public void onLost(Network n){runOnUiThread(()->{if(monitor==this){app.networkObserved();render();}});}
                @Override public void onCapabilitiesChanged(Network n,NetworkCapabilities cap){runOnUiThread(()->{if(monitor==this){app.networkObserved();render();}});}
            };
            try{manager.registerDefaultNetworkCallback(monitor);}catch(RuntimeException ignored){monitor=null;}
        }
    }
    @Override protected void onStop() {
        if(manager!=null && monitor!=null)try{manager.unregisterNetworkCallback(monitor);}catch(RuntimeException ignored){}
        monitor=null;app.detach(observer);super.onStop();
    }
    private void showPage(int value){
        page=value>=0 && value<=2?value:0;
        playPanel.setVisibility(page==0?View.VISIBLE:View.GONE);
        diagnostics.setVisibility(page==1?View.VISIBLE:View.GONE);
        settingsPanel.setVisibility(page==2?View.VISIBLE:View.GONE);
        styleTab(playTab,page==0);styleTab(diagnosticTab,page==1);styleTab(settingsTab,page==2);
        if(page==1)render();
        if(page==0){refreshRecent();refreshConnection();}
    }
    private void styleTab(Button tab,boolean selected){
        tab.setTextColor(selected?onPrimary:primary);
        tab.setBackground(shape(selected?primary:surface,12,!selected));
        tab.setSelected(selected);
    }
    private ScrollView makePlayPanel(){
        ScrollView panel=new ScrollView(this);panel.setFillViewport(false);panel.setClipToPadding(false);
        LinkedPanel body=new LinkedPanel(this);panel.addView(body);
        body.setFocusableInTouchMode(true);body.requestFocus();
        LinearLayout card=card(body);
        card.addView(label("Подключиться к игре",24,text,true));gap(card,4);
        card.addView(label("Введите код с экрана игры",14,muted,false));gap(card,16);
        card.addView(label("Код комнаты",14,text,true));gap(card,6);
        roomCode=new EditText(this);roomCode.setHint("ABCD");roomCode.setSingleLine(true);
        roomCode.setTextSize(26);roomCode.setLetterSpacing(0.18f);
        roomCode.setGravity(Gravity.CENTER);roomCode.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        roomCode.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);
        roomCode.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4),new InputFilter.AllCaps()});roomCode.setText(pendingCode);
        roomCode.setContentDescription("Код комнаты");styleInput(roomCode);
        roomCode.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_NEXT);
        LinearLayout codeRow=new LinearLayout(this);codeRow.setGravity(Gravity.CENTER_VERTICAL);card.addView(codeRow);
        codeRow.addView(roomCode,new LinearLayout.LayoutParams(0,dp(64),1));
        Button qr=button("QR-код",false);qr.setContentDescription("Сканировать QR-код комнаты");qr.setOnClickListener(v->scanQr());
        LinearLayout.LayoutParams qrParams=new LinearLayout.LayoutParams(dp(90),dp(64));qrParams.leftMargin=dp(8);codeRow.addView(qr,qrParams);
        gap(card,12);card.addView(label("Имя игрока",14,text,true));gap(card,6);
        nickname=new EditText(this);nickname.setHint("Ваш ник");nickname.setSingleLine(true);styleInput(nickname);
        nickname.setContentDescription("Имя игрока");nickname.setFilters(new InputFilter[]{new InputFilter.LengthFilter(32)});nickname.setText(pendingNick);
        nickname.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO);
        roomCode.setId(View.generateViewId());nickname.setId(View.generateViewId());roomCode.setNextFocusForwardId(nickname.getId());
        LinearLayout nickRow=new LinearLayout(this);nickRow.setGravity(Gravity.CENTER_VERTICAL);card.addView(nickRow);
        nickRow.addView(nickname,new LinearLayout.LayoutParams(0,dp(54),1));
        Button profiles=button("Профили",false);profiles.setOnClickListener(v->showProfiles());
        LinearLayout.LayoutParams profileParams=new LinearLayout.LayoutParams(dp(100),dp(54));profileParams.leftMargin=dp(8);nickRow.addView(profiles,profileParams);
        gap(card,8);
        Switch remember=new Switch(this);rememberNickSwitch=remember;remember.setText("Запомнить ник");remember.setTextColor(muted);remember.setChecked(rememberNick);card.addView(remember);
        remember.setOnCheckedChangeListener((v,on)->{rememberNick=on;saveNickname();});
        roomHint=label("",13,muted,false);
        gap(card,12);
        joinButton=button("Играть",true);joinButton.setTextSize(17);joinButton.setOnClickListener(v->launch(chosen,roomBackend));
        card.addView(joinButton,new LinearLayout.LayoutParams(-1,dp(58)));gap(card,8);card.addView(roomHint);
        nickname.setOnEditorActionListener((v,action,event)->{
            if(action==android.view.inputmethod.EditorInfo.IME_ACTION_GO){if(joinButton.isEnabled())joinButton.performClick();return true;}return false;
        });
        android.text.TextWatcher watcher=new android.text.TextWatcher(){
            @Override public void beforeTextChanged(CharSequence value,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence value,int start,int before,int count){if(rememberNick)saveNickname();refreshConnection();}
            @Override public void afterTextChanged(android.text.Editable value){}
        };
        nickname.addTextChangedListener(watcher);roomCode.addTextChangedListener(watcher);
        LinearLayout connection=card(body);
        connection.addView(label("Подключение",17,text,true));gap(connection,8);
        connectionSummary=label("",17,text,true);connection.addView(connectionSummary);
        connectionEvidence=label("",13,muted,false);connection.addView(connectionEvidence);gap(connection,12);
        Button change=button("Выбрать контроллер и сервер",false);change.setOnClickListener(v->showConnection());connection.addView(change);
        Button checkRoom=button("Проверить мою комнату",false);
        checkRoom.setOnClickListener(v->checkOwnRoom(checkRoom));connection.addView(checkRoom);
        recentCard=card(body);refreshRecent();
        LinearLayout tools=card(body);
        tools.addView(label("Дополнительно",16,text,true));gap(tools,6);
        Button check=button("Проверить серверы перед игрой",false);check.setOnClickListener(v->showPage(1));tools.addView(check);
        Button browser=button("Открыть контроллер в браузере",false);browser.setOnClickListener(v->open(chosen.host));tools.addView(browser);
        refreshConnection();
        return panel;
    }
    private void styleInput(EditText field){
        field.setTextColor(text);field.setHintTextColor(muted);
        field.setBackground(shape(bg,14,true));field.setPadding(dp(14),dp(10),dp(14),dp(10));
    }
    private void refreshConnection(){
        if(connectionSummary==null||connectionEvidence==null||roomHint==null||roomCode==null||nickname==null)return;
        connectionSummary.setText(chosen.name+" · "+chosen.host);
        String host=roomBackend==null?"Сервер комнаты: не указан":roomBackend.name+" · "+roomBackend.host;
        String signal="";int signalColor=muted;
        if(app.fresh())for(Result r:app.results)if(r.endpoint.id.equals(chosen.id)&&r.root()!=null){
            Stats st=r.root();signal=st.stable()?" · "+st.p50+" мс":st.good==0?" · нет ответа":" · нестабильно";
            signalColor=st.stable()?good:warn;
        }
        connectionEvidence.setText(host+signal);
        connectionEvidence.setTextColor(roomBackend!=null&&Compatibility.status(roomBackend.id,chosen)==Compatibility.Status.UNKNOWN?warn:signalColor);
        String raw=roomCode.getText().toString().trim();String code=RoomInput.code(raw);
        String nick=nickname.getText().toString().trim();
        boolean invalid=!raw.isEmpty()&&code==null;
        joinButton.setEnabled(!joining&&!invalid);
        joinButton.setText(joining?"Проверяем комнату…":code!=null&&!nick.isEmpty()?"Войти в игру":"Открыть контроллер");
        roomHint.setTextColor(invalid?warn:muted);
        roomHint.setText(invalid?"Нужны 4 латинские буквы.":code!=null&&!nick.isEmpty()?
            roomBackend==null?"Выберите сервер комнаты для автоматического входа.":Compatibility.status(roomBackend.id,chosen)==Compatibility.Status.DECLARED?
            "Проверим код на выбранном сервере перед входом.":"Совместимость пары требует ручной проверки.":
            "Можно открыть контроллер без кода и ника.");
    }
    private void showConnection(){
        LinearLayout form=column();form.setPadding(dp(24),dp(10),dp(24),dp(8));
        form.addView(label("Контроллер",15,text,true));gap(form,4);
        List<Endpoint> sites=new ArrayList<>(ControllerPolicy.controllers(false));sites.addAll(ControllerPolicy.controllers(true));
        List<String> names=new ArrayList<>();int selected=0;
        for(int i=0;i<sites.size();i++){Endpoint site=sites.get(i);names.add(site.name+" · "+site.host);if(site.id.equals(chosen.id))selected=i;}
        Spinner cs=new Spinner(this);cs.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,names));cs.setSelection(selected);form.addView(cs);
        gap(form,14);form.addView(label("Сервер комнаты",15,text,true));gap(form,4);
        List<Endpoint> servers=new ArrayList<>();servers.add(null);List<String> labels=new ArrayList<>();labels.add("Не знаю · ручной вход");
        for(Endpoint e:Endpoint.catalog())if(e.kind==Endpoint.Kind.BACKEND){servers.add(e);labels.add(e.name);}
        Spinner bs=new Spinner(this);bs.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,labels));
        for(int i=1;i<servers.size();i++)if(roomBackend!=null&&roomBackend.id.equals(servers.get(i).id))bs.setSelection(i);
        form.addView(bs);gap(form,10);
        TextView hint=label("",13,muted,false);form.addView(hint);
        Runnable update=()->{Endpoint c=sites.get(Math.max(0,cs.getSelectedItemPosition())),b=servers.get(Math.max(0,bs.getSelectedItemPosition()));
            hint.setText(Compatibility.evidence(b==null?null:b.id,c)+" Сервер должен совпадать с сервером организатора.");
            hint.setTextColor(Compatibility.status(b==null?null:b.id,c)==Compatibility.Status.UNKNOWN?warn:muted);};
        AdapterView.OnItemSelectedListener listener=new AdapterView.OnItemSelectedListener(){
            @Override public void onItemSelected(AdapterView<?> parent,View view,int position,long id){update.run();}
            @Override public void onNothingSelected(AdapterView<?> parent){}
        };
        cs.setOnItemSelectedListener(listener);bs.setOnItemSelectedListener(listener);
        new AlertDialog.Builder(this).setTitle("Подключение").setView(form).setNegativeButton("Отмена",null)
            .setPositiveButton("Сохранить",(d,w)->{
                setConnection(sites.get(Math.max(0,cs.getSelectedItemPosition())),servers.get(Math.max(0,bs.getSelectedItemPosition())));
            }).show();
    }
    private void setConnection(Endpoint controller,Endpoint backend){
        chosen=controller;roomBackend=backend;
        preferences.edit().putString("controller",chosen.id).putString("room_backend",backend==null?"":backend.id).apply();
        refreshConnection();
    }
    private void refreshRecent(){
        if(recentCard==null)return;recentCard.removeAllViews();
        List<RecentSessions.Entry> entries=history.enabled()?history.read():java.util.Collections.emptyList();
        recentCard.setVisibility(entries.isEmpty()?View.GONE:View.VISIBLE);
        if(entries.isEmpty())return;
        recentCard.addView(label("Последние входы",17,text,true));gap(recentCard,8);
        for(int i=0;i<Math.min(3,entries.size());i++){
            RecentSessions.Entry entry=entries.get(i);Endpoint site=ControllerPolicy.byId(entry.controller);
            LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(0,dp(6),0,dp(6));
            LinearLayout info=column();info.addView(label((entry.code.isEmpty()?"Без кода":entry.code)+(entry.nick.isEmpty()?"":" · "+entry.nick),16,text,true));
            info.addView(label(site.name+" · "+android.text.format.DateUtils.getRelativeTimeSpanString(entry.when),12,muted,false));
            row.addView(info,new LinearLayout.LayoutParams(0,-2,1));Button use=button("Повторить",false);use.setOnClickListener(v->prepareEntry(entry));
            row.addView(use,new LinearLayout.LayoutParams(dp(100),dp(44)));recentCard.addView(row);
        }
        Button all=button("Вся история",false);all.setOnClickListener(v->showHistory());recentCard.addView(all);
    }
    private void prepareEntry(RecentSessions.Entry entry){
        Endpoint controller=ControllerPolicy.byId(entry.controller);if(controller==null)return;
        setConnection(controller,Compatibility.backend(entry.backend));roomCode.setText(entry.code);nickname.setText(entry.nick);showPage(0);
    }
    private void showHistory(){
        List<RecentSessions.Entry> list=history.read();
        if(list.isEmpty()){new AlertDialog.Builder(this).setTitle("Последние сеансы").setMessage("После открытия контроллера здесь появятся код, ник и выбранный сервер.").setPositiveButton("ОК",null).show();return;}
        String[] labels=new String[list.size()];
        java.text.DateFormat format=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT);
        for(int i=0;i<list.size();i++){
            RecentSessions.Entry entry=list.get(i);
            Endpoint controller=ControllerPolicy.byId(entry.controller);
            labels[i]=controller.name+" · "+(entry.code.isEmpty()?"Без кода":entry.code)+" · "+entry.nick+"\n"+format.format(new java.util.Date(entry.when));
        }
        new AlertDialog.Builder(this).setTitle("Последние сеансы").setItems(labels,(d,i)->{
            RecentSessions.Entry entry=list.get(i);
            Endpoint controller=ControllerPolicy.byId(entry.controller);
            new AlertDialog.Builder(this).setTitle(controller.name)
                .setMessage((entry.code.isEmpty()?"Без кода":entry.code)+" · "+entry.nick+"\nСеанс не подтверждает, что комната ещё существует.")
                .setNegativeButton("Отмена",null).setNeutralButton("Удалить",(a,w)->{history.remove(entry);refreshRecent();})
                .setPositiveButton("Подготовить вход",(a,w)->{
                    prepareEntry(entry);
                }).show();
        }).setNegativeButton("Закрыть",null).show();
    }
    private void showProfiles(){
        Set<String> stored=new HashSet<>(preferences.getStringSet("nickname_profiles",java.util.Collections.emptySet()));
        List<String> names=new ArrayList<>(stored);java.util.Collections.sort(names);
        String current=nickname.getText().toString().trim();
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("Профили ников");
        if(names.isEmpty())dialog.setMessage("Нет сохранённых ников. Введите ник и добавьте его.");
        else dialog.setItems(names.toArray(new String[0]),(d,i)->nickname.setText(names.get(i)));
        dialog.setNegativeButton("Закрыть",null);
        if(!current.isEmpty()&&!stored.contains(current)&&stored.size()<20)
            dialog.setPositiveButton("Сохранить текущий",(d,w)->{stored.add(current);preferences.edit().putStringSet("nickname_profiles",stored).apply();});
        if(!names.isEmpty())dialog.setNeutralButton("Удалить профиль",(d,w)->new AlertDialog.Builder(this)
            .setTitle("Удалить профиль").setItems(names.toArray(new String[0]),(a,i)->{
                stored.remove(names.get(i));preferences.edit().putStringSet("nickname_profiles",stored).apply();
            }).setNegativeButton("Отмена",null).show());
        dialog.show();
    }
    private void saveNickname(){
        SharedPreferences.Editor edit=preferences.edit().putBoolean("remember_nick",rememberNick);
        if(rememberNick)edit.putString("nickname",nickname.getText().toString().trim());else edit.remove("nickname");
        edit.apply();lastStoredNick=rememberNick?nickname.getText().toString().trim():"";
    }
    @SuppressWarnings("deprecation") private void scanQr(){
        try{
            new IntentIntegrator(this).setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
                .setPrompt("Наведите камеру на QR-код комнаты").setBeepEnabled(false)
                .setOrientationLocked(false).initiateScan();
        }catch(RuntimeException ex){Toast.makeText(this,"Сканер недоступен. Введите код вручную.",Toast.LENGTH_LONG).show();}
    }
    @SuppressWarnings("deprecation") @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        IntentResult result=IntentIntegrator.parseActivityResult(requestCode,resultCode,data);
        if(result==null||result.getContents()==null)return;
        RoomInput parsed=RoomInput.parse(result.getContents(),chosen);
        if(parsed==null){Toast.makeText(this,"QR не содержит поддерживаемого кода комнаты.",Toast.LENGTH_LONG).show();return;}
        new AlertDialog.Builder(this).setTitle("Код из QR")
            .setMessage(parsed.code+" · "+parsed.controller.host+"\nСсылка не будет открыта автоматически.")
            .setNegativeButton("Отмена",null).setPositiveButton("Использовать",(d,w)->{
                Endpoint suggested=roomBackend;
                if(suggested!=null&&Compatibility.status(suggested.id,parsed.controller)==Compatibility.Status.UNKNOWN)suggested=null;
                setConnection(parsed.controller,suggested);roomCode.setText(parsed.code);showPage(0);
            }).show();
    }
    private void checkOwnRoom(Button button){
        String code=RoomInput.code(roomCode.getText().toString());
        Endpoint backend=roomBackend,controller=chosen;
        if(code==null||backend==null){Toast.makeText(this,"Введите свой код и выберите сервер комнаты.",Toast.LENGTH_LONG).show();return;}
        new AlertDialog.Builder(this).setTitle("Проверить собственную комнату?")
            .setMessage("Один запрос на "+backend.host+". Код не будет отправлен другим серверам.")
            .setNegativeButton("Отмена",null).setPositiveButton("Проверить",(d,w)->{
                button.setEnabled(false);button.setText("Проверяем…");
                new Thread(()->{
                    String message=RoomLookup.check(backend,controller,code).message;
                    runOnUiThread(()->{
                        if(isFinishing()||isDestroyed())return;
                        button.setEnabled(true);button.setText("Проверить мою комнату");
                        if(foreground)new AlertDialog.Builder(this).setTitle(backend.host).setMessage(message).setPositiveButton("ОК",null).show();
                    });
                },"room-lookup").start();
            }).show();
    }
    private ScrollView makeSettingsPanel(){
        ScrollView panel=new ScrollView(this);LinkedPanel body=new LinkedPanel(this);panel.addView(body);
        LinearLayout updates=card(body);updates.addView(label("Обновления",21,text,true));gap(updates,6);
        updates.addView(label("Установлена версия "+currentVersionName()+" · подписанный APK",14,muted,false));
        gap(updates,8);
        Button checkUpd=button("Проверить обновление на GitHub",true);
        checkUpd.setOnClickListener(v->checkForUpdates(checkUpd));updates.addView(checkUpd);
        gap(updates,6);
        Button obtainium=button("Подключить Obtainium (автообновление)",false);
        obtainium.setOnClickListener(v->openObtainium());updates.addView(obtainium);
        LinearLayout c=card(body);c.addView(label("Игровой экран",21,text,true));
        Switch keep=new Switch(this);keep.setText("Не выключать экран во время игры");keep.setTextColor(text);
        keep.setChecked(preferences.getBoolean("keep_screen",true));keep.setOnCheckedChangeListener((v,on)->preferences.edit().putBoolean("keep_screen",on).apply());c.addView(keep);
        gap(c,8);c.addView(label("Камера и микрофон запрашиваются только когда их требует выбранный сайт.",14,muted,false));
        Button permissions=button("Разрешения Android",false);
        permissions.setOnClickListener(v->{
            try{startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));}
            catch(android.content.ActivityNotFoundException ex){Toast.makeText(this,"Настройки недоступны",Toast.LENGTH_SHORT).show();}
        });c.addView(permissions);
        LinearLayout privacy=card(body);privacy.addView(label("Игровые данные",21,text,true));gap(privacy,6);
        Switch keepHistory=new Switch(this);keepHistory.setText("Хранить последние 30 сеансов");keepHistory.setChecked(history.enabled());
        keepHistory.setOnCheckedChangeListener((v,on)->{history.setEnabled(on);refreshRecent();});privacy.addView(keepHistory);
        Button clearHistory=button("Очистить историю сеансов",false);clearHistory.setOnClickListener(v->new AlertDialog.Builder(this)
            .setTitle("Очистить историю?").setNegativeButton("Отмена",null).setPositiveButton("Очистить",(d,w)->{history.clear();refreshRecent();}).show());privacy.addView(clearHistory);
        privacy.addView(label("Приложение не хранит коды и ответы в журналах. Сайты контроллеров могут хранить cookies и локальные данные. Очистка выйдет из игровых сессий всех встроенных контроллеров, но не удалит данные внешнего браузера.",14,muted,false));
        Button clear=button("Очистить игровые данные",false);clear.setOnClickListener(v->{
            new AlertDialog.Builder(this).setTitle("Очистить данные всех контроллеров?")
                .setMessage("Cookies, локальное хранилище, кеш WebView и профили ников будут удалены.")
                .setNegativeButton("Отмена",null).setPositiveButton("Очистить",(d,w)->clearGameData()).show();
        });privacy.addView(clear);
        return panel;
    }
    private String currentVersionName(){
        try{
            String v=getPackageManager().getPackageInfo(getPackageName(),0).versionName;
            return v==null||v.isEmpty()?"0.0.0":v;
        }catch(Exception ex){return "0.0.0";}
    }
    private static int compareVersions(String a,String b){
        String[] pa=a.replaceFirst("^[vV]","").replaceFirst("-.*$","").split("\\."),
                 pb=b.replaceFirst("^[vV]","").replaceFirst("-.*$","").split("\\.");
        for(int i=0;i<3;i++){
            int va=i<pa.length?parseIntSafe(pa[i]):0,vb=i<pb.length?parseIntSafe(pb[i]):0;
            if(va!=vb)return Integer.compare(va,vb);
        }
        return 0;
    }
    private static int parseIntSafe(String s){try{return Integer.parseInt(s.trim());}catch(NumberFormatException e){return 0;}}
    private void openObtainium(){
        try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(OBTAINIUM_LINK)));}
        catch(android.content.ActivityNotFoundException ex){
            new AlertDialog.Builder(this).setTitle("Obtainium не установлен")
                .setMessage("Установите Obtainium и добавьте источник:\nhttps://github.com/"+REPO)
                .setPositiveButton("Открыть GitHub Releases",(d,w)->openUrl("https://github.com/"+REPO+"/releases"))
                .setNegativeButton("Закрыть",null).show();
        }
    }
    private void openUrl(String url){
        try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}
        catch(android.content.ActivityNotFoundException ex){Toast.makeText(this,"Нет браузера",Toast.LENGTH_SHORT).show();}
    }
    private void checkForUpdates(Button btn){
        btn.setEnabled(false);btn.setText("Проверяем GitHub…");
        String current=currentVersionName();
        new Thread(()->{
            String error=null,latest=null,htmlUrl="https://github.com/"+REPO+"/releases",apkUrl=null,digest=null,notes="";
            boolean hasSigstore=false;
            HttpsURLConnection conn=null;
            try{
                conn=(HttpsURLConnection)new URL(LATEST_RELEASE_API).openConnection();
                conn.setRequestMethod("GET");conn.setConnectTimeout(6000);conn.setReadTimeout(8000);
                conn.setRequestProperty("Accept","application/vnd.github+json");
                conn.setRequestProperty("User-Agent","JackboxClient-Android/"+current);
                int code=conn.getResponseCode();
                if(code!=200)throw new java.io.IOException("HTTP "+code);
                StringBuilder sb=new StringBuilder();
                try(BufferedReader r=new BufferedReader(new InputStreamReader(conn.getInputStream(),StandardCharsets.UTF_8))){
                    String ln;while((ln=r.readLine())!=null&&sb.length()<131072)sb.append(ln).append('\n');
                }
                JSONObject rel=new JSONObject(sb.toString());
                if(rel.optBoolean("draft",false)||rel.optBoolean("prerelease",false))throw new java.io.IOException("Стабильный релиз не найден");
                latest=rel.optString("tag_name","").replaceFirst("^[vV]","");
                htmlUrl=rel.optString("html_url",htmlUrl);
                notes=rel.optString("body","").trim();
                JSONArray assets=rel.optJSONArray("assets");
                String expectedApk="jackbox-check-"+latest+".apk";
                if(assets!=null){
                    for(int i=0;i<assets.length();i++){
                        JSONObject a=assets.optJSONObject(i);if(a==null)continue;
                        String name=a.optString("name",""),url=a.optString("browser_download_url","");
                        if(expectedApk.equals(name)&&url.startsWith(ALLOWED_DL_PREFIX)){
                            apkUrl=url;digest=a.optString("digest","");
                        }
                        if("SHA256SUMS.txt.sigstore.json".equals(name))hasSigstore=true;
                    }
                }
            }catch(Exception ex){error=ex.getMessage()!=null?ex.getMessage():ex.getClass().getSimpleName();}
            finally{if(conn!=null)conn.disconnect();}
            final String fErr=error,fLatest=latest,fHtml=htmlUrl,fApk=apkUrl,fDigest=digest,fNotes=notes;
            final boolean fSig=hasSigstore;
            runOnUiThread(()->{
                if(isFinishing()||isDestroyed())return;
                btn.setEnabled(true);btn.setText("Проверить обновление на GitHub");
                if(!foreground)return;
                if(fErr!=null||fLatest==null||fLatest.isEmpty()){
                    new AlertDialog.Builder(this).setTitle("Проверка обновлений")
                        .setMessage("Не удалось связаться с GitHub: "+(fErr==null?"нет ответа":fErr))
                        .setPositiveButton("ОК",null).show();
                    return;
                }
                if(compareVersions(fLatest,current)<=0){
                    new AlertDialog.Builder(this).setTitle("Обновлений нет")
                        .setMessage("Установлена актуальная версия ("+current+").")
                        .setPositiveButton("ОК",null).show();
                    return;
                }
                StringBuilder msg=new StringBuilder("Доступна версия "+fLatest+" (у вас "+current+").\n");
                msg.append(fSig?"Релиз подписан (APK + Sigstore OIDC + GitHub Attestations).\n":"Релиз подписан постоянным ключом Android.\n");
                if(fDigest!=null&&!fDigest.isEmpty())msg.append("APK ").append(fDigest.length()>24?fDigest.substring(0,24)+"…":fDigest).append("\n");
                if(!fNotes.isEmpty())msg.append("\n").append(fNotes.length()>450?fNotes.substring(0,450)+"…":fNotes);
                AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle("Доступно обновление "+fLatest).setMessage(msg.toString())
                    .setPositiveButton("Обновить в Obtainium",(d,w)->openObtainium())
                    .setNegativeButton("Позже",null);
                if(fApk!=null)b.setNeutralButton("Скачать APK",(d,w)->openUrl(fApk));
                else b.setNeutralButton("Открыть релиз",(d,w)->openUrl(fHtml));
                b.show();
            });
        },"update-check").start();
    }
    private void clearGameData(){
        try{
            history.clear();rememberNick=false;rememberNickSwitch.setChecked(false);preferences.edit().remove("nickname").putBoolean("remember_nick",false).remove("nickname_profiles").apply();
            pendingNick="";pendingCode="";nickname.setText("");roomCode.setText("");refreshRecent();
            WebStorage.getInstance().deleteAllData();
            WebView cache=new WebView(this);cache.clearCache(true);cache.destroy();
            CookieManager cookies=CookieManager.getInstance();cookies.removeAllCookies(removed->{
                cookies.flush();Toast.makeText(this,"Данные встроенных контроллеров очищены",Toast.LENGTH_SHORT).show();
            });
        }catch(RuntimeException ex){Toast.makeText(this,"WebView недоступен. Полная очистка не подтверждена.",Toast.LENGTH_LONG).show();}
    }
    private void launch(Endpoint controller,Endpoint backend){
        if(joining||!ControllerPolicy.playable(controller))return;
        if(!roomCode.getText().toString().trim().isEmpty()&&RoomInput.code(roomCode.getText().toString())==null){roomCode.requestFocus();return;}
        if(backend!=null && Compatibility.status(backend.id,controller)==Compatibility.Status.UNKNOWN){
            new AlertDialog.Builder(this).setTitle("Совместимость не подтверждена")
                .setMessage(controller.host+" / "+backend.host+". Проверьте, где организатор создал комнату.")
                .setNegativeButton("Отмена",null).setPositiveButton("Открыть вручную",(d,w)->launchUnchecked(controller,backend)).show();return;
        }
        String code=RoomInput.code(roomCode.getText().toString()),nick=nickname.getText().toString().trim();
        if(code!=null&&!nick.isEmpty()&&backend==null){
            List<Endpoint> candidates=new ArrayList<>();
            for(Endpoint e:Endpoint.catalog())if(e.kind==Endpoint.Kind.BACKEND&&Compatibility.status(e.id,controller)==Compatibility.Status.DECLARED)candidates.add(e);
            String[] options=new String[candidates.size()+1];
            for(int i=0;i<candidates.size();i++)options[i]=candidates.get(i).name;
            options[candidates.size()]="Не знаю · заполнить без проверки";
            new AlertDialog.Builder(this).setTitle("На каком сервере создана комната?")
                .setItems(options,(dialog,index)->{
                    if(index==candidates.size()){launchPrepared(controller,null,code,nick,false);return;}
                    Endpoint selected=candidates.get(index);setConnection(controller,selected);launch(controller,selected);
                }).setNegativeButton("Отмена",null).show();
            return;
        }
        if(code!=null&&!nick.isEmpty()&&backend!=null&&Compatibility.status(backend.id,controller)==Compatibility.Status.DECLARED){
            joining=true;int attempt=++joinAttempt;refreshConnection();
            AlertDialog progress=new AlertDialog.Builder(this).setTitle("Вход в "+code)
                .setMessage("Проверяем комнату на "+backend.host+"…")
                .setNegativeButton("Отмена",(d,w)->{joinAttempt++;joining=false;refreshConnection();})
                .setOnCancelListener(d->{joinAttempt++;joining=false;refreshConnection();}).create();
            progress.show();
            new Thread(()->{
                RoomLookup.Result result=RoomLookup.check(backend,controller,code);
                runOnUiThread(()->{
                    if(isFinishing()||isDestroyed()||attempt!=joinAttempt){progress.dismiss();return;}
                    progress.dismiss();joining=false;refreshConnection();
                    if(!foreground)return;
                    if(result.confirmed){
                        if(!result.game.isEmpty())Toast.makeText(this,"Комната найдена · "+result.game,Toast.LENGTH_LONG).show();
                        launchPrepared(controller,backend,code,nick,true);
                    }
                    else new AlertDialog.Builder(this).setTitle("Комната не подтверждена")
                        .setMessage(result.message).setNegativeButton("Отмена",null)
                        .setPositiveButton("Открыть контроллер",(a2,b2)->launchPrepared(controller,backend,code,nick,false)).show();
                });
            },"join-room").start();
            return;
        }
        launchUnchecked(controller,backend);
    }
    private void launchUnchecked(Endpoint controller,Endpoint backend){
        launchPrepared(controller,backend,RoomInput.code(roomCode.getText().toString()),nickname.getText().toString().trim(),false);
    }
    private void launchPrepared(Endpoint controller,Endpoint backend,String code,String nick,boolean autoJoin){
        Intent intent=new Intent(this,PlayActivity.class).putExtra(PlayActivity.CONTROLLER,controller.id);
        if(backend!=null)intent.putExtra(PlayActivity.BACKEND,backend.id);
        if(code!=null)intent.putExtra(PlayActivity.ROOM_CODE,code);
        intent.putExtra(PlayActivity.AUTO_JOIN,autoJoin);
        if(!nick.isEmpty())intent.putExtra(PlayActivity.NICKNAME,nick);
        setConnection(controller,backend);saveNickname();history.record(controller,backend,code,nick);refreshRecent();
        startActivity(intent);
    }
    private final class LinkedPanel extends LinearLayout {
        LinkedPanel(Context context){super(context);setOrientation(VERTICAL);setPadding(0,0,0,dp(20));}
    }

    private void render() {
        network.setText(networkName()+" · локально");
        refreshConnection();
        start.setText(app.running?"Остановить":"Проверить серверы и контроллеры");
        start.setContentDescription(app.running?"Остановить проверку":"Проверить серверы и контроллеры");
        deep.setEnabled(!app.running);
        bar.setVisibility(app.running?View.VISIBLE:View.GONE);
        bar.setMax(Math.max(1,app.total)); bar.setProgress(app.done);
        if(app.running) progress.setText("Проверка "+app.done+" / "+app.total+" маршрутов");
        else if(app.cancelled) progress.setText("Проверка остановлена · частичные результаты");
        else if(app.completed) progress.setText("Готово · "+app.samples+" замера · "+Math.max(0,(SystemClock.elapsedRealtime()-app.testedAt)/60000)+" мин назад");
        else progress.setText("Нажмите кнопку — покажем лучший сервер и лучший контроллер");
        share.setVisibility(!app.results.isEmpty()?View.VISIBLE:View.GONE);
        if(page!=1)return;
        final int scrollY=scroll.getScrollY();
        summary.removeAllViews(); groups.removeAllViews();
        if (app.results.isEmpty()) {
            LinearLayout c=card(summary);
            c.addView(label(app.running?"Проверяем сеть…":"Проверка одним нажатием",20,text,true));
            gap(c,8);
            c.addView(label("Определим самый быстрый и стабильный игровой сервер и совместимый контроллер для вашей сети.",15,muted,false));
            return;
        }
        if(app.completed && !app.fresh()){
            LinearLayout c=card(summary);c.addView(label("Сеть изменилась · результаты устарели",18,warn,true));
            c.addView(label("Повторите проверку перед выбором сервера.",14,muted,false));
        }else if (app.completed) renderSummary();
        renderRankedGroup(Endpoint.Kind.BACKEND, "Топ игровых серверов", false);
        renderRankedGroup(Endpoint.Kind.CONTROLLER, "Топ контроллеров", true);
        Button extraBtn=button(showExtra?"Скрыть каталоги и доп. адреса ▲":"Каталоги и доп. адреса ▾",false);
        extraBtn.setOnClickListener(v->{showExtra=!showExtra;render();});
        groups.addView(extraBtn,new LinearLayout.LayoutParams(-1,dp(44)));
        gap(groups,8);
        if(showExtra){
            renderExtraGroup();
        }
        scroll.post(()->scroll.scrollTo(0,scrollY));
    }
    private void renderSummary() {
        Ranker.Choice choice=Ranker.choose(app.results);
        // Карточка 1: ЛУЧШИЙ СЕРВЕР
        LinearLayout srv=card(summary);
        srv.addView(label("ЛУЧШИЙ СЕРВЕР",12,primary,true));
        gap(srv,4);
        if (choice.backend==null) {
            srv.addView(label("Нет стабильного альтернативного сервера",19,text,true));
            gap(srv,4);
            srv.addView(label("Проверьте сеть или выберите сервер вручную из списка ниже.",13,muted,false));
        } else {
            Stats st=choice.backend.headline();
            LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout left=column();
            left.addView(label(choice.backend.endpoint.name,22,text,true));
            left.addView(label(choice.backend.endpoint.host,13,muted,false));
            row.addView(left,new LinearLayout.LayoutParams(0,-2,1));
            row.addView(label(st!=null&&st.p50>=0?st.p50+" мс":"—",22,choice.apiVerified?good:warn,true));
            srv.addView(row);
            gap(srv,6);
            srv.addView(label(choice.apiVerified?"API стабилен":"Только HTTPS",13,choice.apiVerified?good:warn,true));
            if(choice.portWarning) srv.addView(label("Проверьте поддержку порта 38203 в контроллере.",12,warn,false));
            gap(srv,10);
            Button copy=button("Скопировать для Steam",false);
            copy.setOnClickListener(v->copy("-jbg.config serverUrl="+choice.backend.endpoint.host));
            srv.addView(copy,new LinearLayout.LayoutParams(-1,dp(44)));
        }
        // Карточка 2: ЛУЧШИЙ КОНТРОЛЛЕР
        LinearLayout ctrl=card(summary);
        ctrl.addView(label("ЛУЧШИЙ КОНТРОЛЛЕР",12,primary,true));
        gap(ctrl,4);
        if (choice.controller==null) {
            ctrl.addView(label("Контроллер не подобран",19,text,true));
            gap(ctrl,4);
            ctrl.addView(label("Выберите контроллер вручную из рейтинга ниже.",13,muted,false));
        } else {
            Stats st=choice.controller.headline();
            LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout left=column();
            left.addView(label(choice.controller.endpoint.name,22,text,true));
            left.addView(label(choice.controller.endpoint.host,13,muted,false));
            row.addView(left,new LinearLayout.LayoutParams(0,-2,1));
            row.addView(label(st!=null&&st.p50>=0?st.p50+" мс":"—",22,good,true));
            ctrl.addView(row);
            gap(ctrl,6);
            if(choice.backend!=null) ctrl.addView(label(Compatibility.evidence(choice.backend.endpoint.id,choice.controller.endpoint),13,muted,false));
            gap(ctrl,10);
            LinearLayout actions=new LinearLayout(this);actions.setOrientation(LinearLayout.HORIZONTAL);
            Button select=button("Выбрать и играть",true);
            select.setOnClickListener(v->{setConnection(choice.controller.endpoint,choice.backend==null?null:choice.backend.endpoint);showPage(0);});
            actions.addView(select,new LinearLayout.LayoutParams(0,dp(44),1));
            Button browser=button("Открыть сайт",false);
            browser.setOnClickListener(v->open(choice.controller.endpoint.host));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(44),1);lp.leftMargin=dp(8);
            actions.addView(browser,lp);
            ctrl.addView(actions);
        }
    }
    private static int resultTier(Result r){
        Stats st=r.headline();
        if(r.endpoint.kind==Endpoint.Kind.BACKEND){
            if(r.apiStable())return 0;
            if(st!=null&&st.stable())return 1;
            return st!=null&&st.good>0?2:3;
        }
        if(st!=null&&st.stable())return 0;
        return st!=null&&st.good>0?1:2;
    }
    private static double resultScore(Result r){
        if(r.apiStable())return r.bestApi().score();
        Stats st=r.headline();
        return st==null?Double.POSITIVE_INFINITY:st.score();
    }
    private void renderRankedGroup(Endpoint.Kind kind, String heading, boolean playableOnly) {
        List<Result> list=new ArrayList<>();
        for(Result r:app.results){
            if(r.endpoint.kind!=kind)continue;
            if(playableOnly && !ControllerPolicy.playable(r.endpoint))continue;
            list.add(r);
        }
        if(list.isEmpty())return;
        Collections.sort(list,(a,b)->{
            int t=Integer.compare(resultTier(a),resultTier(b));
            if(t!=0)return t;
            return Double.compare(resultScore(a),resultScore(b));
        });
        groups.addView(label(heading,18,text,true));
        gap(groups,7);
        for(int i=0;i<list.size();i++) renderResult(list.get(i),i+1);
        gap(groups,6);
    }
    private void renderExtraGroup(){
        List<Result> extra=new ArrayList<>();
        for(Result r:app.results){
            if(r.endpoint.kind==Endpoint.Kind.CATALOG || (r.endpoint.kind==Endpoint.Kind.CONTROLLER && !ControllerPolicy.playable(r.endpoint))) extra.add(r);
        }
        for(Result r:extra) renderResult(r,0);
    }
    private void renderResult(Result r, int rank) {
        LinearLayout c=card(groups);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL); head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout left=column();
        String prefix=rank>0?"#"+rank+" ":"";
        left.addView(label(prefix+r.endpoint.name,17,text,true));
        left.addView(label(r.endpoint.host,12,muted,false));
        head.addView(left,new LinearLayout.LayoutParams(0,-2,1));
        Stats stats=r.headline();
        TextView latency=label(stats!=null && stats.p50>=0 ? stats.p50+" мс" : "—",20,text,true);
        latency.setGravity(Gravity.END);
        head.addView(latency);
        c.addView(head);
        gap(c,6);
        boolean stable=stats!=null && stats.stable();
        boolean api=r.apiStable();
        String status=stats==null?"Проверяется":stats.good==0?"Нет ответа":stable?"Стабильно":"Нестабильно";
        if(r.endpoint.kind==Endpoint.Kind.BACKEND && stable) status=api?"API стабилен":"Только HTTPS";
        if(stats!=null) status+=" · "+stats.good+"/"+stats.requested;
        c.addView(label(status,14,stats==null?muted:stable?(r.endpoint.kind==Endpoint.Kind.BACKEND && !api?warn:good):stats.good>0?warn:bad,true));
        TextView details=label(expanded.contains(r.endpoint.id)?"Скрыть детали  ▲":"Детали проверки  ▾",13,primary,true);
        details.setPadding(0,dp(10),0,dp(4)); c.addView(details);
        c.setClickable(true); c.setFocusable(true);
        c.setOnClickListener(v->{if(!expanded.add(r.endpoint.id)) expanded.remove(r.endpoint.id); render();});
        if(expanded.contains(r.endpoint.id)) {
            for(Endpoint.Probe p:r.endpoint.probes) {
                Stats s=r.get(p);
                if(s==null) continue;
                View divider=new View(this); divider.setBackgroundColor(line);
                c.addView(divider,new LinearLayout.LayoutParams(-1,dp(1)));
                gap(c,7);
                c.addView(label(probeName(p)+" · "+s.good+"/"+s.requested,14,text,true));
                if(s.good>0) c.addView(label("p50 "+s.p50+" · p95 "+s.p95+" · max "+s.max+" мс",13,muted,false));
                c.addView(label(s.statuses(),12,muted,false));
                gap(c,7);
            }
        }
    }

    private static String probeName(Endpoint.Probe p) {
        return p==Endpoint.Probe.ROOT?"HTTPS":p==Endpoint.Probe.ECAST?"API Ecast":"API Blobcast";
    }
    private String report() {
        StringBuilder b=new StringBuilder("Jackbox Client — результаты\n");
        Ranker.Choice choice=Ranker.choose(app.results);
        if (app.fresh() && choice.backend!=null) b.append("Рекомендация: ").append(choice.backend.endpoint.host)
                .append(choice.controller==null?"":" + "+choice.controller.endpoint.host)
                .append(choice.apiVerified?" (API отвечает)":" (только HTTPS)").append("\n");
        for(Result r:app.results) {
            b.append("\n").append(r.endpoint.host).append("\n");
            for(Endpoint.Probe p:r.endpoint.probes) {
                Stats s=r.get(p); if(s==null)continue;
                b.append(probeName(p)).append(' ').append(s.good).append('/').append(s.requested)
                        .append(" p50=").append(s.p50<0?"—":s.p50).append(" p95=").append(s.p95<0?"—":s.p95).append(" ms ")
                        .append(s.statuses()).append("\n");
            }
        }
        return b.append("\nСетевые пробы, не тест реальной комнаты.").toString();
    }
    private String networkName() {
        ConnectivityManager manager=(ConnectivityManager)getSystemService(Context.CONNECTIVITY_SERVICE);
        if(manager==null)return "Сеть";
        Network active=manager.getActiveNetwork();
        NetworkCapabilities cap=active==null?null:manager.getNetworkCapabilities(active);
        if(cap==null)return "Нет активной сети";
        if(cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN))return "VPN";
        if(cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))return "Wi-Fi";
        if(cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))return "Мобильная сеть";
        return "Сеть";
    }
    private void copy(String value) {
        ClipboardManager manager=(ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
        if(manager!=null) manager.setPrimaryClip(ClipData.newPlainText("Jackbox server",value));
        if(Build.VERSION.SDK_INT<33) Toast.makeText(this,"Скопировано",Toast.LENGTH_SHORT).show();
    }
    private void open(String host) {
        try { startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://"+host+"/"))); }
        catch(android.content.ActivityNotFoundException ex){ Toast.makeText(this,"Нет браузера",Toast.LENGTH_SHORT).show(); }
    }
    private int color(int res) { return getColor(res); }
    private int dp(float v) { return Math.round(v*getResources().getDisplayMetrics().density); }
    private LinearLayout column(){ LinearLayout l=new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private TextView label(String value,int sp,int tint,boolean bold){
        TextView v=new TextView(this);v.setText(value);v.setTextSize(sp);v.setTextColor(tint);
        v.setTypeface(Typeface.create("sans-serif",bold?Typeface.BOLD:Typeface.NORMAL));
        return v;
    }
    private GradientDrawable shape(int tint,int radius,boolean border){
        GradientDrawable d=new GradientDrawable();d.setColor(tint);d.setCornerRadius(dp(radius));if(border)d.setStroke(dp(1),line);return d;
    }
    private Button button(String value,boolean filled){
        Button b=new Button(this);b.setText(value);b.setTextSize(15);b.setAllCaps(false);
        b.setTextColor(filled?onPrimary:primary);b.setMinHeight(dp(44));b.setPadding(dp(9),dp(7),dp(9),dp(7));
        GradientDrawable base=shape(filled?primary:surface,14,!filled);
        b.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(filled?0x33000000:0x2200A980),base,null));
        return b;
    }
    private void gap(LinearLayout parent,int height){View v=new View(this);parent.addView(v,new LinearLayout.LayoutParams(1,dp(height)));}
    private LinearLayout card(LinearLayout parent){
        LinearLayout l=column();l.setBackground(shape(surface,18,true));l.setPadding(dp(15),dp(14),dp(15),dp(14));
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(10);parent.addView(l,p);return l;
    }
}
