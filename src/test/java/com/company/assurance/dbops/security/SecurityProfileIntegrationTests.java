package com.company.assurance.dbops.security;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import com.company.assurance.dbops.common.api.CorrelationIdFilter;
import com.company.assurance.dbops.security.oauth2.OAuth2AuthenticationEntryPoint;

import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

public class SecurityProfileIntegrationTests {

    private static final String PROJECTS_URL = "/api/v1/projects";
    private static final String HEALTH_URL = "/actuator/health";
    private static final String INFO_URL = "/actuator/info";
    private static final String LIVENESS_URL = "/actuator/health/liveness";
    private static final String READINESS_URL = "/actuator/health/readiness";

    private static final String LOCAL_USERNAME = "security-profile-user";
    private static final String LOCAL_PASSWORD = "test-only-password";

    private static final String LOCAL_CHAIN = "localSecurityFilterChain";
    private static final String TEST_CHAIN = "testSecurityFilterChain";
    private static final String OAUTH2_CHAIN = "oauth2SecurityFilterChain";
    private static final String DENY_ALL_CHAIN = "denyAllSecurityFilterChain";

    private static final List<String> SUPPORTED_PROFILES = List.of("dev", "uat", "stage", "prod", "test", "oauth2-test");

    // ==================================================
    // Standalone security profile matrix
    // ==================================================

    @ParameterizedTest(name = "Security filter chain for: {0}")
    @MethodSource("securityProfileMatrix")
    void activatesExpectedSecurityFilterChain(String profile,
                                              String expectedChain) {

        try (var context = createContext(profile)) {

            executeProfileGuard(context);

            assertThat(context.getBeansOfType(SecurityFilterChain.class)).containsOnlyKeys(expectedChain);

            boolean basicAuthentication = LOCAL_CHAIN.equals(expectedChain);

            assertThat(context.containsBean("localUserDetailsService")).isEqualTo(basicAuthentication);

            assertThat(context.containsBean("localPasswordEncoder")).isEqualTo(basicAuthentication);
        }
    }

    static Stream<Arguments> securityProfileMatrix() {

        return Stream.of(Arguments.of("dev", LOCAL_CHAIN),
                         Arguments.of("uat", OAUTH2_CHAIN),
                         Arguments.of("stage", OAUTH2_CHAIN),
                         Arguments.of("prod", OAUTH2_CHAIN),
                         Arguments.of("test", TEST_CHAIN),
                         Arguments.of("oauth2-test", OAUTH2_CHAIN));
    }

    // ==================================================
    // Development Basic Authentication
    // ==================================================

    @Test
    void developmentEnablesOnlyBasicAuthentication() {

        try (var context = createContext("dev")) {

            executeProfileGuard(context);

            assertThat(hasFilter(context, LOCAL_CHAIN, BasicAuthenticationFilter.class)).isTrue();

            assertThat(hasFilter(context, LOCAL_CHAIN, BearerTokenAuthenticationFilter.class)).isFalse();

            assertThat(hasFilter(context, LOCAL_CHAIN, UsernamePasswordAuthenticationFilter.class)).isFalse();

            assertThat(context.getBeansOfType(UserDetailsService.class)).containsOnlyKeys("localUserDetailsService");

            assertThat(context.getBeansOfType(PasswordEncoder.class)).containsOnlyKeys("localPasswordEncoder");
        }
    }

