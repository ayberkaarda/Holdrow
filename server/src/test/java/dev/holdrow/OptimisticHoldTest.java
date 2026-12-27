package dev.holdrow;

import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "holdrow.holds.strategy=optimistic")
class OptimisticHoldTest extends HoldTest {}
