package com.cryptoexchange.auth.domain;

/** Roles assigned to authenticated users, matching database constraint chk_users_role. */
public enum UserRole {
    ROLE_USER,
    ROLE_ADMIN
}
