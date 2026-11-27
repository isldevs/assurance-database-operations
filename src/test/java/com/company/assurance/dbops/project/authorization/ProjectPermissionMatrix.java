package com.company.assurance.dbops.project.authorization;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.params.provider.Arguments;

import static com.company.assurance.dbops.project.authorization.ProjectPermission.CONNECTION_TEST;
import static com.company.assurance.dbops.project.authorization.ProjectPermission.DATASOURCE_MANAGE;
import static com.company.assurance.dbops.project.authorization.ProjectPermission.ENVIRONMENT_MANAGE;
import static com.company.assurance.dbops.project.authorization.ProjectPermission.MEMBER_MANAGE;
import static com.company.assurance.dbops.project.authorization.ProjectPermission.PROJECT_READ;

public final class ProjectPermissionMatrix {

    private static final Map<ProjectRole, Set<ProjectPermission>> EXPECTED = Map.of(ProjectRole.PROJECT_ADMIN,
                                                                                    Set.of(PROJECT_READ,
                                                                                           ENVIRONMENT_MANAGE,
                                                                                           DATASOURCE_MANAGE,
                                                                                           CONNECTION_TEST,
                                                                                           MEMBER_MANAGE),
                                                                                    ProjectRole.DBA,
                                                                                    Set.of(PROJECT_READ, DATASOURCE_MANAGE, CONNECTION_TEST),
                                                                                    ProjectRole.OPERATOR,
                                                                                    Set.of(PROJECT_READ, CONNECTION_TEST),
                                                                                    ProjectRole.VIEWER,
                                                                                    Set.of(PROJECT_READ));

    private ProjectPermissionMatrix() {
    }

    public static Set<ProjectPermission> expectedPermissions(ProjectRole role) {

        var permissions = EXPECTED.get(role);

        if (permissions == null) {
            throw new IllegalArgumentException("Role is missing from test permission matrix: " + role);
        }

        return permissions;
    }

    public static boolean isAllowed(ProjectRole role,
                                    ProjectPermission permission) {

        return expectedPermissions(role).contains(permission);
    }

    public static Stream<Arguments> permissionCases() {

        return Arrays.stream(ProjectRole.values())
                .flatMap(role -> Arrays.stream(ProjectPermission.values())
                        .map(permission -> Arguments.of(role, permission, isAllowed(role, permission))));
    }
}
