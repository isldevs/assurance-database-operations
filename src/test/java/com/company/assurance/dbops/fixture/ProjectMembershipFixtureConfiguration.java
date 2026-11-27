package com.company.assurance.dbops.fixture;

import java.time.Clock;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.repository.ProjectRepository;

@TestConfiguration(proxyBeanMethods = false)
@Profile("test")
public class ProjectMembershipFixtureConfiguration {

    @Bean
    ProjectMembershipTestFixture projectMembershipTestFixture(ProjectRepository projectRepository,
                                                              ProjectMemberRepository memberRepository,
                                                              JdbcClient jdbcClient,
                                                              Clock clock) {

        return new ProjectMembershipTestFixture(projectRepository,
                                                memberRepository,
                                                jdbcClient,
                                                clock);
    }
}
