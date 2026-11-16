package com.societix.payments.api;

/**
 * How a recorded payment was verified (task 25.1; Req 9.4, BR7). The MVP has a single value:
 * the payment was entered by hand by an authorized user. No payment is ever represented as
 * verified by a bank or a Payment_Gateway until such an integration is approved and implemented.
 */
public enum PaymentVerification {
    MANUAL
}
