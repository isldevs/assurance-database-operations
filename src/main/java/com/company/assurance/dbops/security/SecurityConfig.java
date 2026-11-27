package com.company.assurance.dbops.security;

import java.util.Arrays;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

import com.company.assurance.dbops.security.oauth2.OAuth2AuthenticationEntryPoint;

@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    private final CustomAuthenticationEntryPoint authenticationEntryPoint;
    private final CustomAccessDeniedHandler accessDeniedHandler;

    @Autowired
    public SecurityConfig(CustomAuthenticationEntryPoint authenticationEntryPoint,
                          CustomAccessDeniedHandler accessDeniedHandler) {
        this.authenticationEntryPoint = authenticationEntryPoint;
        this.accessDeniedHandler = accessDeniedHandler;
    }

    @Bean
    ApplicationRunner securityProfileGuard(Environment environment) {
        return args -> {
            long activeSecurityProfiles = Arrays.stream(environment.getActiveProfiles())
                    .filter(profile -> profile.equals("local") || profile.equals("test") || profile.equals("oauth2"))
                    .count();

            if (activeSecurityProfiles > 1) {
                throw new IllegalStateException("Conflicting security profiles");
            }
        };
    }

    @Bean
    @Profile("local & !test & !oauth2")
    SecurityFilterChain localSecurityFilterChain(HttpSecurity http) {
        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex.authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .authorizeHttpRequests(auth -> auth.requestMatchers("/actuator/health", "/actuator/info")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/projects")
                        .hasAuthority("PROJECT_CREATE")
                        .anyRequest()
                        .authenticated())
                .httpBasic(basic -> basic.authenticationEntryPoint(authenticationEntryPoint));

        return http.build();
    }

    @Bean
    @Profile("local & !test & !oauth2")
    PasswordEncoder localPasswordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    @Profile("local & !test & !oauth2")
    UserDetailsService localUserDetailsService(@Value("${dbops.security.local.username}") String username,
                                               @Value("${dbops.security.local.password}") String password,
                                               PasswordEncoder passwordEncoder) {

        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new IllegalStateException("Local authentication credentials are required");
        }

        return new InMemoryUserDetailsManager(User.withUsername(username)
                .password(passwordEncoder.encode(password))
                .authorities("PROJECT_CREATE", "DATASOURCE_CATALOG_MANAGE")
                .build());
    }

    @Bean
    @Profile("test & !local & !oauth2")
    SecurityFilterChain testSecurityFilterChain(HttpSecurity http) {

        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex.authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .authorizeHttpRequests(auth -> auth.requestMatchers(HttpMethod.POST, "/api/v1/projects")
                        .hasAuthority("PROJECT_CREATE")
                        .anyRequest()
                        .authenticated());

        return http.build();
    }

    /*
     * TODO: Validate the target user against the existing service before creating
     * project membership.
     *
     * Requirements: - Resolve an immutable user identifier, scoped by issuer. -
     * Confirm the account exists, is active, and is eligible for access. - Reject
     * unknown, disabled, or ineligible identities. - Fail closed when service
     * validation is required but unavailable. - Never log credentials, access
     * tokens, or sensitive IAM responses.
     *
     * Target user IDs are not currently verified against enterprise IAM. Production
     * deployment must not permit unverified membership creation.
     */

    @Bean
    @Profile("oauth2 & !local & !test")
    SecurityFilterChain oauth2SecurityFilterChain(HttpSecurity http,
                                                  JwtAuthenticationConverter jwtAuthenticationConverter,
                                                  OAuth2AuthenticationEntryPoint oauth2AuthenticationEntryPoint) {

        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .exceptionHandling(ex -> ex.authenticationEntryPoint(oauth2AuthenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .authorizeHttpRequests(auth -> auth.requestMatchers("/actuator/health", "/actuator/info")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/projects")
                        .hasAuthority("PROJECT_CREATE")
                        .anyRequest()
                        .authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2.authenticationEntryPoint(oauth2AuthenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler)
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter)));

        return http.build();
    }

    @Bean
    @Profile({"!local & !test & !oauth2", "local & test", "local & oauth2", "test & oauth2"})
    SecurityFilterChain denyAllSecurityFilterChain(HttpSecurity http) {

        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .exceptionHandling(ex -> ex.authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .authorizeHttpRequests(auth -> auth.anyRequest()
                        .denyAll());

        return http.build();
    }
}
