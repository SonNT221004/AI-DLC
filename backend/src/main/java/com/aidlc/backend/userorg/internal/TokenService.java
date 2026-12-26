package com.aidlc.backend.userorg.internal;

import com.aidlc.backend.platform.security.JwtClaims;
import com.aidlc.backend.platform.security.JwtKeys;
import com.aidlc.backend.platform.security.JwtProperties;
import com.aidlc.backend.platform.security.Role;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

/** Phát hành JWT RS256 gắn với một org và một role. */
@Component
class TokenService {

    record IssuedToken(String accessToken, Instant expiresAt) {
    }

    private final JwtEncoder encoder;
    private final JwtProperties props;
    private final JwtKeys keys;
    private final Clock clock;

    TokenService(JwtEncoder encoder, JwtProperties props, JwtKeys keys, Clock clock) {
        this.encoder = encoder;
        this.props = props;
        this.keys = keys;
        this.clock = clock;
    }

    IssuedToken issue(UUID userId, String email, UUID orgId, Role role) {
        Instant now = clock.instant();
        Instant exp = now.plus(props.ttl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(JwtClaims.ISSUER)
                .subject(userId.toString())
                .issuedAt(now)
                .expiresAt(exp)
                .claim(JwtClaims.ORG, orgId.toString())
                .claim(JwtClaims.ROLE, role.name())
                .claim(JwtClaims.EMAIL, email)
                .build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(keys.keyId()).build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedToken(token, exp);
    }
}
