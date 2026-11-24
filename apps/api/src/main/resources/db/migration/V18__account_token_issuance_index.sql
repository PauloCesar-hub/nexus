-- The cooldown includes used and pending tokens, so the pending-only index cannot serve it.
CREATE INDEX idx_user_tokens_issuance ON user_tokens (user_id, purpose, created_at);
