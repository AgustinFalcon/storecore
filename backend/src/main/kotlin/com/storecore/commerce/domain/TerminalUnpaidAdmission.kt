package com.storecore.commerce.domain

import java.math.BigDecimal
import java.util.UUID

/** Durable CREATE/SEARCH owner persisted on an attempt before remote I/O. */
enum class RemoteWorkKind {
    CREATE,
    SEARCH;

    companion object {
        fun fromWire(value: String?): RemoteWorkKind? = when (value) {
            null -> null
            "CREATE" -> CREATE
            "SEARCH" -> SEARCH
            else -> null
        }
    }
}

data class RemoteWorkOwner(val kind: RemoteWorkKind, val id: UUID)

/**
 * Closed translation of `error_sanitized` for terminal-unpaid admission.
 * Known recovery reasons keep their disposition; the recover in-flight marker is distinct;
 * anything else is unknown wire.
 */
sealed interface AttemptRemoteDiagnostic {
    data object None : AttemptRemoteDiagnostic
    data object InFlightMarker : AttemptRemoteDiagnostic
    data class KnownRetryable(val reason: RecoveryReason) : AttemptRemoteDiagnostic
    data class KnownQuarantine(val reason: RecoveryReason) : AttemptRemoteDiagnostic
    data object Unknown : AttemptRemoteDiagnostic

    companion object {
        fun fromWire(raw: String?): AttemptRemoteDiagnostic = when {
            raw == null -> None
            raw == RecoverSearchMarker.IN_FLIGHT.wire -> InFlightMarker
            else -> {
                val reason = RecoveryReason.entries.firstOrNull { it.name == raw }
                when {
                    reason == null -> Unknown
                    reason.disposition == RecoveryDisposition.RETRYABLE -> KnownRetryable(reason)
                    else -> KnownQuarantine(reason)
                }
            }
        }
    }
}

/** Strict official paid-amount evidence for REJECT/CANCEL terminal unpaid. */
sealed interface OfficialPaidAmount {
    data class Explicit(val amount: BigDecimal) : OfficialPaidAmount {
        init {
            require(amount.signum() >= 0) { "PAID_AMOUNT_NEGATIVE" }
        }
    }

    data object Missing : OfficialPaidAmount
    data object Invalid : OfficialPaidAmount

    fun isExactZero(): Boolean = this is Explicit && amount.compareTo(BigDecimal.ZERO) == 0

    companion object {
        fun decode(primary: BigDecimal?, alternate: BigDecimal?, primaryPresent: Boolean, alternatePresent: Boolean): OfficialPaidAmount {
            if (!primaryPresent && !alternatePresent) return Missing
            if (primaryPresent && alternatePresent) {
                if (primary == null || alternate == null) return Invalid
                if (primary.compareTo(alternate) != 0) return Invalid
                return runCatching { Explicit(primary) }.getOrElse { Invalid }
            }
            val value = if (primaryPresent) primary else alternate
            return if (value == null) Invalid else runCatching { Explicit(value) }.getOrElse { Invalid }
        }
    }
}

data class TerminalUnpaidAttemptView(
    val id: Long,
    val state: CheckoutAttemptState,
    val owner: RemoteWorkOwner?,
    val diagnostic: AttemptRemoteDiagnostic,
    /**
     * For `SUPERSEDED` / `TERMINAL_UNPAID_VERIFIED`: true only when the caller loaded a durable
     * unpaid commercial application whose `provider_order_id` matches the attempt and whose
     * confirmed amount is exactly zero. Absent or mismatched evidence stays unsettled.
     */
    val settledEvidenceCoherent: Boolean = false,
)

data class TerminalUnpaidFinance(
    val paymentStatus: PaymentStatus,
    val contradictoryAccreditedTransaction: Boolean,
)

sealed interface TerminalUnpaidAdmission {
    data object Admit : TerminalUnpaidAdmission
    /** Target already terminal; resolve from durable commercial application with zero effect rewrites. */
    data object Replay : TerminalUnpaidAdmission
    data class Retryable(val code: String) : TerminalUnpaidAdmission
    data class Conflict(val code: String) : TerminalUnpaidAdmission
}

/**
 * Pure terminal-unpaid admission for E34-A2.
 * Does not perform I/O; callers lock every attempt before asking.
 */
