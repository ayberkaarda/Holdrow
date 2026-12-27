package dev.holdrow.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import dev.holdrow.limits.RateLimitFilter;
import dev.holdrow.limits.RateLimits;
import dev.holdrow.web.Failures;
import jakarta.servlet.DispatcherType;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AuthenticationEntryPointFailureHandler;
import org.springframework.security.web.servletapi.SecurityContextHolderAwareRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/** Everybody may look. Who holds seats needs a token of the identity provider (docs/adr/0003). */
@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

    private static final Logger LOG = LoggerFactory.getLogger(SecurityConfiguration.class);

    /** For who sets up venues and events. */
    private static final String ORGANIZER = "SCOPE_catalog:write";

    private static final int LONGEST_NAME = 200;

    @Bean
    SecurityFilterChain api(HttpSecurity http, JsonMapper json, RateLimits limits) throws Exception {
        AuthenticationEntryPoint unauthenticated = (request, response, error) -> {
            if (error instanceof AuthenticationServiceException) {
                LOG.warn("Cannot check an access token: {}", error.getMessage());
                response.setHeader(HttpHeaders.RETRY_AFTER, "1");
                Failures.write(
                        json,
                        response,
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "unavailable",
                        "The access token cannot be checked now. Nothing was changed.");
                return;
            }
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
            Failures.write(
                    json, response, HttpStatus.UNAUTHORIZED, "unauthenticated", "A valid access token is required.");
        };
        return http.authorizeHttpRequests(requests -> requests.dispatcherTypeMatchers(DispatcherType.ERROR)
                        .permitAll()
                        // On a port of their own that is not published.
                        .requestMatchers(EndpointRequest.toAnyEndpoint())
                        .permitAll()
                        .requestMatchers("/openapi/**", "/docs", "/swagger-ui/**")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/v1/venues", "/v1/events")
                        .hasAuthority(ORGANIZER)
                        // Has a signature instead of a token.
                        .requestMatchers(HttpMethod.POST, "/v1/payment-callbacks")
                        .permitAll()
                        .requestMatchers("/v1/purchases", "/v1/purchases/**")
                        .authenticated()
                        .requestMatchers("/v1/holds/**", "/v1/events/*/holds", "/v1/events/*/holds/**")
                        .authenticated()
                        .requestMatchers("/v1/events/*/line", "/v1/events/*/line/**")
                        .authenticated()
                        .requestMatchers(HttpMethod.GET, "/v1/events", "/v1/events/**")
                        .permitAll()
                        .anyRequest()
                        .denyAll())
                .oauth2ResourceServer(server -> server.jwt(jwt -> {})
                        .withObjectPostProcessor(new ObjectPostProcessor<BearerTokenAuthenticationFilter>() {
                            @Override
                            public <T extends BearerTokenAuthenticationFilter> T postProcess(T filter) {
                                // Without this a provider that does not answer would be an error page.
                                var failed = new AuthenticationEntryPointFailureHandler(unauthenticated);
                                failed.setRethrowAuthenticationServiceException(false);
                                filter.setAuthenticationFailureHandler(failed);
                                return filter;
                            }
                        })
                        .authenticationEntryPoint(unauthenticated)
                        .accessDeniedHandler((request, response, error) -> Failures.write(
                                json,
                                response,
                                HttpStatus.FORBIDDEN,
                                "forbidden",
                                "The access token does not allow this.")))
                // First the address, before anybody spends time on a token.
                .addFilterBefore(
                        new RateLimitFilter(request -> limits.address(request.getRemoteAddr()), json),
                        BearerTokenAuthenticationFilter.class)
                .addFilterAfter(
                        new RateLimitFilter(
                                request -> request.getUserPrincipal() == null
                                        ? Duration.ZERO
                                        : limits.customer(
                                                request.getUserPrincipal().getName()),
                                json),
                        SecurityContextHolderAwareRequestFilter.class)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // No cookies are used, so there is nothing that a foreign site could abuse.
                .csrf(AbstractHttpConfigurer::disable)
                .build();
    }

    /**
     * Keeps the keys of the identity provider. Fetches them again for a token with an unknown key, but not for each one:
     * otherwise anybody could make this service flood the provider.
     */
    @Bean
    JwtDecoder decoder(IdentityProperties identity) {
        JWKSource<SecurityContext> keys = JWKSourceBuilder.create(identity.keys())
                .cache(Duration.ofMinutes(5).toMillis(), Duration.ofSeconds(10).toMillis())
                .rateLimited(Duration.ofSeconds(10).toMillis())
                .retrying(true)
                .outageTolerant(Duration.ofHours(1).toMillis())
                .build();
        DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
        processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.ES256, keys));
        // The validators below look at the claims.
        processor.setJWTClaimsSetVerifier((claims, context) -> {});
        NimbusJwtDecoder decoder = new NimbusJwtDecoder(processor);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(identity.issuer()),
                new JwtClaimValidator<List<String>>(
                        JwtClaimNames.AUD, audience -> audience != null && audience.contains(identity.audience())),
                // A token must end some day. The default validators accept one that does not.
                new JwtClaimValidator<Object>(JwtClaimNames.EXP, Objects::nonNull),
                // Holds belong to the subject, so nobody may come without one.
                new JwtClaimValidator<String>(
                        JwtClaimNames.SUB,
                        subject -> subject != null && !subject.isBlank() && subject.length() <= LONGEST_NAME)));
        return decoder;
    }
}
