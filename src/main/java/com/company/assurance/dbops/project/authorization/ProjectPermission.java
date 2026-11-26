package com.company.assurance.dbops.project.authorization;

public enum ProjectPermission {
    PROJECT_READ, // Read project details, environments and data-sources
    ENVIRONMENT_MANAGE, // Configure project environments
    DATASOURCE_MANAGE, // Configure datasource mappings
    CONNECTION_TEST, // Retrieve credentials internally and test connections
    MEMBER_MANAGE // Manage project memberships
}
