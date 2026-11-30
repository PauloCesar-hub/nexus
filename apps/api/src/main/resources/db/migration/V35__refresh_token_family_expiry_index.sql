-- ADR-071: the cleanup finds the tokens of ended sessions without reading the whole table.
CREATE INDEX CONCURRENTLY idx_refresh_tokens_family_expiry ON refresh_tokens (family_expires_at);
