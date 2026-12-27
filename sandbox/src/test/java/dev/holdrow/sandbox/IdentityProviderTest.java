package dev.holdrow.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
class IdentityProviderTest {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Test
    void tokensFitThePublishedKey() throws Exception {
        String answer = mvc.post()
                .uri("/tokens")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"subject\":\"anna\",\"organizer\":true}")
                .exchange()
                .getResponse()
                .getContentAsString();
        SignedJWT token =
                SignedJWT.parse(json.readTree(answer).path("accessToken").asString());
        String keys = mvc.get().uri("/jwks").exchange().getResponse().getContentAsString();
        assertThat(keys).doesNotContain("\"d\"");
        assertThat(token.verify(new ECDSAVerifier(JWKSet.parse(keys)
                        .getKeyByKeyId(token.getHeader().getKeyID())
                        .toECKey())))
                .isTrue();
        assertThat(token.getJWTClaimsSet().getSubject()).isEqualTo("anna");
        assertThat(token.getJWTClaimsSet().getStringClaim("scope")).isEqualTo("catalog:write");
        assertThat(mvc.post()
                        .uri("/tokens")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":\"ben\"}"))
                .hasStatus(200);
        assertThat(mvc.post()
                        .uri("/tokens")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":\"\"}"))
                .hasStatus(400);
    }
}
