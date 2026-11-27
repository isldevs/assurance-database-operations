package com.company.assurance.dbops.fixture;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class ProjectMembershipFixtureDataTests {

    private static final String PROJECT_CODE_PATTERN = "[A-Z][A-Z0-9_]{0,63}";

    @Test
    void create_generatesUniqueProjectIds() {

        var first = ProjectMembershipFixture.create();
        var second = ProjectMembershipFixture.create();

        assertThat(new String[]{first.projectAId(), first.projectBId(), second.projectAId(), second.projectBId()}).doesNotHaveDuplicates()
                .doesNotContainNull()
                .allSatisfy(id -> assertThat(UUID.fromString(id)).isNotNull());
    }

    @Test
    void create_generatesUniqueProjectCodes() {

        var first = ProjectMembershipFixture.create();
        var second = ProjectMembershipFixture.create();

        assertThat(new String[]{first.projectACode(), first.projectBCode(), second.projectACode(), second.projectBCode()}).doesNotHaveDuplicates()
                .doesNotContainNull();
    }

    @Test
    void create_generatesDistinctUserIdentities() {

        var fixture = ProjectMembershipFixture.create();

        assertThat(new String[]{fixture.adminA(), fixture.adminB(), fixture.dbaA(), fixture.dbaB(), fixture.operatorA(), fixture.operatorB(), fixture
                .viewerA(), fixture.viewerB(), fixture.disabledA(), fixture.nonMember()}).doesNotHaveDuplicates()
                .doesNotContainNull()
                .allSatisfy(userId -> assertThat(userId).isNotBlank());
    }

    @Test
    void create_generatesValidProjectCodeFormat() {

        var fixture = ProjectMembershipFixture.create();

        assertThat(fixture.projectACode()).matches(PROJECT_CODE_PATTERN);

        assertThat(fixture.projectBCode()).matches(PROJECT_CODE_PATTERN);
    }
}
