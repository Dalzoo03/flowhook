CREATE TABLE public.endpoint_signing_keys (
    id UUID PRIMARY KEY,
    endpoint_id BIGINT NOT NULL REFERENCES public.endpoints(id),
    protection_key_id TEXT NOT NULL CHECK (length(btrim(protection_key_id)) > 0),
    nonce BYTEA NOT NULL CHECK (octet_length(nonce) = 12),
    ciphertext BYTEA NOT NULL CHECK (octet_length(ciphertext) = 48),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (endpoint_id, id),
    UNIQUE (protection_key_id, nonce)
);
ALTER TABLE public.endpoints ADD COLUMN current_signing_key_id UUID;
ALTER TABLE public.endpoints ADD CONSTRAINT endpoints_signing_key_fk
    FOREIGN KEY (id, current_signing_key_id) REFERENCES public.endpoint_signing_keys(endpoint_id, id);
ALTER TABLE public.deliveries ADD COLUMN signing_key_id UUID;
ALTER TABLE public.deliveries ADD CONSTRAINT deliveries_signing_key_fk
    FOREIGN KEY (endpoint_id, signing_key_id) REFERENCES public.endpoint_signing_keys(endpoint_id, id);
