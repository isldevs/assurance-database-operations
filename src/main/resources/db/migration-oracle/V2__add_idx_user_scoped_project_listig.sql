-- Oracle metadata migration.
CREATE INDEX idx_db_project_member_user_enabled_project
    ON db_project_member (user_id, enabled, project_id);