object TerminalUnpaidAdmissionPolicy {
    fun decide(
        target: TerminalUnpaidAttemptView,
        siblings: List<TerminalUnpaidAttemptView>,
        paid: OfficialPaidAmount,
        finance: TerminalUnpaidFinance,
        history: OrderCommercialHistory,
    ): TerminalUnpaidAdmission {
        val historyConflict = MpOrderCommercialConflictPolicy.forTerminateUnpaid(history)
        if (historyConflict != OrderCommercialConflict.None) {
            return TerminalUnpaidAdmission.Conflict("ORDER_COMMERCIAL_CONFLICT")
        }
        if (!paid.isExactZero()) {
            return when (paid) {
                is OfficialPaidAmount.Explicit -> TerminalUnpaidAdmission.Conflict("PAID_AMOUNT_NOT_ZERO")
                OfficialPaidAmount.Missing -> TerminalUnpaidAdmission.Conflict("PAID_AMOUNT_MISSING")
                OfficialPaidAmount.Invalid -> TerminalUnpaidAdmission.Conflict("PAID_AMOUNT_INVALID")
            }
        }
        when (finance.paymentStatus) {
            PaymentStatus.APPROVED, PaymentStatus.REFUNDED, PaymentStatus.UNKNOWN ->
                return TerminalUnpaidAdmission.Conflict("LOCAL_PAYMENT_BLOCKS_TERMINAL")
            else -> Unit
        }
        if (finance.contradictoryAccreditedTransaction) {
            return TerminalUnpaidAdmission.Conflict("LOCAL_TX_BLOCKS_TERMINAL")
        }

        when (val targetDecision = classifyAttempt(target, isTarget = true)) {
            is TerminalUnpaidAdmission.Admit, TerminalUnpaidAdmission.Replay -> Unit
            else -> return targetDecision
        }
        for (sibling in siblings) {
            when (val siblingDecision = classifyAttempt(sibling, isTarget = false)) {
                is TerminalUnpaidAdmission.Admit -> Unit
                else -> return siblingDecision
            }
        }
        return classifyAttempt(target, isTarget = true)
    }

    private fun classifyAttempt(attempt: TerminalUnpaidAttemptView, isTarget: Boolean): TerminalUnpaidAdmission {
        if (attempt.owner != null) {
            return TerminalUnpaidAdmission.Retryable("REMOTE_WORK_OWNER_LIVE")
        }
        when (attempt.diagnostic) {
            AttemptRemoteDiagnostic.InFlightMarker -> return TerminalUnpaidAdmission.Retryable("RECOVER_SEARCH_IN_FLIGHT")
            AttemptRemoteDiagnostic.Unknown -> return TerminalUnpaidAdmission.Conflict("REMOTE_DIAGNOSTIC_UNKNOWN")
            is AttemptRemoteDiagnostic.KnownRetryable ->
                if (attempt.state == CheckoutAttemptState.RECOVERY_REQUIRED) {
                    return TerminalUnpaidAdmission.Retryable(attempt.diagnostic.reason.name)
                }
            is AttemptRemoteDiagnostic.KnownQuarantine ->
                if (attempt.state == CheckoutAttemptState.QUARANTINED || attempt.state == CheckoutAttemptState.RECOVERY_REQUIRED) {
                    return TerminalUnpaidAdmission.Conflict(attempt.diagnostic.reason.name)
                }
            AttemptRemoteDiagnostic.None -> Unit
        }
        return when (attempt.state) {
            CheckoutAttemptState.CREATED, CheckoutAttemptState.POSTING ->
                TerminalUnpaidAdmission.Retryable("ATTEMPT_STILL_OPEN")
            CheckoutAttemptState.RECOVERY_REQUIRED ->
                TerminalUnpaidAdmission.Retryable("ATTEMPT_RECOVERY_REQUIRED")
            CheckoutAttemptState.READY_FOR_REDIRECT, CheckoutAttemptState.AWAITING_RESULT ->
                if (isTarget) TerminalUnpaidAdmission.Admit
                else TerminalUnpaidAdmission.Retryable("SIBLING_AWAITING_RESULT")
            CheckoutAttemptState.ACCREDITED ->
                TerminalUnpaidAdmission.Conflict("ATTEMPT_ACCREDITED")
            CheckoutAttemptState.QUARANTINED, CheckoutAttemptState.UNKNOWN ->
                TerminalUnpaidAdmission.Conflict("ATTEMPT_UNSETTLED")
            CheckoutAttemptState.SUPERSEDED ->
                when {
                    isTarget -> TerminalUnpaidAdmission.Conflict("ATTEMPT_SUPERSEDED")
                    attempt.settledEvidenceCoherent -> TerminalUnpaidAdmission.Admit
                    else -> TerminalUnpaidAdmission.Conflict("SIBLING_SUPERSEDED_UNSETTLED")
                }
            CheckoutAttemptState.TERMINAL_UNPAID_VERIFIED ->
                when {
                    isTarget && attempt.settledEvidenceCoherent -> TerminalUnpaidAdmission.Replay
                    isTarget -> TerminalUnpaidAdmission.Conflict("TERMINAL_WITHOUT_APPLICATION")
                    attempt.settledEvidenceCoherent -> TerminalUnpaidAdmission.Admit
                    else -> TerminalUnpaidAdmission.Conflict("SIBLING_TERMINAL_UNSETTLED")
                }
        }
    }
}
