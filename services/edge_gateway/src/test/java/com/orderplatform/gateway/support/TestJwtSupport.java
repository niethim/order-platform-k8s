package com.orderplatform.gateway.support;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

public final class TestJwtSupport {

    public static final String TEST_SECRET = "test-jwt-secret-at-least-32-bytes-long!!";

    private TestJwtSupport() {
    }

    public static String validToken(String customerId, String email) {
        return tokenWithSecret(TEST_SECRET, "capstone-auth", customerId, email,
                Instant.now().minusSeconds(5), Instant.now().plusSeconds(300));
    }

    public static String tokenWithSecret(
            String secret,
            String issuer,
            String subject,
            String email,
            Instant issuedAt,
            Instant expiresAt) {
        try {
            JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                    .issuer(issuer)
                    .subject(subject)
                    .issueTime(Date.from(issuedAt))
                    .expirationTime(Date.from(expiresAt));
            if (email != null) {
                builder.claim("email", email);
            }
            SignedJWT jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(),
                    builder.build());
            jwt.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
            return jwt.serialize();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign test JWT", ex);
        }
    }
}
