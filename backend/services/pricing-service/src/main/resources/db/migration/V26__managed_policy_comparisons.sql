-- Keep transient sign-off evidence separate from immutable policy contents.
CREATE TABLE managed_policy_comparisons (
    revision_id BIGINT PRIMARY KEY REFERENCES managed_policy_revisions(id),
    tenant_id TEXT NOT NULL,
    token VARCHAR(36) NOT NULL,
    baseline TEXT NOT NULL,
    completed_at TIMESTAMPTZ
);
