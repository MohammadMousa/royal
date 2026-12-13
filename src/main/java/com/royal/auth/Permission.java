package com.royal.auth;

public enum Permission {
    VIEW_OPERATIONS,
    VIEW_GUESTS,
    MANAGE_GUESTS,
    MANAGE_RESERVATIONS,
    CHECK_IN_OUT,
    MARK_ROOM_CLEAN,
    VIEW_PAYMENTS,
    RECORD_PAYMENTS,
    REVERSE_PAYMENTS,
    MANAGE_ROOMS,
    VIEW_REPORTS,
    MANAGE_USERS,
    MANAGE_SETTINGS,
    /** Add room service, laundry and other extras to a staying guest's bill. */
    ADD_CHARGES,
    /** Void a charge added by mistake. */
    VOID_CHARGES,
    /** A guest's own account: book online and see their own stays. Never given to staff. */
    /** Platform level: create, suspend and inspect companies. SUPER_ADMIN only. */
    MANAGE_COMPANIES,
    /** Platform level: plans and every company's subscription. SUPER_ADMIN only. */
    MANAGE_SUBSCRIPTIONS,
    /** Edit the hotel's service catalog (menu, laundry, spa prices and photos). */
    MANAGE_CATALOG,
    BOOK_ONLINE
}
