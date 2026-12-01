-- Oracle metadata migration.
CREATE INDEX ix_db_project_member_project_enabled_role
    ON db_project_member (project_id, enabled, role_code);
