package com.societix.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationException;
import com.societix.common.api.DeliveryResult;
import com.societix.common.api.EmailSender;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;
import com.societix.identity.api.UserContactLookup;
import com.societix.notification.api.ChannelType;
import com.societix.notification.api.NotificationChannel;
import com.societix.notification.api.NotificationPayload;
import com.societix.notification.api.NotificationView;
import com.societix.tenancy.api.TenantContext;

/**
 * In-app notifications and honest external delivery (task 18.1; Req 15.1-15.5, BR7). Uses stateful
 * in-memory repositories that honour the society/recipient arguments exactly as the real queries do.
 */
@DisplayName("NotificationServiceImpl")
class NotificationServiceImplTest {

    private static final UUID SOCIETY_A = UUID.randomUUID();
    private static final UUID SOCIETY_B = UUID.randomUUID();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2025-01-15T10:00:00Z"), ZoneOffset.UTC);

    private final Map<UUID, Notification> store = new LinkedHashMap<>();
    private final List<NotificationDelivery> deliveryStore = new ArrayList<>();
    private final NotificationRepository notifications = mock(NotificationRepository.class);
    private final NotificationDeliveryRepository deliveries = mock(NotificationDeliveryRepository.class);
    private Actor actor;

    NotificationServiceImplTest() {
        lenient().when(notifications.save(any(Notification.class))).thenAnswer(i -> {
            Notification n = i.getArgument(0);
            store.put(n.getId(), n);
            return n;
        });
        lenient().when(notifications.findBySocietyIdAndRecipientUserId(any(), any(), any(Pageable.class)))
                .thenAnswer(i -> page(n -> n.getSocietyId().equals(i.getArgument(0))
                        && n.getRecipientUserId().equals(i.getArgument(1)), i.getArgument(2)));
        lenient().when(notifications.findBySocietyIdAndRecipientUserIdAndRead(any(), any(), anyBoolean(), any(Pageable.class)))
                .thenAnswer(i -> page(n -> n.getSocietyId().equals(i.getArgument(0))
                        && n.getRecipientUserId().equals(i.getArgument(1))
                        && n.isRead() == (boolean) i.getArgument(2), i.getArgument(3)));
        lenient().when(notifications.findBySocietyIdAndIdAndRecipientUserId(any(), any(), any())).thenAnswer(i ->
                Optional.ofNullable(store.get((UUID) i.getArgument(1)))
                        .filter(n -> n.getSocietyId().equals(i.getArgument(0))
                                && n.getRecipientUserId().equals(i.getArgument(2))));
        lenient().when(notifications.countBySocietyIdAndRecipientUserIdAndReadFalse(any(), any())).thenAnswer(i ->
                store.values().stream().filter(n -> n.getSocietyId().equals(i.getArgument(0))
                        && n.getRecipientUserId().equals(i.getArgument(1)) && !n.isRead()).count());
        lenient().when(notifications.markAllRead(any(), any(), any())).thenAnswer(i -> (int) store.values().stream()
                .filter(n -> n.getSocietyId().equals(i.getArgument(0))
                        && n.getRecipientUserId().equals(i.getArgument(1)))
                .filter(n -> n.markRead(i.getArgument(2))).count());
        lenient().when(deliveries.save(any(NotificationDelivery.class))).thenAnswer(i -> {
            deliveryStore.add(i.getArgument(0));
            return i.getArgument(0);
        });
    }

    private PageImpl<Notification> page(Predicate<Notification> filter, Pageable pageable) {
        List<Notification> rows = store.values().stream().filter(filter)
                .sorted(Comparator.comparing(Notification::getCreatedAt).reversed()).toList();
        return new PageImpl<>(rows, pageable, rows.size());
    }

    private NotificationServiceImpl service(NotificationChannel... channels) {
        TenantContext tenant = mock(TenantContext.class);
        lenient().when(tenant.currentSocietyId()).thenAnswer(i -> actor.societyId().orElseThrow());
        return new NotificationServiceImpl(notifications, deliveries, () -> { }, tenant, () -> actor,
                List.of(channels), TransactionOperations.withoutTransaction(), new ObjectMapper(), CLOCK);
    }

