package dev.holdrow.holds;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

@Configuration(proxyBeanMethods = false)
class HoldConfiguration {

    enum Strategy {
        PESSIMISTIC,
        OPTIMISTIC,
        REDIS
    }

    /**
     * Instances with different strategies sell no seat twice. But one with Redis does not hear what the others give back,
     * and refuses it for three seconds.
     */
    @Bean
    @Primary
    HoldStrategy strategy(
            @Value("${holdrow.holds.strategy}") Strategy strategy,
            PessimisticHolds pessimistic,
            OptimisticHolds optimistic,
            RedisHolds redis) {
        return switch (strategy) {
            case PESSIMISTIC -> pessimistic;
            case OPTIMISTIC -> optimistic;
            case REDIS -> redis;
        };
    }
}
