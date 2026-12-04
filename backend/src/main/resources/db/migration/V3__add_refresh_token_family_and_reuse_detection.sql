ALTER TABLE refresh_tokens
    ADD COLUMN family_id UUID NOT NULL DEFAULT gen_random_uuid(),
    ADD COLUMN replaced_by_token_id UUID REFERENCES refresh_tokens(id) ON DELETE SET NULL,
    ADD COLUMN revocation_reason VARCHAR(50);

CREATE INDEX idx_refresh_tokens_family
    ON refresh_tokens(family_id);
