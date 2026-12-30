package org.jackboxcheck.availability.core;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Only explicitly supported controllers may be opened in the privileged game WebView. */
public final class ControllerPolicy {
    private ControllerPolicy() {}
    public static boolean playable(Endpoint e) {
        if(e==null || e.kind!=Endpoint.Kind.CONTROLLER)return false;
        switch(e.id){
            case "wi":return "jackbox.fun".equals(e.host);
            case "ru":return "jackbox.ru".equals(e.host);
            case "thebox":return "jackbox.su".equals(e.host);
            case "trgu":return "jack.trgu.ru".equals(e.host);
            case "official-controller":return "jackbox.tv".equals(e.host);
            default:return false;
        }
    }
    public static Endpoint byId(String id) {
        for (Endpoint e : Endpoint.catalog()) if (playable(e) && e.id.equals(id)) return e;
        return null;
    }
    public static List<Endpoint> controllers(boolean official) {
        List<Endpoint> list = new ArrayList<>();
        for (Endpoint e : Endpoint.catalog()) if (playable(e) && e.id.equals("official-controller") == official) list.add(e);
        return Collections.unmodifiableList(list);
    }
    public static boolean official(Endpoint e) { return e != null && "official-controller".equals(e.id); }
    public static String home(Endpoint e) {
        if (!playable(e)) throw new IllegalArgumentException("Untrusted controller");
        return e.url(Endpoint.Probe.ROOT);
    }
    private static URI secureUri(String value) {
        if (value == null || value.length() > 8192) return null;
        try {
            URI uri = new URI(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.isOpaque() ||
                    uri.getHost() == null || uri.getRawUserInfo() != null ||
                    (uri.getPort() != -1 && uri.getPort() != 443)) return null;
            return uri;
        } catch (URISyntaxException ex) { return null; }
    }
    public static boolean trusted(Endpoint controller, String url) {
        URI uri = secureUri(url);
        return playable(controller) && uri != null && controller.host.equalsIgnoreCase(uri.getHost());
    }
    public static boolean trustedOrigin(Endpoint controller, String origin) {
        URI uri = secureUri(origin);
        return uri != null && trusted(controller, origin) && uri.getRawQuery() == null &&
                uri.getRawFragment() == null && (uri.getPath().isEmpty() || "/".equals(uri.getPath()));
    }
    public static boolean safeExternal(String url) { return secureUri(url) != null; }
    public static String safeHost(String url) {
        URI uri = secureUri(url);
        return uri == null ? "" : uri.getHost();
    }
}
