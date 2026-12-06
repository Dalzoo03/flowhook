ALTER TABLE public.delivery_attempts DROP CONSTRAINT delivery_attempts_outcome_check;
ALTER TABLE public.delivery_attempts ADD CONSTRAINT delivery_attempts_outcome_check
    CHECK (outcome IN ('UNKNOWN', 'SUCCESS', 'HTTP_ERROR', 'TIMEOUT', 'NETWORK_ERROR', 'URL_BLOCKED', 'KEY_UNAVAILABLE'));

-- Register a non-secret verifier before a node may claim jobs for a protection key.
CREATE TABLE public.signing_protection_keys (
    id TEXT PRIMARY KEY CHECK (id ~ '^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$'),
    fingerprint BYTEA NOT NULL CHECK (octet_length(fingerprint) = 32)
);
