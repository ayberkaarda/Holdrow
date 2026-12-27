package dev.holdrow.line;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import dev.holdrow.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Passes say that a customer has waited for an event. They are signed, so checking one needs no database, which is what
 * keeps those away who have not waited.
 */
@Component
public class Passes {

    /** Nobody can use one of our passes as another kind of token, or the other way round. */
    private static final JOSEObjectType TYPE = new JOSEObjectType("holdrow-pass+jwt");

    private static final String EVENT = "event";
    private static final int LONGEST = 2_000;

    private final byte[] secret;

    Passes(LineProperties properties) {
        this.secret = properties.secret().getBytes(StandardCharsets.UTF_8);
    }

    String issue(String customer, UUID event, Instant until) {
        SignedJWT pass = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.HS256).type(TYPE).build(),
                new JWTClaimsSet.Builder()
                        .subject(customer)
                        .claim(EVENT, event.toString())
                        .expirationTime(Date.from(until))
                        .build());
        try {
            pass.sign(new MACSigner(secret));
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
        return pass.serialize();
    }

    /**
     * Says why the customer may not choose seats for the event, or nothing if they may.
     *
     * @param now the time of the database, which also says when passes begin. Only asked for a pass that is real
     */
    public Optional<ApiException> refusal(@Nullable String pass, String customer, UUID event, Supplier<Instant> now) {
        if (pass == null || pass.isBlank()) {
            return refused("pass_required", "This event has a waiting room. Join the line to get a pass.");
        }
        JWTClaimsSet claims = verified(pass);
        if (claims == null
                || !customer.equals(claims.getSubject())
                || !event.toString().equals(claims.getClaims().get(EVENT))
                || claims.getExpirationTime() == null) {
            return refused("pass_invalid", "This pass is not for you and this event.");
        }
        if (!now.get().isBefore(claims.getExpirationTime().toInstant())) {
            return refused("pass_expired", "Your pass has expired. Join the line again.");
        }
        return Optional.empty();
    }

    private @Nullable JWTClaimsSet verified(String pass) {
        if (pass.length() > LONGEST) {
            return null;
        }
        try {
            SignedJWT parsed = SignedJWT.parse(pass);
            boolean isOurs = JWSAlgorithm.HS256.equals(parsed.getHeader().getAlgorithm())
                    && TYPE.equals(parsed.getHeader().getType())
                    && parsed.verify(new MACVerifier(secret));
            return isOurs ? parsed.getJWTClaimsSet() : null;
        } catch (ParseException | JOSEException e) {
            return null;
        }
    }

    private static Optional<ApiException> refused(String code, String detail) {
        return Optional.of(new ApiException(HttpStatus.FORBIDDEN, code, detail));
    }
}
