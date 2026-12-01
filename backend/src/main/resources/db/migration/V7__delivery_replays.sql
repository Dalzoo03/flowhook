ALTER TABLE public.deliveries
    ADD COLUMN current_round INTEGER NOT NULL DEFAULT 1 CHECK (current_round > 0),
    ADD COLUMN round_start_attempt INTEGER NOT NULL DEFAULT 0 CHECK (round_start_attempt >= 0 AND round_start_attempt <= attempt_count),
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0);

ALTER TABLE public.delivery_attempts
    ADD COLUMN round_no INTEGER NOT NULL DEFAULT 1 CHECK (round_no > 0),
    ADD COLUMN round_attempt_no INTEGER NOT NULL DEFAULT 1 CHECK (round_attempt_no BETWEEN 1 AND 5);
UPDATE public.delivery_attempts SET round_attempt_no=attempt_no;

CREATE TABLE public.delivery_replays (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    delivery_id BIGINT NOT NULL REFERENCES public.deliveries(id),
    idempotency_key VARCHAR(128) NOT NULL,
    expected_version BIGINT NOT NULL,
    reason VARCHAR(500),
    requested_by BIGINT NOT NULL REFERENCES public.app_users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    round_no INTEGER NOT NULL,
    resulting_version BIGINT NOT NULL,
    UNIQUE(delivery_id, idempotency_key),
    UNIQUE(delivery_id, round_no)
);
