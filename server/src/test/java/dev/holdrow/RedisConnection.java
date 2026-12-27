package dev.holdrow;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

@TestConfiguration(proxyBeanMethods = false)
class RedisConnection {

    @Bean
    DynamicPropertyRegistrar redisProperties() {
        return registry -> registry.add("spring.data.redis.url", Infrastructure.Redis::url);
    }
}
