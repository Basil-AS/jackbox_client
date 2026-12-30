package org.jackboxcheck.availability.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class Endpoint {
    public enum Kind { CONTROLLER, BACKEND, CATALOG }
    public enum Probe {
        ROOT("/"), ECAST("/api/v2/rooms/0000"), BLOBCAST("/room/0000");
        public final String path;
        Probe(String path) { this.path = path; }
    }

    public final String id, name, host;
    public final Kind kind;
    public final boolean recommended;
    public final List<Probe> probes;

    private Endpoint(String id, String name, String host, Kind kind, boolean recommended, Probe... probes) {
        this.id = id; this.name = name; this.host = host; this.kind = kind; this.recommended = recommended;
        List<Probe> list = new ArrayList<>();
        Collections.addAll(list, probes);
        this.probes = Collections.unmodifiableList(list);
    }
    public String url(Probe probe) { return "https://" + host + probe.path; }

    public static List<Endpoint> catalog() {
        List<Endpoint> result = new ArrayList<>();
        result.add(new Endpoint("wi", "What If?", "jackbox.fun", Kind.CONTROLLER, true, Probe.ROOT));
        result.add(new Endpoint("ru", "Jackbox.RU", "jackbox.ru", Kind.CONTROLLER, true, Probe.ROOT));
        result.add(new Endpoint("thebox", "The Box", "jackbox.su", Kind.CONTROLLER, true, Probe.ROOT));
        result.add(new Endpoint("trgu", "Translate Guardians", "jack.trgu.ru", Kind.CONTROLLER, true, Probe.ROOT));
        result.add(new Endpoint("official-controller", "Jackbox Games", "jackbox.tv", Kind.CONTROLLER, false, Probe.ROOT));
        result.add(new Endpoint("klucva-controller", "Клюква (не подтверждён)", "jb.klucva.tv", Kind.CONTROLLER, false, Probe.ROOT));
        result.add(new Endpoint("website", "Сторонний (не подтверждён)", "jackbox.website", Kind.CONTROLLER, false, Probe.ROOT));
        result.add(new Endpoint("klucva", "Клюква", "jb-ecast.klucva.ru", Kind.BACKEND, true, Probe.ROOT, Probe.ECAST, Probe.BLOBCAST));
        result.add(new Endpoint("rujackbox", "RuJackbox", "server.rujackbox.loamfy.com", Kind.BACKEND, true, Probe.ROOT, Probe.ECAST, Probe.BLOBCAST));
        result.add(new Endpoint("klucva-port", "Клюква :38203", "jb-ecast.klucva.ru:38203", Kind.BACKEND, true, Probe.ROOT, Probe.ECAST, Probe.BLOBCAST));
        result.add(new Endpoint("official-ecast", "Официальный Ecast", "ecast.jackboxgames.com", Kind.BACKEND, false, Probe.ROOT, Probe.ECAST));
        result.add(new Endpoint("official-blobcast", "Официальный Blobcast", "blobcast.jackboxgames.com", Kind.BACKEND, false, Probe.ROOT, Probe.BLOBCAST));
        result.add(new Endpoint("whatif", "Каталог What If?", "whatif.one", Kind.CATALOG, false, Probe.ROOT));
        result.add(new Endpoint("thebox-catalog", "Каталог The Box", "the.jackbox.su", Kind.CATALOG, false, Probe.ROOT));
        result.add(new Endpoint("trgu-catalog", "Каталог TrGu", "trgu.ru", Kind.CATALOG, false, Probe.ROOT));
        return Collections.unmodifiableList(result);
    }
}
