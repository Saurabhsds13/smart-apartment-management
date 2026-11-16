package com.societix.notification.api;

/**
 * External notification channels (task 18.1; Req 15.3, A4). The in-application channel is implicit
 * and always used, so it is not listed here. Email is the only external channel in the MVP;
 * SMS/WhatsApp are deferred and deliberately absent so nothing can claim to use them (BR7).
 */
public enum ChannelType {
    EMAIL("email");

    private final String dbValue;

    ChannelType(String dbValue) {
        this.dbValue = dbValue;
    }

    /** The value stored in {@code notification_deliveries.channel}. */
    public String dbValue() {
        return dbValue;
    }
}
