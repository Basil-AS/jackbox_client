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
        Result backend = null, wi = null, controller = null;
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
        for (Result r : results) {
            if (r.endpoint.kind != Endpoint.Kind.CONTROLLER || !r.endpoint.recommended ||
                r.root() == null || !r.root().stable()) continue;
            // WI and RU are documented with RuJackbox. Keep other pairings unclaimed.
            if (backend != null && backend.endpoint.id.equals("rujackbox") &&
                !r.endpoint.id.equals("wi") && !r.endpoint.id.equals("ru")) continue;
            if (r.endpoint.id.equals("wi")) wi = r;
            if (controller == null || r.root().score() < controller.root().score()) controller = r;
        }
        if (wi != null && controller != null && wi.root().score() <= controller.root().score()+150) controller = wi;
        return new Choice(backend, controller);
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
