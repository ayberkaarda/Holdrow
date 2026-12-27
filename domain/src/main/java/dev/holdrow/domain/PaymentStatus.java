package dev.holdrow.domain;

/** What the payment provider says about a payment. Everything except {@link #PENDING} is final, unless money goes back. */
public enum PaymentStatus {
    /** Nobody knows yet how it will end. */
    PENDING,
    /** The money was taken. */
    SUCCEEDED,
    /** The money was not taken and never will be. */
    DECLINED,
    /** It was stopped before money was taken, and never will be. */
    CANCELLED,
    /** The money was taken and given back. */
    REFUNDED
}
