package com.societix.notification.api;

import java.util.UUID;

import com.societix.common.api.DeliveryResult;

/**
 * An external notification channel (task 18.1; design "Notification"; Req 15.3-15.5, BR7).
 *
 * <p>Implementations report the honest outcome and must not throw for transport failures:
 * {@link DeliveryResult#NOT_CONFIGURED} when no transport is configured (nothing is sent and
 * nothing is claimed), {@link DeliveryResult#FAILED} when an attempt fails, and
 * {@link DeliveryResult#SENT} only when the message was actually handed to the transport.
 */
public interface NotificationChannel {

    ChannelType type();

    DeliveryResult deliver(UUID recipientUserId, NotificationPayload payload);
}
