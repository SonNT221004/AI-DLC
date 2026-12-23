-- Module Notification.

CREATE TABLE notification (
    id           uuid PRIMARY KEY,
    org_id       uuid          NOT NULL,
    recipient_id uuid          NOT NULL,
    event_id     varchar(200)  NOT NULL,
    event_type   varchar(60)   NOT NULL,
    project_id   varchar(100),
    job_id       varchar(100),
    title        varchar(300)  NOT NULL,
    body         text          NOT NULL,
    link         varchar(1000),
    created_at   timestamptz   NOT NULL,
    read_at      timestamptz,
    UNIQUE (event_id, recipient_id)
);

CREATE INDEX notification_recipient_idx ON notification (org_id, recipient_id, created_at DESC);

-- Idempotency: mỗi message RabbitMQ (theo message id = eventId) chỉ xử lý một lần.
-- Insert vào đây cùng transaction với việc tạo notification.
CREATE TABLE processed_message (
    message_id   varchar(200) PRIMARY KEY,
    processed_at timestamptz  NOT NULL
);