    private UUID actingAs(UUID userId) {
        actor = new Actor(userId, Set.of(MembershipRole.OWNER), Optional.of(SOCIETY_A), Set.of(), false);
        return userId;
    }

    private static NotificationChannel email(DeliveryResult result) {
        return new NotificationChannel() {
            @Override
            public ChannelType type() {
                return ChannelType.EMAIL;
            }

            @Override
            public DeliveryResult deliver(UUID recipientUserId, NotificationPayload payload) {
                return result;
            }
        };
    }

    private static NotificationPayload payload() {
        return new NotificationPayload("ANNOUNCEMENT_PUBLISHED", "Water cut", "No water 2-4 pm",
                Map.of("announcementId", "a-1"));
    }

    // ------------------------------------------------------------------ create

    @Test
    @DisplayName("creates an unread in-app notification for the recipient in the current society (Req 15.1)")
    void createsInApp() {
        actingAs(UUID.randomUUID());
        UUID recipient = UUID.randomUUID();
        UUID id = service().createInApp(recipient, SOCIETY_A, payload());

        Notification n = store.get(id);
        assertThat(n.getSocietyId()).isEqualTo(SOCIETY_A);
        assertThat(n.getRecipientUserId()).isEqualTo(recipient);
        assertThat(n.getType()).isEqualTo("ANNOUNCEMENT_PUBLISHED");
        assertThat(n.isRead()).isFalse();
        assertThat(n.getCreatedAt()).isEqualTo(OffsetDateTime.now(CLOCK));
        assertThat(deliveryStore).isEmpty();
    }

