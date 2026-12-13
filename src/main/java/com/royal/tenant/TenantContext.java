package com.royal.tenant;

/**
 * The company a request works for. Set once per request from the signed-in user (or, for
 * sign-in and public pages, from the company code), cleared when the request ends.
 * Every query on company data reads {@link #id()}; there is no fallback and no default.
 */
public final class TenantContext {
    private static final ThreadLocal<Long> CURRENT = new ThreadLocal<>();

    private TenantContext() {}

    public static long id() {
        Long id = CURRENT.get();
        if (id == null) throw new IllegalStateException("No company is set for this request");
        return id;
    }

    public static boolean isSet() { return CURRENT.get() != null; }

    public static void set(long organizationId) { CURRENT.set(organizationId); }

    public static void clear() { CURRENT.remove(); }

    /** Runs [work] for one company, then restores whatever was set before. For background jobs. */
    public static void run(long organizationId, Runnable work) {
        Long before = CURRENT.get();
        CURRENT.set(organizationId);
        try {
            work.run();
        } finally {
            if (before == null) CURRENT.remove(); else CURRENT.set(before);
        }
    }
}
