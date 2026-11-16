-- =============================================================================
-- V12__notifications.sql - in-app notifications + external delivery log
-- (task 18.1; Req 15.1-15.5, BR7)
-- =============================================================================
--
-- (V11 is reserved for resident_associations, task 16.1.)
--
-- notifications: one row per in-application Notification addressed to ONE user inside ONE
-- Society (Req 15.1, 15.2). The row itself IS the in-app delivery: once committed, the
-- notification is delivered in-app, regardless of what happens on any external channel
-- (Req 15.5).
--
-- notification_deliveries: one row per attempt to deliver a notification through an EXTERNAL
-- channel (email in the MVP). Its status records the honest outcome:
--   * sent           - handed to a configured transport
--   * failed         - attempted through a configured channel and failed (Req 15.5)
--   * not_configured - requested but no transport is configured; nothing was sent and nothing
--                      is claimed (Req 15.4, BR7)
-- A failed or unconfigured external delivery never deletes or alters the notification.
--
-- Both tables are TENANT-OWNED and follow the V5 convention: NOT NULL society_id FK,
-- ENABLE + FORCE RLS, and the tenant_isolation policy. Runtime-role DML grants come from the
-- operational ALTER DEFAULT PRIVILEGES (infra/db-init, infra/README.md).
-- =============================================================================

CREATE TABLE notifications (
    id                UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id        UUID         NOT NULL,
    recipient_user_id UUID         NOT NULL,
    type              TEXT         NOT NULL,
    -- Title/body/data rendered by the client; summary content only, never secrets.
    payload           JSONB        NOT NULL,
    read              BOOLEAN      NOT NULL DEFAULT false,
    read_at           TIMESTAMPTZ  NULL,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_notifications PRIMARY KEY (id),
    CONSTRAINT fk_notifications_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_notifications_recipient FOREIGN KEY (recipient_user_id) REFERENCES users(id),
    -- Target for the deliveries composite FK (same-society guarantee).
    CONSTRAINT uq_notifications_society_id UNIQUE (society_id, id),
    CONSTRAINT ck_notifications_type_len CHECK (length(btrim(type)) BETWEEN 1 AND 100),
    CONSTRAINT ck_notifications_payload_object CHECK (jsonb_typeof(payload) = 'object'),
    CONSTRAINT ck_notifications_read_at CHECK (read OR read_at IS NULL)
);

-- Unread badge / filtered list (design IX).
CREATE INDEX ix_notifications_society_recipient_read
    ON notifications (society_id, recipient_user_id, read);
-- Newest-first list for one user.
CREATE INDEX ix_notifications_society_recipient_created
    ON notifications (society_id, recipient_user_id, created_at DESC);

CREATE TABLE notification_deliveries (
    id              UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id      UUID         NOT NULL,
    notification_id UUID         NOT NULL,
    channel         TEXT         NOT NULL,
    status          TEXT         NOT NULL,
    -- Short machine-readable reason for a non-sent outcome; never message content.
    detail          TEXT         NULL,
    attempted_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_notification_deliveries PRIMARY KEY (id),
    CONSTRAINT fk_notification_deliveries_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_notification_deliveries_notification_same_society
        FOREIGN KEY (society_id, notification_id) REFERENCES notifications (society_id, id) ON DELETE CASCADE,
    CONSTRAINT ck_notification_deliveries_channel CHECK (channel IN ('email')),
    CONSTRAINT ck_notification_deliveries_status CHECK (status IN ('sent', 'failed', 'not_configured')),
    CONSTRAINT ck_notification_deliveries_detail_len CHECK (detail IS NULL OR length(detail) <= 200)
);

CREATE INDEX ix_notification_deliveries_society_notification
    ON notification_deliveries (society_id, notification_id);

-- Row-Level Security (V5 convention, mandatory for every tenant-owned table).
ALTER TABLE notifications ENABLE ROW LEVEL SECURITY;
ALTER TABLE notifications FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON notifications
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);

ALTER TABLE notification_deliveries ENABLE ROW LEVEL SECURITY;
ALTER TABLE notification_deliveries FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON notification_deliveries
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
