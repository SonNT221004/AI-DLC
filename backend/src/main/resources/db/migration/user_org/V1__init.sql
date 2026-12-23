-- Module User / Org. Chỉ module userorg đọc/ghi schema này.

CREATE TABLE org (
    id         uuid PRIMARY KEY,
    name       varchar(200) NOT NULL,
    created_at timestamptz  NOT NULL
);

CREATE TABLE app_user (
    id            uuid PRIMARY KEY,
    email         varchar(320) NOT NULL UNIQUE,  -- luôn lưu chữ thường
    display_name  varchar(200) NOT NULL,
    password_hash varchar(100) NOT NULL,
    created_at    timestamptz  NOT NULL
);

CREATE TABLE membership (
    org_id     uuid        NOT NULL REFERENCES org (id) ON DELETE CASCADE,
    user_id    uuid        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    role       varchar(20) NOT NULL CHECK (role IN ('ADMIN', 'MEMBER', 'REVIEWER')),
    created_at timestamptz NOT NULL,
    PRIMARY KEY (org_id, user_id)
);

CREATE INDEX membership_user_idx ON membership (user_id);

-- Hạn mức theo org: chỗ để sau này nối usage metering (token, thời gian GPU) của LLM gateway.
CREATE TABLE org_quota (
    org_id                uuid PRIMARY KEY REFERENCES org (id) ON DELETE CASCADE,
    max_active_jobs       integer     NOT NULL CHECK (max_active_jobs >= 0),
    max_jobs_per_month    integer     NOT NULL CHECK (max_jobs_per_month >= 0),
    gpu_minutes_per_month integer CHECK (gpu_minutes_per_month >= 0),  -- null = không giới hạn
    updated_at            timestamptz NOT NULL
);