    @Test
    @DisplayName("refuses a society other than the current Tenant_Context, creating nothing")
    void foreignSocietyRejected() {
        actingAs(UUID.randomUUID());
        assertThatThrownBy(() -> service().createInApp(UUID.randomUUID(), SOCIETY_B, payload()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(store).isEmpty();
    }

    @Test
    @DisplayName("rejects a blank or over-long title")
    void payloadValidated() {
        actingAs(UUID.randomUUID());
        NotificationServiceImpl svc = service();
        assertThatThrownBy(() -> svc.createInApp(UUID.randomUUID(), SOCIETY_A, NotificationPayload.of("T", "  ", null)))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> svc.createInApp(UUID.randomUUID(), SOCIETY_A,
                NotificationPayload.of("T", "x".repeat(201), null))).isInstanceOf(ValidationException.class);
        assertThat(store).isEmpty();
    }

    // ------------------------------------------------------------------ external channels

    @Test
    @DisplayName("a configured channel that sends is recorded as sent (Req 15.3)")
    void sentRecorded() {
        actingAs(UUID.randomUUID());
        UUID id = service(email(DeliveryResult.SENT))
                .createInApp(UUID.randomUUID(), SOCIETY_A, payload(), Set.of(ChannelType.EMAIL));

        assertThat(deliveryStore).singleElement().satisfies(d -> {
            assertThat(d.getNotificationId()).isEqualTo(id);
            assertThat(d.getSocietyId()).isEqualTo(SOCIETY_A);
            assertThat(d.getChannel()).isEqualTo("email");
            assertThat(d.getStatus()).isEqualTo("sent");
        });
    }

    @Test
    @DisplayName("an unconfigured transport is recorded as not_configured, never sent (Req 15.4, BR7)")
    void notConfiguredNeverClaimed() {
        actingAs(UUID.randomUUID());
        UUID id = service(email(DeliveryResult.NOT_CONFIGURED))
                .createInApp(UUID.randomUUID(), SOCIETY_A, payload(), Set.of(ChannelType.EMAIL));

        assertThat(store).containsKey(id);
        assertThat(deliveryStore).singleElement()
                .satisfies(d -> assertThat(d.getStatus()).isEqualTo("not_configured"));
    }

    @Test
    @DisplayName("a requested channel with no implementation is recorded as not_configured")
    void missingChannelNotClaimed() {
        actingAs(UUID.randomUUID());
        UUID id = service().createInApp(UUID.randomUUID(), SOCIETY_A, payload(), Set.of(ChannelType.EMAIL));

        assertThat(store).containsKey(id);
        assertThat(deliveryStore).singleElement()
                .satisfies(d -> assertThat(d.getStatus()).isEqualTo("not_configured"));
    }

    @Test
    @DisplayName("a failing channel is recorded as failed and the in-app notification is kept (Req 15.5)")
    void failureKeepsInApp() {
        actingAs(UUID.randomUUID());
        NotificationChannel throwing = new NotificationChannel() {
            @Override
            public ChannelType type() {
                return ChannelType.EMAIL;
            }

            @Override
            public DeliveryResult deliver(UUID recipientUserId, NotificationPayload payload) {
                throw new IllegalStateException("smtp down");
            }
        };
        UUID id = service(throwing).createInApp(UUID.randomUUID(), SOCIETY_A, payload(), Set.of(ChannelType.EMAIL));

        assertThat(store.get(id).isRead()).isFalse();
        assertThat(deliveryStore).singleElement().satisfies(d -> assertThat(d.getStatus()).isEqualTo("failed"));

        UUID other = service(email(DeliveryResult.FAILED))
                .createInApp(UUID.randomUUID(), SOCIETY_A, payload(), Set.of(ChannelType.EMAIL));
        assertThat(store).containsKey(other);
        assertThat(deliveryStore).extracting(NotificationDelivery::getStatus).containsExactly("failed", "failed");
    }

    @Test
    @DisplayName("failing to record the delivery outcome does not throw and keeps the in-app notification (Req 15.5)")
    void deliveryRecordFailureKeepsInApp() {
        actingAs(UUID.randomUUID());
        doThrow(new IllegalStateException("db down")).when(deliveries).save(any(NotificationDelivery.class));

        UUID id = service(email(DeliveryResult.SENT))
                .createInApp(UUID.randomUUID(), SOCIETY_A, payload(), Set.of(ChannelType.EMAIL));

        assertThat(store).containsKey(id);
        assertThat(store.get(id).isRead()).isFalse();
        assertThat(deliveryStore).isEmpty();
    }

    @Test
    @DisplayName("external delivery waits for commit and is skipped on rollback")
    void externalDeliveryDeferredUntilCommit() {
        actingAs(UUID.randomUUID());
        AtomicInteger sends = new AtomicInteger();
        NotificationChannel counting = new NotificationChannel() {
            @Override
            public ChannelType type() {
                return ChannelType.EMAIL;
            }

            @Override
            public DeliveryResult deliver(UUID recipientUserId, NotificationPayload payload) {
                sends.incrementAndGet();
                return DeliveryResult.SENT;
            }
        };
        NotificationServiceImpl svc = service(counting);

        // Committed transaction: nothing is sent until afterCommit fires.
        TransactionSynchronizationManager.initSynchronization();
        try {
            UUID id = svc.createInApp(UUID.randomUUID(), SOCIETY_A, payload(), Set.of(ChannelType.EMAIL));
            assertThat(store).containsKey(id);
            assertThat(sends).hasValue(0);
            assertThat(deliveryStore).isEmpty();

            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            syncs.forEach(TransactionSynchronization::afterCommit);
            syncs.forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_COMMITTED));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
        assertThat(sends).hasValue(1);
        assertThat(deliveryStore).singleElement().satisfies(d -> assertThat(d.getStatus()).isEqualTo("sent"));

        // Rolled-back transaction: nothing is sent and no delivery is recorded.
        TransactionSynchronizationManager.initSynchronization();
        try {
            svc.createInApp(UUID.randomUUID(), SOCIETY_A, payload(), Set.of(ChannelType.EMAIL));
            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
        assertThat(sends).hasValue(1);
        assertThat(deliveryStore).hasSize(1);
    }

    // ------------------------------------------------------------------ read side

    @Test
    @DisplayName("the list shows only the signed-in user's notifications, with read state (Req 15.2)")
    void listOnlyOwn() {
        UUID me = actingAs(UUID.randomUUID());
        UUID someoneElse = UUID.randomUUID();
        NotificationServiceImpl svc = service();
        UUID mine = svc.createInApp(me, SOCIETY_A, payload());
        svc.createInApp(someoneElse, SOCIETY_A, payload());
        store.put(UUID.randomUUID(), new Notification(SOCIETY_B, me, "X", "{\"title\":\"t\"}", OffsetDateTime.now(CLOCK)));

        List<NotificationView> page = svc.listMine(null, 0, 20).content();
        assertThat(page).singleElement().satisfies(v -> {
            assertThat(v.id()).isEqualTo(mine);
            assertThat(v.title()).isEqualTo("Water cut");
            assertThat(v.body()).isEqualTo("No water 2-4 pm");
            assertThat(v.data()).containsEntry("announcementId", "a-1");
            assertThat(v.read()).isFalse();
        });
        assertThat(svc.countMyUnread()).isEqualTo(1);
    }

    @Test
    @DisplayName("marking read flips state; another user's notification is not-found and unchanged")
    void markRead() {
        UUID me = actingAs(UUID.randomUUID());
        NotificationServiceImpl svc = service();
        UUID mine = svc.createInApp(me, SOCIETY_A, payload());
        UUID theirs = svc.createInApp(UUID.randomUUID(), SOCIETY_A, payload());

        NotificationView v = svc.markRead(mine);
        assertThat(v.read()).isTrue();
        assertThat(v.readAt()).isEqualTo(OffsetDateTime.now(CLOCK));
        assertThat(svc.listMine(false, 0, 20).content()).isEmpty();
        assertThat(svc.listMine(true, 0, 20).content()).extracting(NotificationView::id).containsExactly(mine);

        assertThatThrownBy(() -> svc.markRead(theirs)).isInstanceOf(NotFoundException.class);
        assertThat(store.get(theirs).isRead()).isFalse();
    }

    @Test
    @DisplayName("mark-all-read affects only the signed-in user's notifications")
    void markAllRead() {
        UUID me = actingAs(UUID.randomUUID());
        NotificationServiceImpl svc = service();
        svc.createInApp(me, SOCIETY_A, payload());
        svc.createInApp(me, SOCIETY_A, payload());
        UUID theirs = svc.createInApp(UUID.randomUUID(), SOCIETY_A, payload());

        assertThat(svc.markAllRead()).isEqualTo(2);
        assertThat(svc.countMyUnread()).isZero();
        assertThat(store.get(theirs).isRead()).isFalse();
    }

    @Test
    @DisplayName("a platform-scope actor without a society cannot read notifications")
    void platformScopeDenied() {
        actor = new Actor(UUID.randomUUID(), Set.of(), Optional.empty(), Set.of(), true);
        NotificationServiceImpl svc = service();
        assertThatThrownBy(() -> svc.listMine(null, 0, 20)).isInstanceOf(AuthorizationException.class);
    }

    // ------------------------------------------------------------------ email channel

    @Test
    @DisplayName("email channel: no verified address is a failed delivery and nothing is sent")
    void emailWithoutVerifiedAddress() {
        EmailSender sender = mock(EmailSender.class);
        UserContactLookup contacts = mock(UserContactLookup.class);
        when(contacts.verifiedEmail(any())).thenReturn(Optional.empty());

        DeliveryResult r = new EmailNotificationChannel(sender, contacts).deliver(UUID.randomUUID(), payload());
        assertThat(r).isEqualTo(DeliveryResult.FAILED);
        verify(sender, never()).send(any());
    }

    @Test
    @DisplayName("email channel: reports the sender's honest outcome")
    void emailReportsSenderOutcome() {
        UserContactLookup contacts = mock(UserContactLookup.class);
        when(contacts.verifiedEmail(any())).thenReturn(Optional.of("resident@example.test"));
        EmailSender unconfigured = m -> DeliveryResult.NOT_CONFIGURED;
        EmailSender working = m -> DeliveryResult.SENT;

        assertThat(new EmailNotificationChannel(unconfigured, contacts).deliver(UUID.randomUUID(), payload()))
                .isEqualTo(DeliveryResult.NOT_CONFIGURED);
        assertThat(new EmailNotificationChannel(working, contacts).deliver(UUID.randomUUID(), payload()))
                .isEqualTo(DeliveryResult.SENT);
    }
}
