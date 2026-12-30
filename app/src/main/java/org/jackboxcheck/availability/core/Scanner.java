package org.jackboxcheck.availability.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class Scanner {
    public interface Transport {
        Sample probe(Endpoint endpoint, Endpoint.Probe probe, int timeoutMs);
        default void cancel() {}
    }
    public interface Progress { void update(List<Result> results, int completed, int total); }
    private final Transport transport;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    public Scanner(Transport transport) { this.transport = transport; }

    private static final class TaskResult {
        final Endpoint endpoint; final Endpoint.Probe probe; final Stats stats;
        TaskResult(Endpoint e, Endpoint.Probe p, Stats s) { endpoint=e; probe=p; stats=s; }
    }
    public void cancel() { cancelled.set(true); transport.cancel(); }
    public boolean isCancelled() { return cancelled.get(); }
    public List<Result> scan(List<Endpoint> endpoints, int count, int timeoutMs, long budgetMs, Progress progress) {
        ExecutorService workers = Executors.newFixedThreadPool(10);
        CompletionService<TaskResult> completion = new ExecutorCompletionService<>(workers);
        List<Future<TaskResult>> futures = new ArrayList<>();
        Map<String, Map<Endpoint.Probe,Stats>> data = new java.util.HashMap<>();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(budgetMs);
        for (Endpoint e : endpoints) {
            data.put(e.id, new EnumMap<>(Endpoint.Probe.class));
            for (Endpoint.Probe p : e.probes) {
                futures.add(completion.submit(() -> {
                    List<Sample> samples = new ArrayList<>();
                    for (int i=0; i<count && !cancelled.get() && !Thread.currentThread().isInterrupted(); i++) {
                        long remain = TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());
                        if (remain <= 0) break;
                        try { samples.add(transport.probe(e,p,(int)Math.min(timeoutMs,remain))); }
                        catch (RuntimeException ex) { samples.add(Sample.failed(Sample.Failure.IO)); }
                    }
                    return new TaskResult(e,p,new Stats(p,samples,count));
                }));
            }
        }
        int done = 0, total = futures.size();
        try {
            while (done < total && !cancelled.get()) {
                long remaining = deadline-System.nanoTime();
                if (remaining <= 0) break;
                Future<TaskResult> next = completion.poll(Math.min(remaining,TimeUnit.MILLISECONDS.toNanos(200)),TimeUnit.NANOSECONDS);
                if (next == null) continue;
                TaskResult result = next.get();
                data.get(result.endpoint.id).put(result.probe,result.stats);
                done++;
                progress.update(snapshot(endpoints,data),done,total);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt(); cancel();
        } catch (ExecutionException ex) {
            // Unfinished probes remain indeterminate rather than successful.
        } finally {
            if (done < total) {
                transport.cancel();
                for (Future<?> f : futures) f.cancel(true);
            }
            workers.shutdownNow();
        }
        if (!cancelled.get()) {
            for (Endpoint e : endpoints) for (Endpoint.Probe p : e.probes) {
                Map<Endpoint.Probe, Stats> map = data.get(e.id);
                if (!map.containsKey(p)) map.put(p,new Stats(p,Collections.emptyList(),count));
            }
        }
        return snapshot(endpoints,data);
    }
    private static List<Result> snapshot(List<Endpoint> endpoints, Map<String,Map<Endpoint.Probe,Stats>> data) {
        List<Result> results = new ArrayList<>();
        for (Endpoint e : endpoints) if (!data.get(e.id).isEmpty()) results.add(new Result(e,data.get(e.id)));
        return Collections.unmodifiableList(results);
    }
}
