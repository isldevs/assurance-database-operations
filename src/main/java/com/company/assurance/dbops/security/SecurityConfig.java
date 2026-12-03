package com.company.assurance.dbops.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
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

@EnableMethodSecurity
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    private static final String[] PUBLIC_ACTUATOR_ENDPOINTS = {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness", "/actuator/info"};

    private final CustomAuthenticationEntryPoint authenticationEntryPoint;
    private final CustomAccessDeniedHandler accessDeniedHandler;

    public SecurityConfig(CustomAuthenticationEntryPoint authenticationEntryPoint,
                          CustomAccessDeniedHandler accessDeniedHandler) {
        this.authenticationEntryPoint = authenticationEntryPoint;
        this.accessDeniedHandler = accessDeniedHandler;
    }

    @Bean
    @Profile(SecurityProfiles.BASIC_AUTH)
    SecurityFilterChain localSecurityFilterChain(HttpSecurity http) {

        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .exceptionHandling(ex -> ex.authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .authorizeHttpRequests(auth -> auth.requestMatchers(HttpMethod.GET, PUBLIC_ACTUATOR_ENDPOINTS)
                        .permitAll()
                        .requestMatchers(HttpMethod.HEAD, PUBLIC_ACTUATOR_ENDPOINTS)
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/projects")
                        .hasAuthority("PROJECT_CREATE")
                        .requestMatchers(HttpMethod.POST, "/api/v1/data-sources")
                        .hasAuthority("DATASOURCE_CATALOG_MANAGE")
                        .anyRequest()
                        .authenticated())
                .httpBasic(basic -> basic.authenticationEntryPoint(authenticationEntryPoint));

        return http.build();
    }

    @Bean
    @Profile(SecurityProfiles.BASIC_AUTH)
    PasswordEncoder localPasswordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    @Profile(SecurityProfiles.BASIC_AUTH)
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
    @Profile(SecurityProfiles.TEST_AUTH)
    SecurityFilterChain testSecurityFilterChain(HttpSecurity http) {

        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .exceptionHandling(ex -> ex.authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .authorizeHttpRequests(auth -> auth.requestMatchers(HttpMethod.POST, "/api/v1/projects")
                        .hasAuthority("PROJECT_CREATE")
                        .anyRequest()
                        .authenticated());

        return http.build();
    }

    /*
     * TODO: Validate the target user against enterprise IAM before creating
     * project membership.
     *
     * Requirements:
     * - Resolve an immutable user identifier, scoped by issuer.
     * - Confirm the account exists, is active, and is eligible for access.
     * - Reject unknown, disabled, or ineligible identities.
     * - Fail closed when required IAM validation is unavailable.
     * - Never log credentials, access tokens, or sensitive IAM responses.
     *
     * Target user IDs are not currently verified against enterprise IAM.
     * Production deployment must not permit unverified membership creation.
     */

    @Bean
    @Profile(SecurityProfiles.JWT_ENABLED)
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
                .authorizeHttpRequests(auth -> auth.requestMatchers(HttpMethod.GET, PUBLIC_ACTUATOR_ENDPOINTS)
                        .permitAll()
                        .requestMatchers(HttpMethod.HEAD, PUBLIC_ACTUATOR_ENDPOINTS)
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/projects")
                        .hasAuthority("PROJECT_CREATE")
                        .requestMatchers(HttpMethod.POST, "/api/v1/data-sources")
                        .hasAuthority("DATASOURCE_CATALOG_MANAGE")
                        .anyRequest()
                        .authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2.authenticationEntryPoint(oauth2AuthenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler)
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter)));

        return http.build();
    }

    @Bean
    @Profile(SecurityProfiles.DENY_ALL)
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
