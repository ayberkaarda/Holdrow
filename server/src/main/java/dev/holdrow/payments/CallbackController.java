package dev.holdrow.payments;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.holdrow.domain.PaymentStatus;
import dev.holdrow.web.ApiException;
import io.swagger.v3.oas.annotations.Hidden;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** What the payment provider calls when a payment has ended. It has no token, so its signature is checked. */
@Hidden
@RestController
class CallbackController {

    /** The provider may say more than this. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Callback(@Nullable UUID paymentId, @Nullable PaymentStatus status) {}

    private final Signatures signatures;
    private final JsonMapper json;
    private final PaymentResults results;

    CallbackController(Signatures signatures, JsonMapper json, PaymentResults results) {
        this.signatures = signatures;
        this.json = json;
        this.results = results;
    }

    /** Any answer except 2xx makes the provider try again. */
    @PostMapping("/v1/payment-callbacks")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void ended(
            @RequestHeader(name = "Holdrow-Signature", required = false) @Nullable String signature,
            @RequestBody String body) {
        if (!signatures.isValid(signature, body)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "unauthenticated", "The signature is not valid.");
        }
        Callback callback;
        try {
            callback = json.readValue(body, Callback.class);
        } catch (JacksonException e) {
            throw invalid();
        }
        if (callback.paymentId() == null || callback.status() == null) {
            throw invalid();
        }
        results.ended(callback.paymentId(), callback.status());
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "invalid_request", "This is not a callback.");
    }
}
