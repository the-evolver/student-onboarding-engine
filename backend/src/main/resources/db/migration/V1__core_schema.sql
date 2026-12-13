-- Core schema for the onboarding engine. All timestamps are UTC (timestamptz).

create table cro (
    id          uuid primary key,
    name        text not null,
    phone       text,
    email       text,
    created_at  timestamptz not null
);

create table parent (
    id          uuid primary key,
    name        text not null,
    phone       text,
    email       text,
    created_at  timestamptz not null
);

-- A student exists as PROSPECT before enrollment. enrollment_code is the stable identity
-- shared by trial and payment flows (siblings may share a parent phone, so never key on that).
create table student (
    id                uuid primary key,
    enrollment_code   text not null unique,
    name              text not null,
    parent_id         uuid not null references parent(id),
    cro_id            uuid not null references cro(id),
    student_phone     text,
    stage             text not null default 'PROSPECT'
                      check (stage in ('PROSPECT','WAITING_PARENT_FORM','WAITING_FIRST_LOGIN','QUESTIONNAIRE','ACTIVE')),
    stage_entered_at  timestamptz,
    paused_at         timestamptz,
    first_login_at    timestamptz,
    onboarded_at      timestamptz,
    apk_code          text unique,       -- opaque id used in the tracked APK download link
    login_id          text not null unique,
    password_hash     text not null,
    created_at        timestamptz not null,
    version           int not null default 0
);
create index student_stage_idx on student(stage);

create table enrollment (
    id                 uuid primary key,
    student_id         uuid not null references student(id),
    program_key        text not null,
    source             text not null check (source in ('PAYMENT','TRIAL')),
    source_reference   text not null,
    payment_reference  text,
    paid_at            timestamptz,
    created_at         timestamptz not null,
    unique (student_id, program_key)
);

-- Idempotency ledger for webhooks and admin trial grants.
create table inbound_event (
    id            uuid primary key,
    source        text not null,
    event_id      text not null,
    payload_hash  text not null,
    student_id    uuid references student(id),
    enrollment_id uuid references enrollment(id),
    outcome       text not null,
    received_at   timestamptz not null,
    unique (source, event_id)
);

create table stage_history (
    id              bigserial primary key,
    student_id      uuid not null references student(id),
    previous_stage  text,
    new_stage       text not null,
    reason          text not null,
    occurred_at     timestamptz not null
);
create index stage_history_student_idx on stage_history(student_id, occurred_at);

-- Only the SHA-256 hash is used for lookup. token_ciphertext (AES-GCM) lets the dispatcher
-- rebuild the *current* link at send time; it is never returned by general APIs.
create table onboarding_token (
    id                uuid primary key,
    student_id        uuid not null references student(id),
    token_hash        text not null unique,
    token_ciphertext  text not null,
    expires_at        timestamptz not null,
    consumed_at       timestamptz,
    revoked_at        timestamptz,
    created_at        timestamptz not null
);
create unique index onboarding_token_one_live_per_student
    on onboarding_token(student_id) where consumed_at is null and revoked_at is null;

create table parent_submission (
    id            uuid primary key,
    student_id    uuid not null unique references student(id),
    payload       jsonb not null,
    submitted_at  timestamptz not null
);

-- Versioned policy (intervals, quiet hours, channel order, templates, APK URL).
create table policy_version (
    version     int primary key,
    policy      jsonb not null,
    created_by  text not null,
    created_at  timestamptz not null
);

-- Durable job queue. kind: ROUND (invitation/reminder round), ESCALATION, LOG_CHECK.
-- round 0 = initial send for the stage; 1..N = reminder rounds.
create table scheduled_job (
    id              uuid primary key,
    student_id      uuid not null references student(id),
    stage           text not null,
    kind            text not null,
    round           int not null default 0,
    logical_key     text not null unique,
    anchor_at       timestamptz,          -- when the preceding round began dispatch
    nominal_due_at  timestamptz not null, -- due time before quiet-hours adjustment
    due_at          timestamptz not null, -- effective due time
    status          text not null check (status in ('PENDING','RUNNING','DONE','CANCELLED','FAILED')),
    lease_owner     text,
    lease_until     timestamptz,
    attempts        int not null default 0,
    last_error      text,
    policy_version  int not null,
    payload         jsonb not null default '{}'::jsonb,
    outcome         text,
    created_at      timestamptz not null,
    updated_at      timestamptz not null
);
create index scheduled_job_due_idx on scheduled_job(status, due_at);
create index scheduled_job_student_idx on scheduled_job(student_id);

