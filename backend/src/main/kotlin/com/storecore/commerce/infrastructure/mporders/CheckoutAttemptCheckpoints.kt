package com.storecore.commerce.infrastructure.mporders

import org.springframework.stereotype.Component

enum class CheckoutAttemptCheckpoint { AFTER_PRECHECK, AFTER_CACHED_READ }

fun interface CheckoutAttemptCheckpoints {
    fun reached(point: CheckoutAttemptCheckpoint)
}

@Component
@ConditionalOnMpOrdersAdapter
class NoOpCheckoutAttemptCheckpoints : CheckoutAttemptCheckpoints {
    override fun reached(point: CheckoutAttemptCheckpoint) = Unit
}
