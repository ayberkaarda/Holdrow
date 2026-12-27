package dev.holdrow;

import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "holdrow.holds.strategy=optimistic")
class OptimisticCheckoutTest extends CheckoutTest {}