-- Notification intents = the outbox. One row per logical message (recipient x channel x round).
create table notification (
    id                   uuid primary key,
    job_id               uuid references scheduled_job(id),
    student_id           uuid not null references student(id),
    stage                text not null,
    purpose              text not null,
    recipient_role       text not null check (recipient_role in ('PARENT','STUDENT','CRO')),
    channel              text not null check (channel in ('SMS','WHATSAPP','EMAIL')),
    destination          text not null,
    rendered_body        text not null,   -- snapshot at dispatch; secret links are redacted
    link_kind            text,            -- ONBOARDING_LINK / APK_LINK: substituted at send time
    logical_key          text not null unique,
    manual               boolean not null default false,
    pause_override       boolean not null default false,
    fallback_of          uuid references notification(id),
    status               text not null check (status in
                         ('QUEUED','DEFERRED','SENDING','ACCEPTED','DELIVERED','RETRYABLE_FAILURE',
                          'PERMANENT_FAILURE','UNKNOWN','CANCELLED','SKIPPED')),
    due_at               timestamptz not null,
    lease_owner          text,
    lease_until          timestamptz,
    attempts             int not null default 0,
    provider_message_id  text,
    created_at           timestamptz not null,
    sent_at              timestamptz,
    delivered_at         timestamptz,
    last_error           text,
    status_note          text
);
create index notification_due_idx on notification(status, due_at);
create index notification_student_idx on notification(student_id, created_at);

create table notification_attempt (
    id                  bigserial primary key,
    notification_id     uuid not null references notification(id),
    attempt_no          int not null,
    attempted_at        timestamptz not null,
    result              text not null,
    error_code          text,
    provider_reference  text,
    unique (notification_id, attempt_no)
);

create table attention_item (
    id           uuid primary key,
    student_id   uuid not null references student(id),
    type         text not null,
    related_key  text not null,
    details      jsonb not null,
    opened_at    timestamptz not null,
    resolved_at  timestamptz,
    resolved_by  text,
    resolution   text
);
-- One unresolved item per (student, type, related thing).
create unique index attention_open_dedup on attention_item(student_id, type, related_key) where resolved_at is null;

create table audit_log (
    id          bigserial primary key,
    actor       text not null,
    action      text not null,
    target      text,
    reason      text,
    details     jsonb,
    occurred_at timestamptz not null
);

create table demo_clock (
    id                 int primary key check (id = 1),
    enabled            boolean not null,
    simulated_instant  timestamptz not null,
    updated_at         timestamptz not null
);

create table admin_user (
    username       text primary key,
    password_hash  text not null,
    role           text not null
);

create table student_session (
    token_hash  text primary key,
    student_id  uuid not null references student(id),
    created_at  timestamptz not null,
    expires_at  timestamptz not null
);

-- Questionnaire: definitions are immutable once published; sessions pin a version.
create table question_version (
    id            serial primary key,
    status        text not null check (status in ('DRAFT','PUBLISHED','RETIRED')),
    definition    jsonb not null,
    created_at    timestamptz not null,
    published_at  timestamptz,
    published_by  text
);
create unique index question_version_one_draft on question_version(status) where status = 'DRAFT';
create unique index question_version_one_published on question_version(status) where status = 'PUBLISHED';

create table questionnaire_session (
    id            uuid primary key,
    student_id    uuid not null unique references student(id),
    version_id    int not null references question_version(id),
    status        text not null check (status in ('IN_PROGRESS','COMPLETED')),
    started_at    timestamptz not null,
    completed_at  timestamptz
);

create table questionnaire_answer (
    id           bigserial primary key,
    session_id   uuid not null references questionnaire_session(id),
    question_id  text not null,
    value        text not null,
    answered_at  timestamptz not null,
    unique (session_id, question_id)
);

-- Activity events: APK link clicks, first-launch telemetry (neither advances the lifecycle).
create table activity_event (
    id           bigserial primary key,
    student_id   uuid not null references student(id),
    type         text not null,
    occurred_at  timestamptz not null,
    details      jsonb
);

-- ---- Mock provider's own durable state (stands in for the external SMS/WhatsApp/email vendor) ----
create table mock_provider_message (
    idempotency_key      text primary key,
    provider_message_id  text not null unique,
    channel              text not null,
    destination          text not null,
    body                 text not null,
    status               text not null,  -- ACCEPTED, DELIVERED, BOUNCED
    accepted_at          timestamptz not null,
    delivered_at         timestamptz
);

create table mock_failure_rule (
    id           uuid primary key,
    destination  text not null,       -- exact destination or '*'
    channel      text,                -- null = any channel
    mode         text not null check (mode in ('TRANSIENT','INVALID_DESTINATION','BOUNCE','TIMEOUT_AFTER_ACCEPT')),
    remaining    int,  -- null = unlimited
    created_at   timestamptz not null
);

-- ---- Engagement (stage 6 slice): daily study log ----
create table study_log (
    id            bigserial primary key,
    student_id    uuid not null references student(id),
    log_date      date not null,          -- calendar date in the policy timezone (IST)
    submitted_at  timestamptz not null,
    unique (student_id, log_date)
);
