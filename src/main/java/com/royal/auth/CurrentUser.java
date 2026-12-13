package com.royal.auth;

public record CurrentUser(long id, long organizationId, String username, String fullName, String fullNameEn, String fullNameAr,
                          Role role, String tokenHash) {
    public static final String ATTRIBUTE = "royal.currentUser";
}
