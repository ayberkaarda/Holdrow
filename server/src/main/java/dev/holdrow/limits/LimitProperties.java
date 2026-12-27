package dev.holdrow.limits;

import dev.holdrow.domain.RateLimit;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How many requests one client may send.
 *
 * @param address for each network address. Many people can share one
 * @param customer for each customer
 */
@ConfigurationProperties("holdrow.limits")
record LimitProperties(RateLimit address, RateLimit customer) {}
