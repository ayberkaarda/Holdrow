package dev.holdrow.payments;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.holdrow.domain.PaymentStatus;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Talks to the provider. After many failures it leaves it alone for a while, so that waiting requests do not pile up. */
@Component
class HttpPaymentProvider implements PaymentProvider {

    record Pay(UUID id, long amountMinor, String currency, String method) {}

    /** The provider may say more than this, and add to it at any time. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Payment(@Nullable PaymentStatus status) {}

    private final RestClient http;
    private final CircuitBreaker breaker;

    HttpPaymentProvider(PaymentProperties properties, RestClient.Builder builder, MeterRegistry metrics) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(properties.timeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
        requests.setReadTimeout(properties.timeout());
        this.http = builder.baseUrl(properties.url()).requestFactory(requests).build();
        CircuitBreakerRegistry breakers = CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
                // One customer with a strange card must not stop the payments of all others.
                .ignoreException(HttpPaymentProvider::isAboutThisRequest)
                .slidingWindowSize(50)
                .minimumNumberOfCalls(20)
                .failureRateThreshold(80)
                .waitDurationInOpenState(Duration.ofSeconds(2))
                .permittedNumberOfCallsInHalfOpenState(5)
                .build());
        this.breaker = breakers.circuitBreaker("payments");
        TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(breakers).bindTo(metrics);
    }

    @Override
    public PaymentStatus pay(UUID payment, long amountMinor, String currency, String method) {
        return call(() -> http.post()
                .uri("/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new Pay(payment, amountMinor, currency, method))
                .retrieve()
                .body(Payment.class));
    }

    @Override
    public PaymentStatus cancel(UUID payment) {
        return call(() ->
                http.post().uri("/payments/{id}/cancel", payment).retrieve().body(Payment.class));
    }

    @Override
    public PaymentStatus refund(UUID payment) {
        return call(() ->
                http.post().uri("/payments/{id}/refund", payment).retrieve().body(Payment.class));
    }

    private static boolean isAboutThisRequest(Throwable e) {
        return e instanceof HttpClientErrorException refused
                && !refused.getStatusCode().isSameCodeAs(HttpStatus.REQUEST_TIMEOUT)
                && !refused.getStatusCode().isSameCodeAs(HttpStatus.TOO_MANY_REQUESTS);
    }

    private PaymentStatus call(Supplier<@Nullable Payment> request) {
        Payment answer = breaker.executeSupplier(request);
        if (answer == null || answer.status() == null) {
            throw new RestClientException("The payment provider sent an answer without a status");
        }
        return answer.status();
    }
}
