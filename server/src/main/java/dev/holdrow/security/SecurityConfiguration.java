package dev.holdrow.security;

import dev.holdrow.web.Failures;
import jakarta.servlet.DispatcherType;
import java.util.Objects;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.web.SecurityFilterChain;
import tools.jackson.databind.json.JsonMapper;

/** Everybody may look. Who holds seats needs a token of the identity provider (docs/adr/0003). */
@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

    /** For who sets up venues and events. */
    private static final String ORGANIZER = "SCOPE_catalog:write";

    private static final int LONGEST_NAME = 200;

    @Bean
    SecurityFilterChain api(HttpSecurity http, JsonMapper json) throws Exception {
        return http.authorizeHttpRequests(requests -> requests.dispatcherTypeMatchers(DispatcherType.ERROR)
                        .permitAll()
                        // On a port of their own that is not published.
                        .requestMatchers(EndpointRequest.toAnyEndpoint())
                        .permitAll()
                        .requestMatchers("/openapi/**", "/docs", "/swagger-ui/**")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/v1/venues", "/v1/events")
                        .hasAuthority(ORGANIZER)
                        .requestMatchers("/v1/holds/**", "/v1/events/*/holds", "/v1/events/*/holds/**")
                        .authenticated()
                        .requestMatchers(HttpMethod.GET, "/v1/events", "/v1/events/**")
                        .permitAll()
                        .anyRequest()
                        .denyAll())
                .oauth2ResourceServer(server -> server.jwt(jwt -> {})
                        .authenticationEntryPoint((request, response, error) -> {
                            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                            Failures.write(
                                    json,
                                    response,
                                    HttpStatus.UNAUTHORIZED,
                                    "unauthenticated",
                                    "A valid access token is required.");
                        })
                        .accessDeniedHandler((request, response, error) -> Failures.write(
                                json,
                                response,
                                HttpStatus.FORBIDDEN,
                                "forbidden",
                                "The access token does not allow this.")))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // No cookies are used, so there is nothing that a foreign site could abuse.
                .csrf(AbstractHttpConfigurer::disable)
                .build();
    }

    /** An access token must end some day. The default validators accept one that has no expiry. */
    @Bean
    OAuth2TokenValidator<Jwt> expires() {
        return new JwtClaimValidator<Object>(JwtClaimNames.EXP, Objects::nonNull);
    }

    /** Holds belong to the subject, so nobody may come without one. */
    @Bean
    OAuth2TokenValidator<Jwt> hasSubject() {
        return new JwtClaimValidator<String>(
                JwtClaimNames.SUB,
                subject -> subject != null && !subject.isBlank() && subject.length() <= LONGEST_NAME);
    }
}
