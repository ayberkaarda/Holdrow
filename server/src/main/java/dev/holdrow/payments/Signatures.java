package dev.holdrow.payments;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Tells callbacks of the provider from those of others. The header {@code t=<seconds>,v1=<hex>} holds the time and the
 * HMAC-SHA256 of time, a dot and the body.
 */
@Component
class Signatures {

    private static final Duration TOLERANCE = Duration.ofMinutes(5);
    private static final Pattern HEADER = Pattern.compile("t=(\\d{1,12}),v1=([0-9a-f]{64})");

    private final byte[] secret;
    private final Clock clock;

    @Autowired
    Signatures(PaymentProperties properties) {
        this(properties.secret(), Clock.systemUTC());
    }

    Signatures(String secret, Clock clock) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.clock = clock;
    }

    boolean isValid(@Nullable String header, String body) {
        Matcher parts = HEADER.matcher(header == null ? "" : header);
        if (!parts.matches()) {
            return false;
        }
        long seconds = Long.parseLong(parts.group(1));
        boolean isRecent = Math.abs(clock.instant().getEpochSecond() - seconds) <= TOLERANCE.toSeconds();
        return isRecent
                && MessageDigest.isEqual(sign(seconds, body), HexFormat.of().parseHex(parts.group(2)));
    }

    private byte[] sign(long seconds, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal((seconds + "." + body).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
