package com.company.assurance.dbops.project.authorization;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProjectRoleTests {

    @ParameterizedTest(name = "{0} has exactly its approved permissions")
    @EnumSource(ProjectRole.class)
    void permissions_matchesApprovedContract(ProjectRole role) {

        assertThat(role.permissions()).containsExactlyInAnyOrderElementsOf(ProjectPermissionMatrix.expectedPermissions(role));
    }

    @ParameterizedTest(name = "{0} / {1} / allowed={2}")
    @MethodSource("com.company.assurance.dbops.project.authorization.ProjectPermissionMatrix#permissionCases")
    void hasPermission_matchesApprovedContract(ProjectRole role,
                                               ProjectPermission permission,
                                               boolean expected) {

        assertThat(role.hasPermission(permission)).isEqualTo(expected);
    }

    @ParameterizedTest
    @EnumSource(ProjectRole.class)
    void hasPermission_nullPermission_returnsFalse(ProjectRole role) {

        assertThat(role.hasPermission(null)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(ProjectRole.class)
    void permissions_cannotBeModified(ProjectRole role) {

        assertThatThrownBy(() -> role.permissions()
                .clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void roleDefinitions_matchReviewedRoles() {

        assertThat(ProjectRole.values()).containsExactlyInAnyOrder(ProjectRole.PROJECT_ADMIN, ProjectRole.DBA, ProjectRole.OPERATOR, ProjectRole.VIEWER);
    }

    @Test
    void permissionDefinitions_matchReviewedPermissions() {

        assertThat(ProjectPermission.values()).containsExactlyInAnyOrder(ProjectPermission.PROJECT_READ,
                                                                         ProjectPermission.ENVIRONMENT_MANAGE,
                                                                         ProjectPermission.DATASOURCE_MANAGE,
                                                                         ProjectPermission.CONNECTION_TEST,
                                                                         ProjectPermission.MEMBER_MANAGE);
    }
}
