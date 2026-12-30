package org.jackboxcheck.availability.core;

import java.util.List;

public final class Ranker {
    public static final class Choice {
        public final Result backend, controller;
        public final boolean apiVerified, portWarning;
        Choice(Result backend, Result controller) {
            this.backend = backend; this.controller = controller;
            apiVerified = backend != null && backend.apiStable();
            portWarning = backend != null && backend.endpoint.id.equals("klucva-port");
        }
    }
    public static Choice choose(List<Result> results) {
        Result backend = null, controller;
        for (Result r : results) {
            if (r.endpoint.kind != Endpoint.Kind.BACKEND || !r.endpoint.recommended || !eligible(r)) continue;
            if (backend == null || compareBackend(r, backend) < 0) backend = r;
        }
        if (backend != null && !backend.endpoint.id.equals("klucva")) {
            for (Result r : results) {
                if (!r.endpoint.id.equals("klucva") || !eligible(r)) continue;
                if (r.apiStable() == backend.apiStable() && score(r) <= score(backend)*1.25 + 40) backend = r;
            }
        }
        controller = controllerFor(results, backend==null?null:backend.endpoint.id, false, null, null);
        return new Choice(backend, controller);
    }
    /** Official pair status: prefers Ecast, falls back to Blobcast, paired only with jackbox.tv. */
    public static Choice officialChoice(List<Result> results) {
        Result ecast = null, blobcast = null;
        for (Result r : results) {
            if (!eligible(r)) continue;
            if ("official-ecast".equals(r.endpoint.id)) ecast = r;
            else if ("official-blobcast".equals(r.endpoint.id)) blobcast = r;
        }
        Result backend = ecast != null ? ecast : blobcast;
        if (backend == null) return new Choice(null, null);
        Result controller = controllerFor(results, backend.endpoint.id, true, null, null);
        if (controller == null) return new Choice(null, null);
        return new Choice(backend, controller);
    }
    /** Restrict to the room's chosen backend. Never change that backend here. */
    public static Result controllerFor(List<Result> results, String backendId, boolean official,
                                       String preferredId, String excludedId) {
        Result best=null, wi=null;
        for (Result r:results) {
            if (!Compatibility.recommended(backendId,r.endpoint,official) ||
                    r.endpoint.id.equals(excludedId) || r.root()==null || !r.root().stable()) continue;
            if (r.endpoint.id.equals(preferredId)) return r;
            if (r.endpoint.id.equals("wi")) wi=r;
            if (best==null || r.root().score()<best.root().score()) best=r;
        }
        if (wi!=null && best!=null && wi.root().score()<=best.root().score()+150) return wi;
        return best;
    }
    private static boolean eligible(Result r) { return r.apiStable() || (r.root() != null && r.root().stable()); }
    private static double score(Result r) { return r.apiStable() ? r.bestApi().score() : r.root().score(); }
    private static int compareBackend(Result a, Result b) {
        if (a.apiStable() != b.apiStable()) return a.apiStable() ? -1 : 1;
        boolean ap = a.endpoint.id.equals("klucva-port"), bp = b.endpoint.id.equals("klucva-port");
        if (ap != bp) return ap ? 1 : -1;
        return Double.compare(score(a), score(b));
    }
}
