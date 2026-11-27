package com.company.assurance.dbops.fixture;

import java.util.Locale;
import java.util.UUID;

public record ProjectMembershipFixture(String projectAId,
                                       String projectBId,
                                       String projectACode,
                                       String projectBCode,
                                       String adminA,
                                       String adminB,
                                       String dbaA,
                                       String dbaB,
                                       String operatorA,
                                       String operatorB,
                                       String viewerA,
                                       String viewerB,
                                       String disabledA,
                                       String nonMember) {

    public static ProjectMembershipFixture create() {

        String suffix = UUID.randomUUID()
                .toString()
                .replace("-", "")
                .substring(0, 12);

        String codeSuffix = suffix.toUpperCase(Locale.ROOT);

        return new ProjectMembershipFixture(UUID.randomUUID()
                .toString(),
                                            UUID.randomUUID()
                                                    .toString(),
                                            "TEST_A_" + codeSuffix,
                                            "TEST_B_" + codeSuffix,
                                            "admin_a_" + suffix,
                                            "admin_b_" + suffix,
                                            "dba_a_" + suffix,
                                            "dba_b_" + suffix,
                                            "operator_a_" + suffix,
                                            "operator_b_" + suffix,
                                            "viewer_a_" + suffix,
                                            "viewer_b_" + suffix,
                                            "disabled_a_" + suffix,
                                            "nonmember_" + suffix);
    }
}
