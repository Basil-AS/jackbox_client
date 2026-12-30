package org.jackboxcheck.availability.core;

/** Conservative evidence: a documented integration is not a tested live room. */
public final class Compatibility {
    private Compatibility() {}
    public enum Status { DECLARED, MANUAL, UNKNOWN }
    public static Status status(String backendId, Endpoint controller) {
        if (!ControllerPolicy.playable(controller)) return Status.UNKNOWN;
        boolean official = ControllerPolicy.official(controller);
        if (backendId == null || backendId.isEmpty()) return Status.MANUAL;
        if ("official-ecast".equals(backendId) || "official-blobcast".equals(backendId))
            return official ? Status.DECLARED : Status.UNKNOWN;
        if (official) return Status.UNKNOWN;
        switch (backendId) {
            case "klucva": return Status.DECLARED;
            case "rujackbox": return controller.id.equals("wi") || controller.id.equals("ru") ? Status.DECLARED : Status.UNKNOWN;
            // Alternative port compatibility must be established separately.
            default: return Status.UNKNOWN;
        }
    }
    public static boolean recommended(String backendId, Endpoint controller, boolean official) {
        return ControllerPolicy.playable(controller) && ControllerPolicy.official(controller) == official &&
                status(backendId, controller) != Status.UNKNOWN;
    }
    public static String evidence(String backendId, Endpoint controller) {
        switch (status(backendId,controller)) {
            case DECLARED: return "Заявленная интеграция; конкретная партия не проверена.";
            case MANUAL: return "Ручной выбор без подтверждения конкретного сервера.";
            default: return "Совместимость пары не подтверждена.";
        }
    }
    public static Endpoint backend(String id) {
        if (id == null) return null;
        for (Endpoint e:Endpoint.catalog()) if(e.kind==Endpoint.Kind.BACKEND && id.equals(e.id)) return e;
        return null;
    }
}
