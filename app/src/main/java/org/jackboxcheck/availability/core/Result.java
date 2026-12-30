package org.jackboxcheck.availability.core;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

public final class Result {
    public final Endpoint endpoint;
    public final Map<Endpoint.Probe, Stats> stats;
    public Result(Endpoint endpoint, Map<Endpoint.Probe, Stats> stats) {
        this.endpoint = endpoint;
        EnumMap<Endpoint.Probe, Stats> copy = new EnumMap<>(Endpoint.Probe.class);
        copy.putAll(stats);
        this.stats = Collections.unmodifiableMap(copy);
    }
    public Stats get(Endpoint.Probe probe) { return stats.get(probe); }
    public Stats root() { return get(Endpoint.Probe.ROOT); }
    public Stats bestApi() {
        Stats modern = get(Endpoint.Probe.ECAST), legacy = get(Endpoint.Probe.BLOBCAST);
        // Prefer a stable modern probe, then stable legacy; a failed probe is never evidence.
        if (modern != null && modern.stable()) return modern;
        if (legacy != null && legacy.stable()) return legacy;
        if (modern == null) return legacy;
        if (legacy == null) return modern;
        return modern.score() <= legacy.score() ? modern : legacy;
    }
    public boolean apiStable() {
        Stats api = bestApi(); return api != null && api.stable();
    }
    public boolean reachable() {
        for (Stats s : stats.values()) if (s.good > 0) return true;
        return false;
    }
    public Stats headline() {
        Stats api = bestApi();
        if (endpoint.kind == Endpoint.Kind.BACKEND && api != null && api.good > 0) return api;
        return root();
    }
}
