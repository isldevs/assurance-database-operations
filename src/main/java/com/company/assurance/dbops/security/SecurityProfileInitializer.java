package com.company.assurance.dbops.security;

import org.jspecify.annotations.NonNull;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.core.env.Profiles;

public final class SecurityProfileInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext>, Ordered {

    @Override
    public void initialize(@NonNull ConfigurableApplicationContext applicationContext) {

        var environment = applicationContext.getEnvironment();

        SecurityProfileValidator.validate(environment);

        boolean migrationProfileActive = environment.acceptsProfiles(Profiles.of(SecurityProfiles.METADATA_MIGRATION));

        if (migrationProfileActive && !(applicationContext instanceof AnnotationConfigApplicationContext)) {

            throw new IllegalStateException("Metadata migration requires a non-web application context");
        }
    }

    @Override
    public int getOrder() {

        return Ordered.LOWEST_PRECEDENCE;
    }
}
