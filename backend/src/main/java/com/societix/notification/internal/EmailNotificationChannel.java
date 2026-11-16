package com.societix.notification.internal;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.societix.common.api.DeliveryResult;
import com.societix.common.api.EmailMessage;
import com.societix.common.api.EmailSender;
import com.societix.identity.api.UserContactLookup;
import com.societix.notification.api.ChannelType;
import com.societix.notification.api.NotificationChannel;
import com.societix.notification.api.NotificationPayload;

/**
 * Email delivery of a notification via the shared {@link EmailSender} (task 18.1; Req 15.3-15.5,
 * A4). Reports the sender's honest outcome: with no transport configured the sender returns
 * NOT_CONFIGURED and nothing is claimed (Req 15.4, BR7). A recipient without a verified address is a
 * FAILED delivery, never a fake send.
 */
@Component
class EmailNotificationChannel implements NotificationChannel {

    private final EmailSender emailSender;
    private final UserContactLookup contacts;

    EmailNotificationChannel(EmailSender emailSender, UserContactLookup contacts) {
        this.emailSender = emailSender;
        this.contacts = contacts;
    }

    @Override
    public ChannelType type() {
        return ChannelType.EMAIL;
    }

    @Override
    public DeliveryResult deliver(UUID recipientUserId, NotificationPayload payload) {
        Optional<String> to = contacts.verifiedEmail(recipientUserId);
        if (to.isEmpty()) {
            return DeliveryResult.FAILED;
        }
        String body = payload.body() == null || payload.body().isBlank() ? payload.title() : payload.body();
        return emailSender.send(new EmailMessage(to.get(), payload.title(), body));
    }
}
