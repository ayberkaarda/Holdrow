package dev.holdrow.sandbox;

import dev.holdrow.sandbox.PaymentProvider.Status;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Tells the shop how payments ended, signed and with a few repetitions if it does not listen. */
@Component
class Callbacks {

    private static final Logger LOG = LoggerFactory.getLogger(Callbacks.class);
    private static final int ATTEMPTS = 6;

    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final RestClient http;
    private final URI target;
    private final String secret;

    Callbacks(@Value("${sandbox.payments.callback}") URI target, @Value("${sandbox.payments.secret}") String secret) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        requests.setReadTimeout(Duration.ofSeconds(10));
        this.http = RestClient.builder().requestFactory(requests).build();
        this.target = target;
        this.secret = secret;
    }

    void after(Duration delay, Runnable task) {
        threads.execute(() -> {
            if (sleep(delay)) {
                task.run();
            }
        });
    }

    void send(UUID payment, Status status) {
        String body = "{\"paymentId\":\"%s\",\"status\":\"%s\"}".formatted(payment, status);
        threads.execute(() -> {
            for (int attempt = 0; attempt < ATTEMPTS && sleep(Duration.ofMillis(200L << (2 * attempt))); attempt++) {
                try {
                    http.post()
                            .uri(target)
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("Holdrow-Signature", signature(Instant.now().getEpochSecond(), body))
                            .body(body)
                            .retrieve()
                            .toBodilessEntity();
                    return;
                } catch (RestClientException e) {
                    LOG.info("A callback failed: {}", e.getMessage());
                }
            }
        });
    }

    String signature(long seconds, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] signature = mac.doFinal((seconds + "." + body).getBytes(StandardCharsets.UTF_8));
            return "t=" + seconds + ",v1=" + HexFormat.of().formatHex(signature);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Returns false if the program stops. */
    private static boolean sleep(Duration time) {
        try {
            Thread.sleep(time);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @PreDestroy
    void stop() {
        threads.shutdownNow();
    }
}
