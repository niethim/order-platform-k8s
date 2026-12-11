package com.orderplatform.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import org.junit.jupiter.api.Test;

class JwtVerifierTest {

    private static final String SECRET_32_BYTES = "0123456789abcdef0123456789abcdef";
    private static final String OTHER_SECRET_32_BYTES = "fedcba9876543210fedcba9876543210";
    private static final String CUSTOMER_UUID = "11111111-2222-3333-4444-555555555555";
    private static final Instant FIXED_NOW = Instant.parse("2026-12-11T05:30:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);

    private final JwtVerifier verifier = new JwtVerifier(SECRET_32_BYTES, FIXED_CLOCK);

    @Test
    void rejectsNullOrShortSecretAtConstruction() {
        assertThatThrownBy(() -> new JwtVerifier(null, FIXED_CLOCK))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new JwtVerifier("too-short-secret-31-bytes-12345", FIXED_CLOCK))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsExact32ByteUtf8SecretAndValidClaims() throws Exception {
        String token = signHs256(
                SECRET_32_BYTES,
                new JWTClaimsSet.Builder()
                        .issuer("capstone-auth")
                        .subject(CUSTOMER_UUID)
                        .issueTime(Date.from(FIXED_NOW))
                        .expirationTime(Date.from(FIXED_NOW.plusSeconds(300)))
                        .claim("email", "alice@example.com")
                        .build());

        VerifiedPrincipal principal = verifier.verify("Bearer " + token);

        assertThat(principal.customerId()).isEqualTo(CUSTOMER_UUID);
        assertThat(principal.email()).isEqualTo("alice@example.com");
    }

    @Test
    void acceptsValidTokenWithoutEmailClaim() throws Exception {
        String token = signHs256(
                SECRET_32_BYTES,
                new JWTClaimsSet.Builder()
                        .issuer("capstone-auth")
                        .subject(CUSTOMER_UUID)
                        .issueTime(Date.from(FIXED_NOW))
                        .expirationTime(Date.from(FIXED_NOW.plusSeconds(60)))
                        .build());

        VerifiedPrincipal principal = verifier.verify("Bearer " + token);

        assertThat(principal.customerId()).isEqualTo(CUSTOMER_UUID);
        assertThat(principal.email()).isNull();
    }

    @Test
    void acceptsClockSkewWithin30Seconds() throws Exception {
        String almostExpired = signHs256(
                SECRET_32_BYTES,
                new JWTClaimsSet.Builder()
                        .issuer("capstone-auth")
                        .subject(CUSTOMER_UUID)
                        .issueTime(Date.from(FIXED_NOW.plusSeconds(29)))
                        .expirationTime(Date.from(FIXED_NOW.minusSeconds(29)))
                        .build());

        VerifiedPrincipal principal = verifier.verify("Bearer " + almostExpired);
        assertThat(principal.customerId()).isEqualTo(CUSTOMER_UUID);
    }

    @Test
    void rejectsExpiredBeyond30SecondSkew() throws Exception {
        String expired = signHs256(
                SECRET_32_BYTES,
                new JWTClaimsSet.Builder()
                        .issuer("capstone-auth")
                        .subject(CUSTOMER_UUID)
                        .issueTime(Date.from(FIXED_NOW.minusSeconds(120)))
                        .expirationTime(Date.from(FIXED_NOW.minusSeconds(31)))
                        .build());

        assertThatThrownBy(() -> verifier.verify("Bearer " + expired))
                .isInstanceOf(JwtAuthenticationException.class);
    }

    @Test
    void rejectsFutureIssuedAtBeyond30SecondSkew() throws Exception {
        String futureIat = signHs256(
                SECRET_32_BYTES,
                new JWTClaimsSet.Builder()
                        .issuer("capstone-auth")
                        .subject(CUSTOMER_UUID)
                        .issueTime(Date.from(FIXED_NOW.plusSeconds(31)))
                        .expirationTime(Date.from(FIXED_NOW.plusSeconds(300)))
                        .build());

        assertThatThrownBy(() -> verifier.verify("Bearer " + futureIat))
                .isInstanceOf(JwtAuthenticationException.class);
    }

    @Test
    void rejectsMissingIatOrMissingExp() throws Exception {
        String missingExp = signHs256(
                SECRET_32_BYTES,
                new JWTClaimsSet.Builder()
                        .issuer("capstone-auth")
                        .subject(CUSTOMER_UUID)
                        .issueTime(Date.from(FIXED_NOW))
                        .build());
        String missingIat = signHs256(
                SECRET_32_BYTES,
                new JWTClaimsSet.Builder()
                        .issuer("capstone-auth")
                        .subject(CUSTOMER_UUID)
                        .expirationTime(Date.from(FIXED_NOW.plusSeconds(60)))
                        .build());

        assertThatThrownBy(() -> verifier.verify("Bearer " + missingExp))
                .isInstanceOf(JwtAuthenticationException.class);
        assertThatThrownBy(() -> verifier.verify("Bearer " + missingIat))
                .isInstanceOf(JwtAuthenticationException.class);
    }

    @Test
    void rejectsInvalidHeaderFormatsAndBadSignature() throws Exception {
        String token = signHs256(
                OTHER_SECRET_32_BYTES,
                new JWTClaimsSet.Builder()
                        .issuer("capstone-auth")
                        .subject(CUSTOMER_UUID)
                        .issueTime(Date.from(FIXED_NOW))
                        .expirationTime(Date.from(FIXED_NOW.plusSeconds(60)))
                        .build());

        assertThatThrownBy(() -> verifier.verify(null)).isInstanceOf(JwtAuthenticationException.class);
        assertThatThrownBy(() -> verifier.verify("")).isInstanceOf(JwtAuthenticationException.class);
        assertThatThrownBy(() -> verifier.verify("Bearer ")).isInstanceOf(JwtAuthenticationException.class);
        assertThatThrownBy(() -> verifier.verify("Basic abc")).isInstanceOf(JwtAuthenticationException.class);
        assertThatThrownBy(() -> verifier.verify("Bearer not-a-jwt")).isInstanceOf(JwtAuthenticationException.class);
        assertThatThrownBy(() -> verifier.verify("Bearer " + token)).isInstanceOf(JwtAuthenticationException.class);
    }

    @Test
    void rejectsWrongIssuerShortUuidAndNonStringEmail() throws Exception {
        String wrongIssuer = signHs256(
                SECRET_32_BYTES,
                new JWTClaimsSet.Builder()
                        .issuer("wrong-auth")
                        .subject(CUSTOMER_UUID)
                        .issueTime(Date.from(FIXED_NOW))
                        .expirationTime(Date.from(FIXED_NOW.plusSeconds(60)))
                        .build());
        String shortUuid = signHs256(
                SECRET_32_BYTES,
                new JWTClaimsSet.Builder()
                        .issuer("capstone-auth")
                        .subject("1-2-3-4-5")
                        .issueTime(Date.from(FIXED_NOW))
                        .expirationTime(Date.from(FIXED_NOW.plusSeconds(60)))
                        .build());
        String nonStringEmail = signHs256(
                SECRET_32_BYTES,
                new JWTClaimsSet.Builder()
                        .issuer("capstone-auth")
                        .subject(CUSTOMER_UUID)
                        .issueTime(Date.from(FIXED_NOW))
                        .expirationTime(Date.from(FIXED_NOW.plusSeconds(60)))
                        .claim("email", 12345)
                        .build());

        assertThatThrownBy(() -> verifier.verify("Bearer " + wrongIssuer))
                .isInstanceOf(JwtAuthenticationException.class);
        assertThatThrownBy(() -> verifier.verify("Bearer " + shortUuid))
                .isInstanceOf(JwtAuthenticationException.class);
        assertThatThrownBy(() -> verifier.verify("Bearer " + nonStringEmail))
                .isInstanceOf(JwtAuthenticationException.class);
    }

    @Test
    void rejectsNonHs256Algorithms() throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer("capstone-auth")
                .subject(CUSTOMER_UUID)
                .issueTime(Date.from(FIXED_NOW))
                .expirationTime(Date.from(FIXED_NOW.plusSeconds(60)))
                .build();

        String plainJwt = new PlainJWT(claims).serialize();
        assertThatThrownBy(() -> verifier.verify("Bearer " + plainJwt))
                .isInstanceOf(JwtAuthenticationException.class);

        KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("RSA");
        keyPairGenerator.initialize(2048);
        RSAPrivateKey privateKey = (RSAPrivateKey) keyPairGenerator.generateKeyPair().getPrivate();
        SignedJWT rs256 = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        rs256.sign(new RSASSASigner(privateKey));
        assertThatThrownBy(() -> verifier.verify("Bearer " + rs256.serialize()))
                .isInstanceOf(JwtAuthenticationException.class);
    }

    private static String signHs256(String secret, JWTClaimsSet claims) throws Exception {
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(),
                claims);
        jwt.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
        return jwt.serialize();
    }
}
