package dev.holdrow.security;

import java.net.URL;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The identity provider.
 *
 * @param issuer what its tokens name as their issuer
 * @param keys where its public keys are
 * @param audience what its tokens for this service name as their audience
 */
@ConfigurationProperties("holdrow.identity")
record IdentityProperties(String issuer, URL keys, String audience) {}
