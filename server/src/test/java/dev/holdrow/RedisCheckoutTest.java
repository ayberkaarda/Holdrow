package dev.holdrow;

import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

@Import(RedisConnection.class)
@TestPropertySource(properties = "holdrow.holds.strategy=redis")
class RedisCheckoutTest extends CheckoutTest {}
