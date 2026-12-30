package org.jackboxcheck.availability;

import org.jackboxcheck.availability.core.Endpoint;
import org.jackboxcheck.availability.core.Sample;
import org.jackboxcheck.availability.core.Scanner;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;

final class HttpTransport implements Scanner.Transport {
    private static final int BODY_LIMIT = 65536;
    private static final int MAX_REDIRECTS = 3;
    private final Set<HttpsURLConnection> active = ConcurrentHashMap.newKeySet();
    private volatile boolean cancelled;

    @Override public Sample probe(Endpoint endpoint, Endpoint.Probe probe, int timeoutMs) {
        final long start = System.nanoTime();
        URI uri = URI.create(endpoint.url(probe));
        final boolean follow = endpoint.kind != Endpoint.Kind.BACKEND;
        for (int redirect=0; redirect<=MAX_REDIRECTS; redirect++) {
            HttpsURLConnection connection = null;
            try {
                if (cancelled || Thread.currentThread().isInterrupted()) return Sample.failed(Sample.Failure.CANCELLED);
                long remaining = timeoutMs - elapsed(start);
                if (remaining <= 0) return Sample.failed(Sample.Failure.TIMEOUT);
                if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null)
                    return Sample.failed(Sample.Failure.REDIRECT);
                connection = (HttpsURLConnection) new URL(uri.toString()).openConnection();
                active.add(connection);
                if (cancelled) return Sample.failed(Sample.Failure.CANCELLED);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestMethod("GET");
                connection.setConnectTimeout((int)Math.max(1,remaining));
                connection.setReadTimeout((int)Math.max(1,remaining));
                connection.setUseCaches(false);
                connection.setRequestProperty("User-Agent","JackboxCheck/0.1 (personal connectivity check)");
                connection.setRequestProperty("Connection","close");
                connection.setRequestProperty("Accept",probe==Endpoint.Probe.ROOT?"text/html,application/json,*/*":"application/json");
                int code = connection.getResponseCode();
                long headers = elapsed(start);
                if (headers > timeoutMs) return Sample.failed(Sample.Failure.TIMEOUT);
                if (follow && (code==301 || code==302 || code==303 || code==307 || code==308)) {
                    String location=connection.getHeaderField("Location");
                    if (location==null || redirect==MAX_REDIRECTS) return Sample.failed(Sample.Failure.REDIRECT);
                    uri=uri.resolve(location);
                    continue;
                }
                boolean json = false;
                if (probe != Endpoint.Probe.ROOT) {
                    long budget = timeoutMs-elapsed(start);
                    if (budget<=0) return Sample.failed(Sample.Failure.TIMEOUT);
                    connection.setReadTimeout((int)Math.max(1,budget));
                    InputStream stream=code>=400?connection.getErrorStream():connection.getInputStream();
                    if (stream!=null) {
                        try (InputStream input=stream; ByteArrayOutputStream out=new ByteArrayOutputStream()) {
                            byte[] buffer=new byte[4096]; int read;
                            while (out.size()<BODY_LIMIT && elapsed(start)<timeoutMs &&
                                    (read=input.read(buffer,0,Math.min(buffer.length,BODY_LIMIT-out.size())))!=-1)
                                out.write(buffer,0,read);
                            if (elapsed(start)>timeoutMs) return Sample.failed(Sample.Failure.TIMEOUT);
                            String body=new String(out.toByteArray(),StandardCharsets.UTF_8).trim();
                            if (body.startsWith("{")) {
                                try { new JSONObject(body); json=true; }
                                catch (org.json.JSONException ignored) { /* not JSON */ }
                            }
                        }
                    }
                }
                return new Sample(code,headers,elapsed(start),json,Sample.Failure.NONE);
            } catch (UnknownHostException ex) { return Sample.failed(Sample.Failure.DNS); }
            catch (SSLException ex) { return Sample.failed(Sample.Failure.TLS); }
            catch (SocketTimeoutException ex) { return Sample.failed(Sample.Failure.TIMEOUT); }
            catch (IOException | IllegalArgumentException ex) {
                return Sample.failed(cancelled?Sample.Failure.CANCELLED:Sample.Failure.IO);
            } finally {
                if (connection!=null) { active.remove(connection); connection.disconnect(); }
            }
        }
        return Sample.failed(Sample.Failure.REDIRECT);
    }
    private static long elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
    }
    @Override public void cancel() {
        cancelled=true;
        for (HttpsURLConnection connection: active) connection.disconnect();
    }
}