    @Test
    void developmentRejectsUnauthenticatedRequest() throws Exception {

        try (var context = createContext("dev")) {

            createMockMvc(context).perform(get(PROJECTS_URL))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"dbops\""));
        }
    }

    @Test
    void developmentAcceptsValidBasicCredentials() throws Exception {

        try (var context = createContext("dev")) {

            createMockMvc(context).perform(get(PROJECTS_URL).with(httpBasic(LOCAL_USERNAME, LOCAL_PASSWORD)))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void developmentRejectsInvalidBasicCredentials() throws Exception {

        try (var context = createContext("dev")) {

            createMockMvc(context).perform(get(PROJECTS_URL).with(httpBasic(LOCAL_USERNAME, "invalid-password")))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void developmentRejectsBearerAuthentication() throws Exception {

        try (var context = createContext("dev")) {

            createMockMvc(context).perform(get(PROJECTS_URL).header(HttpHeaders.AUTHORIZATION, "Bearer invalid-token"))
                    .andExpect(status().isUnauthorized());

            verifyNoInteractions(context.getBean(JwtDecoder.class));
        }
    }

    @Test
    void developmentAllowsAuthenticatedProjectCreation() throws Exception {

        try (var context = createContext("dev")) {

            createMockMvc(context).perform(post(PROJECTS_URL).with(httpBasic(LOCAL_USERNAME, LOCAL_PASSWORD)))
                    .andExpect(status().isCreated());
        }
    }

    @ParameterizedTest(name = "DEV public endpoint: {0}")
    @ValueSource(strings = {HEALTH_URL, LIVENESS_URL, READINESS_URL, INFO_URL})
    void developmentAllowsPublicActuatorEndpoints(String endpoint) throws Exception {

        try (var context = createContext("dev")) {

            createMockMvc(context).perform(get(endpoint))
                    .andExpect(status().isOk());
        }
    }

    // ==================================================
    // Test authentication isolation
    // ==================================================

    @Test
    void testProfileDisablesExternalAuthenticationMechanisms() {

        try (var context = createContext("test")) {

            executeProfileGuard(context);

            assertThat(hasFilter(context, TEST_CHAIN, BasicAuthenticationFilter.class)).isFalse();

            assertThat(hasFilter(context, TEST_CHAIN, BearerTokenAuthenticationFilter.class)).isFalse();

            assertThat(hasFilter(context, TEST_CHAIN, UsernamePasswordAuthenticationFilter.class)).isFalse();

            assertThat(context.containsBean("localUserDetailsService")).isFalse();

            assertThat(context.containsBean("localPasswordEncoder")).isFalse();
        }
    }

    @Test
    void testProfileRejectsUnauthenticatedRequest() throws Exception {

        try (var context = createContext("test")) {

            createMockMvc(context).perform(get(PROJECTS_URL))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void testProfileRejectsBasicCredentials() throws Exception {

        try (var context = createContext("test")) {

            createMockMvc(context).perform(get(PROJECTS_URL).with(httpBasic(LOCAL_USERNAME, LOCAL_PASSWORD)))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void testProfileRejectsBearerAuthentication() throws Exception {

        try (var context = createContext("test")) {

            createMockMvc(context).perform(get(PROJECTS_URL).header(HttpHeaders.AUTHORIZATION, "Bearer invalid-token"))
                    .andExpect(status().isUnauthorized());

            verifyNoInteractions(context.getBean(JwtDecoder.class));
        }
    }

    @Test
    void testProfileAcceptsInjectedTestAuthentication() throws Exception {

        try (var context = createContext("test")) {

            createMockMvc(context).perform(get(PROJECTS_URL).with(user("test-user")))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void testProfileRequiresProjectCreateAuthority() throws Exception {

        try (var context = createContext("test")) {

            createMockMvc(context).perform(post(PROJECTS_URL).with(user("test-user")))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void testProfileAllowsProjectCreationWithRequiredAuthority() throws Exception {

        try (var context = createContext("test")) {

            createMockMvc(context).perform(post(PROJECTS_URL).with(user("test-user").authorities(new SimpleGrantedAuthority("PROJECT_CREATE"))))
                    .andExpect(status().isCreated());
        }
    }

    // ==================================================
    // JWT authentication
    // ==================================================

    @ParameterizedTest(name = "JWT authentication mechanisms: {0}")
    @ValueSource(strings = {"uat", "stage", "prod", "oauth2-test"})
    void jwtProfileEnablesOnlyBearerAuthentication(String profile) {

        try (var context = createContext(profile)) {

            executeProfileGuard(context);

            assertThat(context.getBeansOfType(SecurityFilterChain.class)).containsOnlyKeys(OAUTH2_CHAIN);

            assertThat(hasFilter(context, OAUTH2_CHAIN, BearerTokenAuthenticationFilter.class)).isTrue();

            assertThat(hasFilter(context, OAUTH2_CHAIN, BasicAuthenticationFilter.class)).isFalse();

            assertThat(hasFilter(context, OAUTH2_CHAIN, UsernamePasswordAuthenticationFilter.class)).isFalse();

            assertThat(context.containsBean("localUserDetailsService")).isFalse();

            assertThat(context.containsBean("localPasswordEncoder")).isFalse();
        }
    }

    @ParameterizedTest(name = "JWT unauthenticated request: {0}")
    @ValueSource(strings = {"uat", "stage", "prod", "oauth2-test"})
    void jwtProfileRejectsUnauthenticatedRequest(String profile) throws Exception {

        try (var context = createContext(profile)) {

            createMockMvc(context).perform(get(PROJECTS_URL))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
        }
    }

    @ParameterizedTest(name = "JWT rejects Basic Auth: {0}")
    @ValueSource(strings = {"uat", "stage", "prod", "oauth2-test"})
    void jwtProfileRejectsBasicCredentials(String profile) throws Exception {

        try (var context = createContext(profile)) {

            createMockMvc(context).perform(get(PROJECTS_URL).with(httpBasic(LOCAL_USERNAME, LOCAL_PASSWORD)))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));

            verifyNoInteractions(context.getBean(JwtDecoder.class));
        }
    }

    @ParameterizedTest(name = "JWT public actuator endpoints: {0}")
    @ValueSource(strings = {"uat", "stage", "prod", "oauth2-test"})
    void jwtProfileAllowsPublicActuatorEndpoints(String profile) throws Exception {

        try (var context = createContext(profile)) {

            var mockMvc = createMockMvc(context);

            for (String endpoint : List.of(HEALTH_URL, LIVENESS_URL, READINESS_URL, INFO_URL)) {

                mockMvc.perform(get(endpoint))
                        .andExpect(status().isOk());
            }

            verifyNoInteractions(context.getBean(JwtDecoder.class));
        }
    }

    @ParameterizedTest(name = "JWT project authorization: {0}")
    @ValueSource(strings = {"uat", "stage", "prod", "oauth2-test"})
    void jwtProfileRequiresProjectCreateAuthority(String profile) throws Exception {

        try (var context = createContext(profile)) {

            createMockMvc(context).perform(post(PROJECTS_URL).with(user("authenticated-user")))
                    .andExpect(status().isForbidden());
        }
    }

    @ParameterizedTest(name = "JWT authorized project creation: {0}")
    @ValueSource(strings = {"uat", "stage", "prod", "oauth2-test"})
    void jwtProfileAllowsProjectCreationWithRequiredAuthority(String profile) throws Exception {

        try (var context = createContext(profile)) {

            createMockMvc(context).perform(post(PROJECTS_URL).with(user("authenticated-user").authorities(new SimpleGrantedAuthority("PROJECT_CREATE"))))
                    .andExpect(status().isCreated());
        }
    }

    // ==================================================
    // Conflicting supported profiles
    // ==================================================

    @ParameterizedTest(name = "Conflicting profiles: {0}, {1}")
    @MethodSource("conflictingSupportedProfiles")
    void conflictingProfilesActivateDenyAllChain(String firstProfile,
                                                 String secondProfile) {

        try (var context = createContext(firstProfile, secondProfile)) {

            assertThat(context.getBeansOfType(SecurityFilterChain.class)).containsOnlyKeys(DENY_ALL_CHAIN);

            assertThatThrownBy(() -> executeProfileGuard(context)).isInstanceOf(IllegalStateException.class)
                    .hasMessage("Exactly one application profile must be active. Found: " + firstProfile + ", " + secondProfile);
        }
    }

    static Stream<Arguments> conflictingSupportedProfiles() {

        return IntStream.range(0, SUPPORTED_PROFILES.size())
                .boxed()
                .flatMap(first -> IntStream.range(first + 1, SUPPORTED_PROFILES.size())
                        .mapToObj(second -> Arguments.of(SUPPORTED_PROFILES.get(first), SUPPORTED_PROFILES.get(second))));
    }

    // ==================================================
    // Fail-closed security
    // ==================================================

    @ParameterizedTest(name = "{0}")
    @MethodSource("denyAllProfiles")
    void denyAllProfileDisablesAuthenticationMechanisms(String scenario,
                                                        String[] profiles) {

        try (var context = createContext(profiles)) {

            assertThat(context.getBeansOfType(SecurityFilterChain.class)).containsOnlyKeys(DENY_ALL_CHAIN);

            assertThat(hasFilter(context, DENY_ALL_CHAIN, BasicAuthenticationFilter.class)).isFalse();

            assertThat(hasFilter(context, DENY_ALL_CHAIN, BearerTokenAuthenticationFilter.class)).isFalse();

            assertThat(hasFilter(context, DENY_ALL_CHAIN, UsernamePasswordAuthenticationFilter.class)).isFalse();

            assertThat(context.containsBean("localUserDetailsService")).isFalse();

            assertThat(context.containsBean("localPasswordEncoder")).isFalse();

            assertThatThrownBy(() -> executeProfileGuard(context)).isInstanceOf(IllegalStateException.class);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("denyAllProfiles")
    void denyAllProfileRejectsAuthenticatedRequests(String scenario,
                                                    String[] profiles) throws Exception {

        try (var context = createContext(profiles)) {

            createMockMvc(context).perform(get(PROJECTS_URL).with(user("privileged-user").authorities(new SimpleGrantedAuthority("PROJECT_CREATE"),
                                                                                                      new SimpleGrantedAuthority("DATASOURCE_CATALOG_MANAGE"))))
                    .andExpect(status().isForbidden());
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("denyAllProfiles")
    void denyAllProfileRejectsUnauthenticatedRequests(String scenario,
                                                      String[] profiles) throws Exception {

        try (var context = createContext(profiles)) {

            createMockMvc(context).perform(get(PROJECTS_URL))
                    .andExpect(status().isUnauthorized());
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("denyAllProfiles")
    void denyAllProfileRejectsPublicActuatorEndpoints(String scenario,
                                                      String[] profiles) throws Exception {

        try (var context = createContext(profiles)) {

            var mockMvc = createMockMvc(context);

            for (String endpoint : List.of(HEALTH_URL, LIVENESS_URL, READINESS_URL, INFO_URL)) {

                mockMvc.perform(get(endpoint))
                        .andExpect(status().isUnauthorized());
            }
        }
    }

    static Stream<Arguments> denyAllProfiles() {

        return Stream.of(Arguments.of("No active profile", new String[]{}),
                         Arguments.of("Development and UAT", new String[]{"dev", "uat"}),
                         Arguments.of("UAT and stage", new String[]{"uat", "stage"}),
                         Arguments.of("Stage and production", new String[]{"stage", "prod"}),
                         Arguments.of("Production and test", new String[]{"prod", "test"}),
                         Arguments.of("Development and JWT test", new String[]{"dev", "oauth2-test"}),
                         Arguments.of("Both test profiles", new String[]{"test", "oauth2-test"}),
                         Arguments.of("All deployment profiles", new String[]{"dev", "uat", "stage", "prod"}),
                         Arguments.of("Legacy local profile", new String[]{"local"}),
                         Arguments.of("Legacy OAuth2 profile", new String[]{"oauth2"}),
                         Arguments.of("Legacy WSO2 profile", new String[]{"wso2"}),
                         Arguments.of("Legacy development Basic Auth", new String[]{"dev", "local"}),
                         Arguments.of("Legacy UAT WSO2", new String[]{"uat", "oauth2", "wso2"}),
                         Arguments.of("Legacy production WSO2", new String[]{"prod", "oauth2", "wso2"}),
                         Arguments.of("Unsupported SIT profile", new String[]{"sit"}),
                         Arguments.of("Unsupported production alias", new String[]{"production"}),
                         Arguments.of("Unknown auxiliary profile", new String[]{"monitoring"}));
    }

    // ==================================================
    // Unknown profile startup protection
    // ==================================================

    @ParameterizedTest(name = "Rejects unknown profile with: {0}")
    @ValueSource(strings = {"dev", "uat", "stage", "prod", "test", "oauth2-test"})
    void profileGuardRejectsUnknownAuxiliaryProfile(String profile) {

        try (var context = createContext(profile, "monitoring")) {

            assertThatThrownBy(() -> executeProfileGuard(context)).isInstanceOf(IllegalStateException.class)
                    .hasMessage("Unsupported application profiles: monitoring");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "uat", "stage", "prod", "oauth2-test"})
    void rejectsAnonymousAccessToOtherActuatorEndpoints(String profile) throws Exception {

        try (var context = createContext(profile)) {

            var mockMvc = createMockMvc(context);

            for (String endpoint : List.of("/actuator/env", "/actuator/beans", "/actuator/configprops", "/actuator/health/db")) {

                mockMvc.perform(get(endpoint))
                        .andExpect(status().isUnauthorized());
            }
        }
    }

    // ==================================================
    // Test support
    // ==================================================

    private static AnnotationConfigWebApplicationContext createContext(String... profiles) {

        var context = new AnnotationConfigWebApplicationContext();

        try {

            context.setServletContext(new MockServletContext());

            context.getEnvironment()
                    .setActiveProfiles(profiles);

            context.getEnvironment()
                    .setDefaultProfiles("default");

            context.getEnvironment()
                    .getPropertySources()
                    .addFirst(new MapPropertySource("security-profile-test-properties",
                                                    Map.of("dbops.security.local.username", LOCAL_USERNAME, "dbops.security.local.password", LOCAL_PASSWORD)));

            context.register(SecurityTestConfiguration.class);

            context.refresh();

            return context;

        } catch (RuntimeException | Error exception) {

            context.close();

            throw exception;
        }
    }

    private static MockMvc createMockMvc(AnnotationConfigWebApplicationContext context) {

        return MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new CorrelationIdFilter())
                .apply(springSecurity())
                .build();
    }

    private static void executeProfileGuard(AnnotationConfigWebApplicationContext context) {

        SecurityProfileValidator.validate(context.getEnvironment());
    }

    private static boolean hasFilter(AnnotationConfigWebApplicationContext context,
                                     String chainName,
                                     Class<?> filterType) {

        SecurityFilterChain chain = context.getBean(chainName, SecurityFilterChain.class);

        return chain.getFilters()
                .stream()
                .anyMatch(filterType::isInstance);
    }

    // ==================================================
    // Isolated test configuration
    // ==================================================

    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @Import({SecurityConfig.class, CustomAuthenticationEntryPoint.class, CustomAccessDeniedHandler.class, CustomSpringSecurityErrorResponse.class, OAuth2AuthenticationEntryPoint.class})
    static class SecurityTestConfiguration {

        @Bean
        ObjectMapper objectMapper() {

            return new ObjectMapper();
        }

        @Bean
        JwtDecoder jwtDecoder() {

            return mock(JwtDecoder.class);
        }

        @Bean
        JwtAuthenticationConverter jwtAuthenticationConverter() {

            return new JwtAuthenticationConverter();
        }

        @Bean
        SecurityProbeController securityProbeController() {

            return new SecurityProbeController();
        }
    }

    @RestController
    static class SecurityProbeController {

        @GetMapping(PROJECTS_URL)
        public Map<String, Object> getProjects() {

            return Map.of("success", true);
        }

        @PostMapping(PROJECTS_URL)
        public ResponseEntity<Map<String, Object>> createProject() {

            return ResponseEntity.status(201)
                    .body(Map.of("success", true));
        }

        @GetMapping({HEALTH_URL, LIVENESS_URL, READINESS_URL})
        public Map<String, String> health() {

            return Map.of("status", "UP");
        }

        @GetMapping(INFO_URL)
        public Map<String, String> info() {

            return Map.of("application", "security-profile-test");
        }
    }
}
