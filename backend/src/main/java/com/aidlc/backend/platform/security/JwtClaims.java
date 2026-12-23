package com.aidlc.backend.platform.security;

/** Tên claim trong JWT do backend phát hành. */
public final class JwtClaims {

    private JwtClaims() {
    }

    public static final String ISSUER = "aidlc";
    public static final String ORG = "org";
    public static final String ROLE = "role";
    public static final String EMAIL = "email";
}
