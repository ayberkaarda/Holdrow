package dev.holdrow.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
class PaymentProviderTest {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    /** What it says to: pay, pay again, cancel, refund. */
    @ParameterizedTest
    @CsvSource({
        "card_ok,       SUCCEEDED, SUCCEEDED, SUCCEEDED, REFUNDED",
        "card_declined, DECLINED,  DECLINED,  DECLINED,  DECLINED",
        "card_slow,     PENDING,   PENDING,   CANCELLED, CANCELLED",
        "card_late_600, PENDING,   PENDING,   PENDING,   PENDING",
        "card_broken,   500,       500,       CANCELLED, CANCELLED",
        "4111111111,    DECLINED,  DECLINED,  DECLINED,  DECLINED"
    })
    void paymentsEndOnce(String method, String first, String second, String cancelled, String refunded)
            throws Exception {
        UUID id = UUID.randomUUID();
        assertThat(pay(id, method)).isEqualTo(first);
        assertThat(pay(id, method)).isEqualTo(second);
        assertThat(post("/payments/" + id + "/cancel", "")).isEqualTo(cancelled);
        assertThat(post("/payments/" + id + "/refund", "")).isEqualTo(refunded);
    }

    @Test
    void whatWasCancelledBeforeItCameIsNeverPaid() throws Exception {
        UUID id = UUID.randomUUID();
        assertThat(post("/payments/" + id + "/cancel", "")).isEqualTo("CANCELLED");
        assertThat(pay(id, "card_ok")).isEqualTo("CANCELLED");
    }

    private String pay(UUID id, String method) throws Exception {
        return post(
                "/payments",
                "{\"id\":\"%s\",\"amountMinor\":9600,\"currency\":\"EUR\",\"method\":\"%s\"}".formatted(id, method));
    }

    private String post(String path, String body) throws Exception {
        MockHttpServletResponse answer = mvc.post()
                .uri(path)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange()
                .getResponse();
        return answer.getStatus() == 200
                ? json.readTree(answer.getContentAsString()).path("status").asString()
                : String.valueOf(answer.getStatus());
    }
}
