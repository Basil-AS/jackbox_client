package org.jackboxcheck.availability;

import android.app.Application;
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

    void attach(Runnable callback) { observer=callback; callback.run(); }
    void detach(Runnable callback) { if (observer==callback) observer=null; }

    void start(boolean thorough) {
        if (running) return;
        final long id=++generation;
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
                scanner=null; changed();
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
