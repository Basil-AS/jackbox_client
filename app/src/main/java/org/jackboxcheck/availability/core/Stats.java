package org.jackboxcheck.availability.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class Stats {
    public final int requested, good;
    public final long p50, p95, max, totalP50;
    public final List<Sample> samples;
    public final Endpoint.Probe probe;

    public Stats(Endpoint.Probe probe, List<Sample> samples, int requested) {
        if (requested < 1 || samples.size() > requested) throw new IllegalArgumentException("Invalid count");
        this.probe = probe; this.requested = requested;
        this.samples = Collections.unmodifiableList(new ArrayList<>(samples));
        List<Long> times = new ArrayList<>(), totals = new ArrayList<>();
        for (Sample sample : samples) {
            if (sample.accepted(probe)) { times.add(sample.headersMs); totals.add(sample.totalMs); }
        }
        Collections.sort(times); Collections.sort(totals);
        good = times.size();
        p50 = median(times);
        totalP50 = median(totals);
        p95 = times.isEmpty() ? -1 : times.get((int) Math.ceil(.95 * times.size()) - 1);
        max = times.isEmpty() ? -1 : times.get(times.size() - 1);
    }
    private static long median(List<Long> sorted) {
        int n = sorted.size();
        if (n == 0) return -1;
        if (n % 2 == 1) return sorted.get(n / 2);
        long a = sorted.get(n / 2 - 1), b = sorted.get(n / 2);
        return a + (b - a) / 2;
    }
    public boolean stable() { return good == requested; }
    public double rate() { return good / (double) requested; }
    public int successPercent() { return (int)Math.round(100 * rate()); }
    public double score() {
        return good == 0 ? Double.POSITIVE_INFINITY :
                p50 + .5 * Math.max(0, p95 - p50) + 1000 * (1 - rate());
    }
    public String statuses() {
        StringBuilder builder = new StringBuilder();
        for (Sample sample : samples) {
            if (builder.length() > 0) builder.append(" / ");
            if (sample.failure != Sample.Failure.NONE) builder.append(sample.failure);
            else builder.append(sample.status).append(sample.json ? " JSON" : "");
        }
        if (samples.size() < requested) {
            if (builder.length() > 0) builder.append(" / ");
            builder.append("TIMEOUT×").append(requested - samples.size());
        }
        return builder.toString();
    }
}
