package org.jackboxcheck.availability;

import android.app.Application;
import android.net.ConnectivityManager;
import android.net.Network;
import android.content.Context;
import android.os.SystemClock;
import java.util.Objects;
import android.os.Handler;
import android.os.Looper;
import org.jackboxcheck.availability.core.Endpoint;
import org.jackboxcheck.availability.core.Result;
import org.jackboxcheck.availability.core.Scanner;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class CheckerApplication extends Application {
    final Handler main = new Handler(Looper.getMainLooper());
    final ExecutorService coordinator = Executors.newSingleThreadExecutor();
    Scanner scanner;
    long generation;
    boolean running, completed, cancelled;
    int done, total, samples;
    List<Result> results = Collections.emptyList();
    Runnable observer;
    private Network testNetwork;
    private boolean networkChanged;
    long testedAt;

    private Network activeNetwork(){
        ConnectivityManager manager=(ConnectivityManager)getSystemService(Context.CONNECTIVITY_SERVICE);
        return manager==null?null:manager.getActiveNetwork();
    }
    void networkObserved(){
        if((running || completed || cancelled) && !Objects.equals(testNetwork,activeNetwork()))networkChanged=true;
    }
    boolean fresh(){networkObserved();return completed && !networkChanged;}

    void attach(Runnable callback) { observer=callback; callback.run(); }
    void detach(Runnable callback) { if (observer==callback) observer=null; }

    void start(boolean thorough) {
        if (running) return;
        final long id=++generation;
        testNetwork=activeNetwork();networkChanged=false;testedAt=0;
        samples=thorough?5:3;
        final int count=samples;
        done=0; total=0; results=Collections.emptyList();
        running=true; completed=false; cancelled=false;
        Scanner local=new Scanner(new HttpTransport());
        scanner=local;
        List<Endpoint> endpoints=Endpoint.catalog();
        for (Endpoint endpoint:endpoints) total+=endpoint.probes.size();
        changed();
        coordinator.execute(() -> {
            List<Result> finalResults=local.scan(endpoints,count,thorough?3500:2500,
                    thorough?60000:30000,(partial,finished,all)-> main.post(()-> {
                        if (id!=generation) return;
                        results=partial; done=finished; total=all; changed();
                    }));
            main.post(()-> {
                if (id!=generation) return;
                results=finalResults; running=false; completed=true; cancelled=local.isCancelled();
                testedAt=SystemClock.elapsedRealtime();networkObserved();scanner=null; changed();
            });
        });
    }
    void stop() {
        if (!running) return;
        ++generation;
        Scanner previous=scanner;
        if (previous!=null) new Thread(previous::cancel, "cancel-check").start();
        scanner=null; running=false; completed=false; cancelled=true; changed();
    }
    private void changed() { if (observer!=null) observer.run(); }
}
