package com.orderplatform.gateway.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.orderplatform.gateway.config.GatewayProperties;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Verifies HS256 Bearer JWTs against the configured HMAC secret and frozen claim rules.
 */
@Component
public class JwtVerifier {

    private static final String EXPECTED_ISSUER = "capstone-auth";
    private static final long CLOCK_SKEW_SECONDS = 30L;
    private static final String BEARER_PREFIX = "Bearer ";
    private static final Pattern STRICT_UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private final JWSVerifier jwsVerifier;
    private final Clock clock;

    @Autowired
    public JwtVerifier(GatewayProperties properties) {
        this(properties.jwt().secret(), Clock.systemUTC());
    }

    JwtVerifier(String secret, Clock clock) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("JWT_SECRET must be at least 32 UTF-8 bytes");
        }
        try {
            this.jwsVerifier = new MACVerifier(secret.getBytes(StandardCharsets.UTF_8));
        } catch (JOSEException ex) {
            throw new IllegalArgumentException("Failed to initialize HMAC JWT verifier", ex);
        }
        this.clock = clock;
    }

    /**
     * Validates an HTTP Authorization Bearer header and returns verified customer claims.
     */
    public VerifiedPrincipal verify(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith(BEARER_PREFIX)) {
            throw new JwtAuthenticationException("Missing or invalid Bearer Authorization header");
        }
        String token = authorizationHeader.substring(BEARER_PREFIX.length()).trim();
        if (token.isEmpty()) {
            throw new JwtAuthenticationException("Empty Bearer token");
        }

        final SignedJWT signedJwt;
        final JWTClaimsSet claims;
        try {
            signedJwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.HS256.equals(signedJwt.getHeader().getAlgorithm())) {
                throw new JwtAuthenticationException("Unsupported JWT algorithm");
            }
            if (!signedJwt.verify(jwsVerifier)) {
                throw new JwtAuthenticationException("Invalid JWT signature");
            }
            claims = signedJwt.getJWTClaimsSet();
        } catch (ParseException | JOSEException ex) {
            throw new JwtAuthenticationException("Malformed or unverifiable JWT", ex);
        }

        if (!EXPECTED_ISSUER.equals(claims.getIssuer())) {
            throw new JwtAuthenticationException("Invalid JWT issuer");
        }

        Instant now = clock.instant();
        Date exp = claims.getExpirationTime();
        if (exp == null || exp.toInstant().isBefore(now.minusSeconds(CLOCK_SKEW_SECONDS))) {
            throw new JwtAuthenticationException("JWT is expired");
        }

        Date iat = claims.getIssueTime();
        if (iat == null || iat.toInstant().isAfter(now.plusSeconds(CLOCK_SKEW_SECONDS))) {
            throw new JwtAuthenticationException("JWT issued-at timestamp is invalid");
        }

        String sub = claims.getSubject();
        if (sub == null || !STRICT_UUID_PATTERN.matcher(sub).matches()) {
            throw new JwtAuthenticationException("JWT subject must be a valid 36-character UUID");
        }

        Object rawEmail = claims.getClaim("email");
        String email = null;
        if (rawEmail != null) {
            if (!(rawEmail instanceof String emailStr)) {
                throw new JwtAuthenticationException("JWT email claim must be a string");
            }
            email = emailStr;
        }

        return new VerifiedPrincipal(sub, email);
    }
}
