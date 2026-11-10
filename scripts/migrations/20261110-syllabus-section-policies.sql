-- Additive PostgreSQL migration. Run before deploying the new backend when schema
-- changes are managed manually. Existing documents and content are not rewritten.
BEGIN;

CREATE TABLE IF NOT EXISTS syllabus_section_policies (
    school_id varchar(64) PRIMARY KEY,
    version bigint NOT NULL,
    rules_json text NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    updated_by varchar(255) NOT NULL
);

ALTER TABLE syllabi ADD COLUMN IF NOT EXISTS section_policy_json text;

COMMIT;
