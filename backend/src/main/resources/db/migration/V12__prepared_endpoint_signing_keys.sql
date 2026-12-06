ALTER TABLE public.endpoints ADD COLUMN prepared_signing_key_id UUID;
ALTER TABLE public.endpoints ADD CONSTRAINT endpoints_prepared_signing_key_fk
    FOREIGN KEY (id,prepared_signing_key_id) REFERENCES public.endpoint_signing_keys(endpoint_id,id);
ALTER TABLE public.endpoints ADD CONSTRAINT endpoints_distinct_prepared_key
    CHECK (prepared_signing_key_id IS NULL OR prepared_signing_key_id IS DISTINCT FROM current_signing_key_id);

-- Keep cutover closed during a rolling upgrade, even if B1 issuance is already enabled.
ALTER TABLE public.endpoint_signing_configuration ADD COLUMN cutover_enabled BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE public.endpoint_signing_configuration ADD CONSTRAINT endpoint_cutover_requires_issuance
    CHECK (NOT cutover_enabled OR enabled);
