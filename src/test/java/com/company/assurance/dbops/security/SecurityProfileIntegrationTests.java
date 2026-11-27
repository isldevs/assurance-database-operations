package com.company.assurance.dbops.security;

import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.MapPropertySource;
import org.springframework.http.HttpHeaders;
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

    private static final String LOCAL_USERNAME = "security-profile-user";
    private static final String LOCAL_PASSWORD = "test-only-password";

    private static final String LOCAL_CHAIN = "localSecurityFilterChain";
    private static final String TEST_CHAIN = "testSecurityFilterChain";
    private static final String OAUTH2_CHAIN = "oauth2SecurityFilterChain";
    private static final String DENY_ALL_CHAIN = "denyAllSecurityFilterChain";

    // ==================================================
    // Security profile matrix
    // ==================================================

    @ParameterizedTest(name = "{0}")
    @MethodSource("securityProfileMatrix")
    void activatesExpectedSecurityFilterChain(String scenario,
                                              String[] profiles,
                                              String expectedChain,
                                              boolean conflicting) throws Exception {

        try (var context = createContext(profiles)) {

            assertThat(context.getBeansOfType(SecurityFilterChain.class)).containsOnlyKeys(expectedChain);

            if (conflicting) {

                assertThatThrownBy(() -> executeProfileGuard(context)).isInstanceOf(IllegalStateException.class)
                        .hasMessage("Conflicting security profiles");

            } else {

                executeProfileGuard(context);
            }
        }
    }

    static Stream<Arguments> securityProfileMatrix() {

        return Stream.of(Arguments.of("SP01 - No security profile", new String[]{}, DENY_ALL_CHAIN, false),
                         Arguments.of("SP02 - Local only", new String[]{"local"}, LOCAL_CHAIN, false),
                         Arguments.of("SP03 - Test only", new String[]{"test"}, TEST_CHAIN, false),
                         Arguments.of("SP04 - OAuth2 only", new String[]{"oauth2"}, OAUTH2_CHAIN, false),
                         Arguments.of("SP05 - Local and test", new String[]{"local", "test"}, DENY_ALL_CHAIN, true),
                         Arguments.of("SP06 - Local and OAuth2", new String[]{"local", "oauth2"}, DENY_ALL_CHAIN, true),
                         Arguments.of("SP07 - Test and OAuth2", new String[]{"test", "oauth2"}, DENY_ALL_CHAIN, true),
                         Arguments.of("SP08 - All security profiles", new String[]{"local", "test", "oauth2"}, DENY_ALL_CHAIN, true),
                         Arguments.of("SP09 - Auxiliary OAuth2 test profile only", new String[]{"oauth2-test"}, DENY_ALL_CHAIN, false),
                         Arguments.of("SP10 - OAuth2 with auxiliary test profile", new String[]{"oauth2", "oauth2-test"}, OAUTH2_CHAIN, false),
                         Arguments.of("SP11 - Unknown deployment profile", new String[]{"production"}, DENY_ALL_CHAIN, false));
    }

    // ==================================================
    // Local security profile
    // ==================================================

    @Test
    void localProfileEnablesBasicAuthentication() throws Exception {

        try (var context = createContext("local")) {

            assertThat(hasFilter(context, LOCAL_CHAIN, BasicAuthenticationFilter.class)).isTrue();

            assertThat(hasFilter(context, LOCAL_CHAIN, BearerTokenAuthenticationFilter.class)).isFalse();

            assertThat(context.getBeansOfType(UserDetailsService.class)).containsOnlyKeys("localUserDetailsService");

            assertThat(context.getBeansOfType(PasswordEncoder.class)).containsOnlyKeys("localPasswordEncoder");
        }
    }

    @Test
    void localProfileRejectsUnauthenticatedRequest() throws Exception {

        try (var context = createContext("local")) {

            createMockMvc(context).perform(get(PROJECTS_URL))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"dbops\""));
        }
    }

    @Test
    void localProfileAcceptsValidBasicCredentials() throws Exception {

        try (var context = createContext("local")) {

            createMockMvc(context).perform(get(PROJECTS_URL).with(httpBasic(LOCAL_USERNAME, LOCAL_PASSWORD)))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void localProfileRejectsInvalidBasicCredentials() throws Exception {

        try (var context = createContext("local")) {

            createMockMvc(context).perform(get(PROJECTS_URL).with(httpBasic(LOCAL_USERNAME, "invalid-password")))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void localProfileAllowsAuthenticatedProjectCreation() throws Exception {

        try (var context = createContext("local")) {

            createMockMvc(context).perform(post(PROJECTS_URL).with(httpBasic(LOCAL_USERNAME, LOCAL_PASSWORD)))
                    .andExpect(status().isCreated());
        }
    }

    @Test
    void localProfileAllowsPublicHealthEndpoint() throws Exception {

        try (var context = createContext("local")) {

            createMockMvc(context).perform(get(HEALTH_URL))
                    .andExpect(status().isOk());
        }
    }

    // ==================================================
    // Test security profile
    // ==================================================

    @Test
    void testProfileDoesNotEnableBasicOrBearerAuthentication() {

        try (var context = createContext("test")) {

            assertThat(hasFilter(context, TEST_CHAIN, BasicAuthenticationFilter.class)).isFalse();

            assertThat(hasFilter(context, TEST_CHAIN, BearerTokenAuthenticationFilter.class)).isFalse();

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
    void testProfileAcceptsTestAuthentication() throws Exception {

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
    // OAuth2 security profile
    // ==================================================

    @Test
    void oauth2ProfileEnablesOnlyBearerAuthentication() {

        try (var context = createContext("oauth2")) {

            assertThat(hasFilter(context, OAUTH2_CHAIN, BearerTokenAuthenticationFilter.class)).isTrue();

            assertThat(hasFilter(context, OAUTH2_CHAIN, BasicAuthenticationFilter.class)).isFalse();

            assertThat(hasFilter(context, OAUTH2_CHAIN, UsernamePasswordAuthenticationFilter.class)).isFalse();

            assertThat(context.containsBean("localUserDetailsService")).isFalse();

            assertThat(context.containsBean("localPasswordEncoder")).isFalse();
        }
    }

    @Test
    void oauth2ProfileRejectsUnauthenticatedRequest() throws Exception {

        try (var context = createContext("oauth2")) {

            createMockMvc(context).perform(get(PROJECTS_URL))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
        }
    }

    @Test
    void oauth2ProfileRejectsBasicCredentials() throws Exception {

        try (var context = createContext("oauth2")) {

            createMockMvc(context).perform(get(PROJECTS_URL).with(httpBasic(LOCAL_USERNAME, LOCAL_PASSWORD)))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));

            verifyNoInteractions(context.getBean(JwtDecoder.class));
        }
    }

    @Test
    void oauth2ProfileAllowsPublicHealthEndpoint() throws Exception {

        try (var context = createContext("oauth2")) {

            createMockMvc(context).perform(get(HEALTH_URL))
                    .andExpect(status().isOk());
        }
    }

    // ==================================================
    // Fail-closed security
    // ==================================================

    @ParameterizedTest(name = "{0}")
    @MethodSource("denyAllProfiles")
    void denyAllProfileDisablesAuthenticationMechanisms(String scenario,
                                                        String[] profiles) {

        try (var context = createContext(profiles)) {

            assertThat(hasFilter(context, DENY_ALL_CHAIN, BasicAuthenticationFilter.class)).isFalse();

            assertThat(hasFilter(context, DENY_ALL_CHAIN, BearerTokenAuthenticationFilter.class)).isFalse();

            assertThat(hasFilter(context, DENY_ALL_CHAIN, UsernamePasswordAuthenticationFilter.class)).isFalse();

            assertThat(context.containsBean("localUserDetailsService")).isFalse();

            assertThat(context.containsBean("localPasswordEncoder")).isFalse();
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
    void denyAllProfileRejectsPublicHealthEndpoint(String scenario,
                                                   String[] profiles) throws Exception {

        try (var context = createContext(profiles)) {

            createMockMvc(context).perform(get(HEALTH_URL))
                    .andExpect(status().isUnauthorized());
        }
    }

    static Stream<Arguments> denyAllProfiles() {

        return Stream.of(Arguments.of("No security profile", new String[]{}),
                         Arguments.of("Local and test", new String[]{"local", "test"}),
                         Arguments.of("Local and OAuth2", new String[]{"local", "oauth2"}),
                         Arguments.of("Test and OAuth2", new String[]{"test", "oauth2"}),
                         Arguments.of("All security profiles", new String[]{"local", "test", "oauth2"}),
                         Arguments.of("Auxiliary profile only", new String[]{"oauth2-test"}),
                         Arguments.of("Unknown deployment profile", new String[]{"production"}));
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

    private static void executeProfileGuard(AnnotationConfigWebApplicationContext context) throws Exception {

        context.getBean("securityProfileGuard", ApplicationRunner.class)
                .run(new DefaultApplicationArguments(new String[0]));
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
    @Profile("security-profile-probe")
    static class SecurityProbeController {

        @GetMapping(PROJECTS_URL)
        public Map<String, Object> getProjects() {

            return Map.of("success", true);
        }

        @PostMapping(PROJECTS_URL)
        public org.springframework.http.ResponseEntity<Map<String, Object>> createProject() {

            return org.springframework.http.ResponseEntity.status(201)
                    .body(Map.of("success", true));
        }

        @GetMapping(HEALTH_URL)
        public Map<String, String> health() {

            return Map.of("status", "UP");
        }
    }
}
