package com.societix.notification.internal;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.CurrentActor;
import com.societix.common.api.DeliveryResult;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.common.api.ValidationException;
import com.societix.notification.api.ChannelType;
import com.societix.notification.api.NotificationChannel;
import com.societix.notification.api.NotificationPayload;
import com.societix.notification.api.NotificationService;
import com.societix.notification.api.NotificationView;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link NotificationService} (task 18.1; Req 15.1-15.5, BR7).
 *
 * <p><strong>In-app first.</strong> {@link #createInApp} persists the notification in the caller's
 * transaction, so it commits atomically with the triggering event (Req 15.1). The committed row is
 * the in-app delivery and is never removed because of an external-channel problem (Req 15.5).
 *
 * <p><strong>External channels after commit.</strong> Requested external deliveries run only after
 * the surrounding transaction commits (nothing is sent for a rolled-back event, and no transport
 * call holds a database transaction open). Each outcome is recorded in its own transaction in
 * {@code notification_deliveries}: {@code sent}, {@code failed}, or {@code not_configured} when no
 * channel/transport is configured. A channel is never reported as delivered unless it actually sent
 * (Req 15.4, BR7), and a channel error is recorded as failed rather than propagated.
 *
 * <p><strong>Reading.</strong> Read operations arm tenant isolation, resolve the actor, and then
 * query by (society, recipient = actor), so a user only ever sees their own notifications (Req 15.2).
 */
@Service
class NotificationServiceImpl implements NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationServiceImpl.class);
    private static final String NOT_FOUND = "The requested resource was not found.";
    private static final int MAX_DATA_ENTRIES = 20;
    private static final int MAX_DATA_KEY = 50;
    private static final int MAX_DATA_VALUE = 500;
    private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() { };

    private final NotificationRepository notifications;
    private final NotificationDeliveryRepository deliveries;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final Map<ChannelType, NotificationChannel> channels;
    private final TransactionOperations deliveryTransaction;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    NotificationServiceImpl(
            NotificationRepository notifications,
            NotificationDeliveryRepository deliveries,
            TenantDataScope tenantDataScope,
            TenantContext tenantContext,
            CurrentActor currentActor,
            List<NotificationChannel> channels,
            PlatformTransactionManager transactionManager,
            ObjectMapper objectMapper,
            Clock clock) {
        this(notifications, deliveries, tenantDataScope, tenantContext, currentActor, channels,
                requiresNew(transactionManager), objectMapper, clock);
    }

    NotificationServiceImpl(
            NotificationRepository notifications,
            NotificationDeliveryRepository deliveries,
            TenantDataScope tenantDataScope,
            TenantContext tenantContext,
            CurrentActor currentActor,
            List<NotificationChannel> channels,
            TransactionOperations deliveryTransaction,
            ObjectMapper objectMapper,
            Clock clock) {
        this.notifications = notifications;
        this.deliveries = deliveries;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
        this.currentActor = currentActor;
        this.channels = new EnumMap<>(ChannelType.class);
        for (NotificationChannel c : channels) {
            this.channels.putIfAbsent(c.type(), c);
        }
        this.deliveryTransaction = deliveryTransaction;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    private static TransactionOperations requiresNew(PlatformTransactionManager tm) {
        TransactionTemplate t = new TransactionTemplate(tm);
        t.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return t;
    }

    // ------------------------------------------------------------------ create

    @Override
    @Transactional
    public UUID createInApp(UUID recipientUserId, UUID societyId, NotificationPayload payload) {
        return createInApp(recipientUserId, societyId, payload, Set.of());
    }

    @Override
    @Transactional
    public UUID createInApp(UUID recipientUserId, UUID societyId, NotificationPayload payload,
                            Set<ChannelType> externalChannels) {
        tenantDataScope.activate();
        UUID current = tenantContext.currentSocietyId();
        if (societyId == null || !societyId.equals(current)) {
            // Society must be the server-derived Tenant_Context, never a foreign one (Req 1.2, BR1).
            throw new IllegalArgumentException("Notification society must be the current Tenant_Context");
        }
        if (recipientUserId == null) {
            throw new ValidationException("recipientUserId", "required", "A recipient is required.");
        }
        if (payload == null) {
            throw new ValidationException("payload", "required", "A notification payload is required.");
        }
        String type = requireText("type", payload.type(), NotificationPayload.MAX_TYPE);
        String title = requireText("title", payload.title(), NotificationPayload.MAX_TITLE);
        String body = optionalText("body", payload.body(), NotificationPayload.MAX_BODY);
        validateData(payload.data());

        Notification n = new Notification(current, recipientUserId, type,
                payloadJson(title, body, payload.data()), now());
        notifications.save(n);

        Set<ChannelType> requested = externalChannels == null || externalChannels.isEmpty()
                ? Set.of() : EnumSet.copyOf(externalChannels);
        if (!requested.isEmpty()) {
            NotificationPayload clean = new NotificationPayload(type, title, body, payload.data());
            afterCommit(() -> deliverExternally(n.getId(), current, recipientUserId, clean, requested));
        }
        return n.getId();
    }

    private void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    /** Attempts each channel and records its honest outcome; never throws (Req 15.5). */
    void deliverExternally(UUID notificationId, UUID societyId, UUID recipientUserId,
                           NotificationPayload payload, Set<ChannelType> requested) {
        for (ChannelType type : requested) {
            NotificationChannel channel = channels.get(type);
            String status;
            String detail = null;
            if (channel == null) {
                status = NotificationDelivery.NOT_CONFIGURED;
                detail = "channel-not-implemented";
            } else {
                DeliveryResult result;
                try {
                    // Own transaction: we may be in afterCommit, where the original one is finished.
                    result = deliveryTransaction.execute(tx -> channel.deliver(recipientUserId, payload));
                } catch (RuntimeException e) {
                    log.warn("External notification delivery via {} failed: {}", type, e.getClass().getSimpleName());
                    result = DeliveryResult.FAILED;
                    detail = "channel-error";
                }
                status = NotificationDelivery.statusOf(result);
            }
            recordDelivery(notificationId, societyId, type, status, detail);
        }
    }

    private void recordDelivery(UUID notificationId, UUID societyId, ChannelType type, String status, String detail) {
        try {
            deliveryTransaction.executeWithoutResult(tx -> {
                tenantDataScope.activate();
                deliveries.save(new NotificationDelivery(societyId, notificationId, type, status, detail, now()));
            });
        } catch (RuntimeException e) {
            // The in-app notification is already committed and stays delivered (Req 15.5).
            log.error("Could not record {} delivery outcome '{}' for a notification", type, status, e);
        }
    }

    // ------------------------------------------------------------------ read

    @Override
    @Transactional(readOnly = true)
    public PageResponse<NotificationView> listMine(Boolean read, int page, int size) {
        Scope s = enter();
        PageRequest pageable = PageRequest.of(PageQuery.normalizePage(page), PageQuery.clampSize(size),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        Page<Notification> result = read == null
                ? notifications.findBySocietyIdAndRecipientUserId(s.societyId(), s.userId(), pageable)
                : notifications.findBySocietyIdAndRecipientUserIdAndRead(s.societyId(), s.userId(), read, pageable);
        List<NotificationView> views = result.getContent().stream().map(this::toView).toList();
        return PageResponse.of(views, result.getNumber(), result.getSize(), result.getTotalElements());
    }

    @Override
    @Transactional(readOnly = true)
    public long countMyUnread() {
        Scope s = enter();
        return notifications.countBySocietyIdAndRecipientUserIdAndReadFalse(s.societyId(), s.userId());
    }

    @Override
    @Transactional
    public NotificationView markRead(UUID notificationId) {
        Scope s = enter();
        if (notificationId == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        Notification n = notifications.findBySocietyIdAndIdAndRecipientUserId(s.societyId(), notificationId, s.userId())
                .orElseThrow(() -> new NotFoundException(NOT_FOUND));
        if (n.markRead(now())) {
            notifications.save(n);
        }
        return toView(n);
    }

    @Override
    @Transactional
    public int markAllRead() {
        Scope s = enter();
        return notifications.markAllRead(s.societyId(), s.userId(), now());
    }

    // ------------------------------------------------------------------ helpers

    private record Scope(UUID societyId, UUID userId) {
    }

    /** Arms isolation and requires an authenticated member of the current Society. */
    private Scope enter() {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        if (actor.societyId().isEmpty() || actor.userId() == null) {
            throw new AuthorizationException();
        }
        return new Scope(tenantContext.currentSocietyId(), actor.userId());
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock);
    }

    private String payloadJson(String title, String body, Map<String, String> data) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", title);
        m.put("body", body);
        m.put("data", data);
        try {
            return objectMapper.writeValueAsString(m);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize notification payload", e);
        }
    }

    private NotificationView toView(Notification n) {
        Map<String, Object> p;
        try {
            p = objectMapper.readValue(n.getPayload(), JSON_OBJECT);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored notification payload is not valid JSON", e);
        }
        Map<String, String> data = new LinkedHashMap<>();
        if (p.get("data") instanceof Map<?, ?> raw) {
            raw.forEach((k, v) -> {
                if (k != null && v != null) {
                    data.put(k.toString(), v.toString());
                }
            });
        }
        return new NotificationView(n.getId(), n.getType(), asString(p.get("title")), asString(p.get("body")),
                Map.copyOf(data), n.isRead(), n.getCreatedAt(), n.getReadAt());
    }

    private static String asString(Object o) {
        return o == null ? null : o.toString();
    }

    private static void validateData(Map<String, String> data) {
        if (data.size() > MAX_DATA_ENTRIES) {
            throw new ValidationException("data", "size", "At most " + MAX_DATA_ENTRIES + " data entries are allowed.");
        }
        data.forEach((k, v) -> {
            if (k.isBlank() || k.length() > MAX_DATA_KEY || v.length() > MAX_DATA_VALUE) {
                throw new ValidationException("data", "length", "Data keys or values are too long.");
            }
        });
    }

    private static String requireText(String field, String value, int max) {
        String v = trimToNull(value);
        if (v == null || v.length() > max) {
            throw new ValidationException(field, "length", "Must be between 1 and " + max + " characters.");
        }
        return v;
    }

    private static String optionalText(String field, String value, int max) {
        String v = trimToNull(value);
        if (v != null && v.length() > max) {
            throw new ValidationException(field, "length", "Must be at most " + max + " characters.");
        }
        return v;
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
