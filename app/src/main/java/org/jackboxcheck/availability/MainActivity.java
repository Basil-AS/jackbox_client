package org.jackboxcheck.availability;

import android.app.Activity;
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
import org.jackboxcheck.availability.core.*;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public final class MainActivity extends Activity {
    private CheckerApplication app;
    private LinearLayout root, content, summary, groups;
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
            root.setPadding(dp(18)+left,dp(12)+top,dp(18)+right,bottom);
            return insets;
        });
        root.requestApplyInsets();
        TextView heading=label("Jackbox Check",29,text,true);
        root.addView(heading);
        network=label("",13,muted,false);
        root.addView(network);
        gap(root,14);
        start=button("Проверить всё",true);
        start.setId(View.generateViewId());
        start.setContentDescription("Проверить все контроллеры и серверы");
        start.setOnClickListener(v->{ if(app.running) app.stop(); else { expanded.clear(); app.start(deep.isChecked()); }});
        root.addView(start,new LinearLayout.LayoutParams(-1,dp(54)));
        deep=new CheckBox(this);
        deep.setText("Расширенный тест · 5 замеров");
        deep.setTextColor(muted); deep.setTextSize(14);
        deep.setButtonTintList(ColorStateList.valueOf(primary));
        root.addView(deep);
        bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        bar.setProgressTintList(ColorStateList.valueOf(primary)); bar.setProgressBackgroundTintList(ColorStateList.valueOf(line));
        root.addView(bar,new LinearLayout.LayoutParams(-1,dp(5)));
        progress=label("",13,muted,false);
        root.addView(progress);
        gap(root,10);
        scroll=new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.setClipToPadding(false);
        content=column(); content.setPadding(0,0,0,dp(20));
        scroll.addView(content,new ScrollView.LayoutParams(-1,-2));
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        summary=column(); content.addView(summary);
        groups=column(); content.addView(groups);
        share=button("Поделиться результатом",false);
        share.setOnClickListener(v->{
            Intent i=new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,report());
            startActivity(Intent.createChooser(i,"Результаты проверки"));
        });
        root.addView(share,new LinearLayout.LayoutParams(-1,dp(46)));
        gap(root,5);
    }
    @Override protected void onStart() { super.onStart(); app.attach(observer); }
    @Override protected void onStop() { app.detach(observer); super.onStop(); }

    private void render() {
        network.setText(networkName()+" · без отправки отчётов");
        start.setText(app.running?"Остановить":"Проверить всё");
        start.setContentDescription(app.running?"Остановить проверку":"Проверить все контроллеры и серверы");
        deep.setEnabled(!app.running);
        bar.setVisibility(app.running?View.VISIBLE:View.GONE);
        bar.setMax(Math.max(1,app.total)); bar.setProgress(app.done);
        if(app.running) progress.setText("Проверка "+app.done+" / "+app.total+" маршрутов");
        else if(app.cancelled) progress.setText("Проверка остановлена · частичные результаты");
        else if(app.completed) progress.setText("Готово · "+app.samples+" замера на маршрут");
        else progress.setText("3 замера: доступность, задержка и стабильность");
        share.setVisibility(!app.results.isEmpty()?View.VISIBLE:View.GONE);
        final int scrollY=scroll.getScrollY();
        summary.removeAllViews(); groups.removeAllViews();
        if (app.results.isEmpty()) {
            LinearLayout c=card(summary);
            c.addView(label(app.running?"Проверяем сеть…":"Проверка одним нажатием",20,text,true));
            gap(c,8);
            c.addView(label("Контроллеры, игровые API и каталоги переводов. Официальные и альтернативные адреса проверяются независимо.",15,muted,false));
            if(!app.running) {
                gap(c,8);
                c.addView(label("HTTPS и API показывают сетевую доступность, не гарантируют создание комнаты или игровой WebSocket.",13,muted,false));
            }
            return;
        }
        if (app.completed) renderSummary();
        for (Endpoint.Kind kind : Endpoint.Kind.values()) renderGroup(kind);
        scroll.post(()->scroll.scrollTo(0,scrollY));
    }
    private void renderSummary() {
        Ranker.Choice choice=Ranker.choose(app.results);
        LinearLayout c=card(summary);
        c.addView(label("Рекомендация",14,muted,true));
        gap(c,6);
        if (choice.backend==null) {
            c.addView(label("Нет стабильного альтернативного сервера",20,text,true));
            gap(c,6);
            c.addView(label("Проверьте сеть или повторите расширенный тест. Официальные адреса показаны отдельно.",14,muted,false));
        } else {
            c.addView(label(choice.backend.endpoint.name,24,text,true));
            c.addView(label(choice.backend.endpoint.host,14,muted,false));
            if(choice.controller!=null) {
                gap(c,5);
                c.addView(label("Контроллер · "+choice.controller.endpoint.host,15,text,true));
            }
            gap(c,8);
            c.addView(label(choice.apiVerified?"API ответил стабильно · комната не проверена":"Только HTTPS · игровая работоспособность не подтверждена",
                    14,choice.apiVerified?good:warn,true));
            if(choice.portWarning) c.addView(label("Проверьте, поддерживает ли контроллер порт 38203.",13,warn,false));
            LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL); gap(c,12);
            Button copy=button("Копировать сервер",false);
            copy.setOnClickListener(v->copy("-jbg.config serverUrl="+choice.backend.endpoint.host));
            row.addView(copy,new LinearLayout.LayoutParams(0,dp(46),1));
            if(choice.controller!=null) {
                Button open=button("Контроллер",false);
                open.setOnClickListener(v->open(choice.controller.endpoint.host));
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(46),1); lp.leftMargin=dp(8); row.addView(open,lp);
            }
            c.addView(row);
        }
        gap(c,7);
        c.addView(label("Рейтинг учитывает успешные запросы и задержку. Это не измерение игровых лагов, загрузки сервера или совместимости комнаты.",12,muted,false));
    }
    private void renderGroup(Endpoint.Kind kind) {
        boolean exists=false;
        for(Result r:app.results) if(r.endpoint.kind==kind) {exists=true;break;}
        if(!exists)return;
        TextView title=label(kind==Endpoint.Kind.CONTROLLER?"Контроллеры":kind==Endpoint.Kind.BACKEND?"Игровые серверы":"Каталоги переводов",18,text,true);
        groups.addView(title);
        gap(groups,7);
        for(Result r:app.results) if(r.endpoint.kind==kind) renderResult(r);
        gap(groups,6);
    }
    private void renderResult(Result r) {
        LinearLayout c=card(groups);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL); head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout left=column();
        left.addView(label(r.endpoint.name,17,text,true));
        left.addView(label(r.endpoint.host,12,muted,false));
        head.addView(left,new LinearLayout.LayoutParams(0,-2,1));
        Stats stats=r.headline();
        TextView latency=label(stats!=null && stats.p50>=0 ? stats.p50+" мс" : "—",22,text,true);
        latency.setGravity(Gravity.END);
        head.addView(latency);
        c.addView(head);
        gap(c,6);
        boolean stable=stats!=null && stats.stable();
        boolean api=r.apiStable();
        String status=stats==null?"Проверяется":stats.good==0?"Нет ответа":stable?"Стабильно":"Нестабильно";
        if(r.endpoint.kind==Endpoint.Kind.BACKEND && stable) status=api?"API отвечает":"Только HTTPS";
        if(stats!=null) status+=" · "+stats.good+"/"+stats.requested+" · "+(stats.p95<0?"—":("p95 "+stats.p95+" мс"));
        c.addView(label(status,14,stats==null?muted:stable?(r.endpoint.kind==Endpoint.Kind.BACKEND && !api?warn:good):stats.good>0?warn:bad,true));
        TextView details=label(expanded.contains(r.endpoint.id)?"Скрыть детали  ▲":"Детали проверки  ▾",13,primary,true);
        details.setPadding(0,dp(11),0,dp(5)); c.addView(details);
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
        StringBuilder b=new StringBuilder("Jackbox Check — результаты\n");
        Ranker.Choice choice=Ranker.choose(app.results);
        if (app.completed && choice.backend!=null) b.append("Рекомендация: ").append(choice.backend.endpoint.host)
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
