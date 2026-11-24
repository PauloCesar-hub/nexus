-- ROADMAP 3.2 / ADR-021: users who sign in through an external OIDC provider.
-- A person is identified by (issuer, subject) - never by e-mail, which can
-- change or be re-assigned at the provider.
CREATE TABLE external_identities (
    id         UUID PRIMARY KEY,
    user_id    UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    issuer     VARCHAR(255) NOT NULL,
    subject    VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_external_identities_issuer_subject UNIQUE (issuer, subject)
);

CREATE INDEX idx_external_identities_user ON external_identities (user_id);
