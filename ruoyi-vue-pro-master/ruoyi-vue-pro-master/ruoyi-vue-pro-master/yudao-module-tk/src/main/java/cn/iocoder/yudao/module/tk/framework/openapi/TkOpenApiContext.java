package cn.iocoder.yudao.module.tk.framework.openapi;

import java.util.function.Supplier;

public final class TkOpenApiContext {

    private static final ThreadLocal<TkOpenApiPrincipal> PRINCIPAL = new ThreadLocal<>();
    private static final ThreadLocal<String> REQUEST_ID = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> BUSINESS_RELAY = new ThreadLocal<>();

    private TkOpenApiContext() {
    }

    public static TkOpenApiPrincipal getPrincipal() {
        return PRINCIPAL.get();
    }

    public static TkOpenApiPrincipal getRequiredPrincipal() {
        TkOpenApiPrincipal principal = getPrincipal();
        if (principal == null) {
            throw new IllegalStateException("Open API client context is missing");
        }
        return principal;
    }

    public static String getRequestId() {
        return REQUEST_ID.get();
    }

    public static void set(TkOpenApiPrincipal principal, String requestId) {
        set(principal, requestId, false);
    }

    public static void set(TkOpenApiPrincipal principal, String requestId, boolean businessRelay) {
        PRINCIPAL.set(principal);
        REQUEST_ID.set(requestId);
        BUSINESS_RELAY.set(businessRelay);
    }

    public static boolean isBusinessRelay() { return Boolean.TRUE.equals(BUSINESS_RELAY.get()); }

    public static void clear() {
        PRINCIPAL.remove();
        REQUEST_ID.remove();
        BUSINESS_RELAY.remove();
    }

    public static <T> T call(TkOpenApiPrincipal principal, String requestId, Supplier<T> action) {
        TkOpenApiPrincipal oldPrincipal = PRINCIPAL.get();
        String oldRequestId = REQUEST_ID.get();
        boolean oldBusinessRelay = isBusinessRelay();
        set(principal, requestId);
        try {
            return action.get();
        } finally {
            if (oldPrincipal == null) {
                clear();
            } else {
                set(oldPrincipal, oldRequestId, oldBusinessRelay);
            }
        }
    }

}
