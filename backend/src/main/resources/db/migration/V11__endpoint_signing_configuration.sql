CREATE TABLE public.endpoint_signing_configuration (
    singleton BOOLEAN PRIMARY KEY DEFAULT true CHECK (singleton),
    enabled BOOLEAN NOT NULL DEFAULT false,
    protection_key_id TEXT REFERENCES public.signing_protection_keys(id),
    CHECK (NOT enabled OR protection_key_id IS NOT NULL)
);
INSERT INTO public.endpoint_signing_configuration(singleton,enabled) VALUES(true,false);

-- A second ID for the same AES key would bypass the per-ID nonce uniqueness boundary.
ALTER TABLE public.signing_protection_keys ADD CONSTRAINT signing_protection_keys_fingerprint_unique UNIQUE(fingerprint);
