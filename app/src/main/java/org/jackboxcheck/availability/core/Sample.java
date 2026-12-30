package org.jackboxcheck.availability.core;

public final class Sample {
    public enum Failure { NONE, DNS, TLS, TIMEOUT, IO, HTTP, CANCELLED, REDIRECT }
    public final int status;
    public final long headersMs, totalMs;
    public final boolean json;
    public final Failure failure;

    public Sample(int status, long headersMs, long totalMs, boolean json, Failure failure) {
        this.status = status; this.headersMs = headersMs; this.totalMs = totalMs;
        this.json = json; this.failure = failure;
    }
    public static Sample failed(Failure failure) { return new Sample(0, -1, -1, false, failure); }

    public boolean accepted(Endpoint.Probe probe) {
        if (failure != Failure.NONE || headersMs < 0) return false;
        if (probe == Endpoint.Probe.ROOT) return status >= 200 && status < 300;
        return json && (status == 200 || status == 400 || status == 404 || status == 422);
    }
}
