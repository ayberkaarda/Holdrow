package dev.holdrow.sandbox;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Gives a token to everybody who asks, for any name. A real identity provider would ask for a password. */
@RestController
class IdentityProvider {

    private static final Duration LIFETIME = Duration.ofHours(2);

    record TokenRequest(
            @NotBlank @Size(max = 200) String subject,
            @Nullable Boolean organizer) {}

    record Token(String accessToken, long expiresInSeconds) {}

    private final ECKey key;
    private final String issuer;

    IdentityProvider(@Value("${sandbox.issuer}") String issuer) throws JOSEException {
        this.issuer = issuer;
        // A new key for each start. Whoever has a token of an earlier one asks for another.
        this.key = new ECKeyGenerator(Curve.P_256)
                .keyID(UUID.randomUUID().toString())
                .generate();
    }

    @PostMapping("/tokens")
    Token token(@Valid @RequestBody TokenRequest request) throws JOSEException {
        Instant now = Instant.now();
        SignedJWT token = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(key.getKeyID()).build(),
                new JWTClaimsSet.Builder()
                        .issuer(issuer)
                        .audience("holdrow")
                        .subject(request.subject())
                        .claim("scope", Boolean.TRUE.equals(request.organizer()) ? "catalog:write" : "")
                        .issueTime(Date.from(now))
                        .expirationTime(Date.from(now.plus(LIFETIME)))
                        .build());
        token.sign(new ECDSASigner(key));
        return new Token(token.serialize(), LIFETIME.toSeconds());
    }

    @GetMapping("/jwks")
    Map<String, Object> keys() {
        return new JWKSet(key.toPublicJWK()).toJSONObject();
    }
}
