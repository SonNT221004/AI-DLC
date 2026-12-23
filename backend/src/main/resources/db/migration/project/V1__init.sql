-- Module Project: dự án, job (một lần chạy AIDLC), lịch sử, phiên bản tài liệu.
-- org_id / created_by / requested_by tham chiếu module User / Org nhưng không có foreign key chéo schema.

CREATE TABLE project (
    id                   uuid PRIMARY KEY,
    org_id               uuid         NOT NULL,
    name                 varchar(200) NOT NULL,
    description          text,
    repo_owner           varchar(100) NOT NULL,
    repo_name            varchar(100) NOT NULL,
    base_branch          varchar(100) NOT NULL,
    confluence_space     varchar(100) NOT NULL,
    jira_project_key     varchar(50)  NOT NULL,
    declared_type        varchar(20) CHECK (declared_type IN ('GREENFIELD', 'BROWNFIELD')),
    has_ui               boolean      NOT NULL,
    modify_existing_only boolean      NOT NULL,
    has_public_api       boolean      NOT NULL,
    created_by           uuid         NOT NULL,
    created_at           timestamptz  NOT NULL,
    updated_at           timestamptz  NOT NULL,
    UNIQUE (org_id, name)
);

CREATE TABLE job (
    id                uuid PRIMARY KEY,               -- = Temporal workflowId
    project_id        uuid        NOT NULL REFERENCES project (id),
    org_id            uuid        NOT NULL,
    cycle             integer     NOT NULL,
    state             varchar(40) NOT NULL,
    phase             varchar(40) NOT NULL,
    current_step      varchar(40),
    document_revision integer     NOT NULL DEFAULT 0,
    intent            text        NOT NULL,
    input_documents   text,                           -- JSON array id trang Confluence
    requested_by      uuid        NOT NULL,
    links_json        text,                           -- JSON JobLinks lần đồng bộ gần nhất
    failure_reason    text,
    release_tag       varchar(200),
    started_at        timestamptz NOT NULL,
    ended_at          timestamptz,                    -- null = job chưa kết thúc
    last_synced_at    timestamptz,
    UNIQUE (project_id, cycle)
);

-- Mỗi dự án tối đa một job đang chạy; cycle mới chỉ bắt đầu khi job trước đã kết thúc.
CREATE UNIQUE INDEX job_one_active_per_project ON job (project_id) WHERE ended_at IS NULL;
CREATE INDEX job_org_started_idx ON job (org_id, started_at);

CREATE TABLE job_history (
    id         uuid PRIMARY KEY,
    job_id     uuid        NOT NULL REFERENCES job (id),
    at         timestamptz NOT NULL,
    kind       varchar(40) NOT NULL,
    actor      varchar(200),
    detail     text,
    dedupe_key varchar(200) UNIQUE                  -- ví dụ github:<delivery id>
);

CREATE INDEX job_history_job_idx ON job_history (job_id, at);

CREATE TABLE document_version (
    id          uuid PRIMARY KEY,
    job_id      uuid          NOT NULL REFERENCES job (id),
    step_id     varchar(20)   NOT NULL,
    unit_id     varchar(100),
    path        varchar(500)  NOT NULL,
    version     integer       NOT NULL,
    object_key  varchar(1000) NOT NULL,
    sha256      varchar(100),
    recorded_at timestamptz   NOT NULL,
    UNIQUE (job_id, path, version)
);
