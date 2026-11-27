package com.company.assurance.dbops.common.api;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import jakarta.servlet.ServletException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HttpRequestLoggingFilterTests {

    private static final String PROJECTS_URL = "/api/v1/projects";

    private static final String CORRELATION_ID = "request-logging-test-001";

    private static final String SECOND_CORRELATION_ID = "request-logging-test-002";

    private static final Pattern DURATION_PATTERN = Pattern.compile("\\d+ms$");

    private HttpRequestLoggingFilter filter;

    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    private Logger logger;
    private Level previousLogLevel;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {

        MDC.clear();

        filter = new HttpRequestLoggingFilter();

        request = new MockHttpServletRequest("GET",
                                             PROJECTS_URL);
        response = new MockHttpServletResponse();

        logger = (Logger) LoggerFactory.getLogger(HttpRequestLoggingFilter.class);

        previousLogLevel = logger.getLevel();

        logger.setLevel(Level.INFO);

        appender = new ListAppender<>() {

            @Override
            protected void append(ILoggingEvent event) {

                event.prepareForDeferredProcessing();

                super.append(event);
            }
        };

        appender.setContext(logger.getLoggerContext());
        appender.start();

        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {

        try {

            logger.detachAppender(appender);
            appender.stop();

            logger.setLevel(previousLogLevel);

        } finally {

            MDC.clear();
        }
    }

    // ==================================================
    // HTTP status and logging levels
    // ==================================================

    @Nested
    class HttpStatusLogging {

        @ParameterizedTest(name = "HTTP {0} must log at {1}")
        @MethodSource("statusAndLevel")
        void logsExpectedLevelForHttpStatus(int status,
                                            Level expectedLevel) throws ServletException, IOException {

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> response.setStatus(status));

            ILoggingEvent event = singleEvent();

            assertThat(event.getLevel()).isEqualTo(expectedLevel);

            assertThat(event.getFormattedMessage()).startsWith("GET " + PROJECTS_URL + " [" + status + "] ");

            assertDuration(event);
        }

        static Stream<Arguments> statusAndLevel() {

            return Stream.of(Arguments.of(200, Level.INFO),
                             Arguments.of(201, Level.INFO),
                             Arguments.of(202, Level.INFO),
                             Arguments.of(204, Level.INFO),
                             Arguments.of(301, Level.INFO),
                             Arguments.of(302, Level.INFO),
                             Arguments.of(304, Level.INFO),
                             Arguments.of(400, Level.WARN),
                             Arguments.of(401, Level.WARN),
                             Arguments.of(403, Level.WARN),
                             Arguments.of(404, Level.WARN),
                             Arguments.of(405, Level.WARN),
                             Arguments.of(409, Level.WARN),
                             Arguments.of(422, Level.WARN),
                             Arguments.of(429, Level.WARN),
                             Arguments.of(500, Level.ERROR),
                             Arguments.of(502, Level.ERROR),
                             Arguments.of(503, Level.ERROR),
                             Arguments.of(504, Level.ERROR));
        }
    }

    // ==================================================
    // HTTP methods
    // ==================================================

    @Nested
    class HttpMethodLogging {

        @ParameterizedTest
        @ValueSource(strings = {"GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"})
        void logsHttpMethod(String method) throws ServletException, IOException {

            request.setMethod(method);

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> response.setStatus(200));

            assertThat(singleEvent().getFormattedMessage()).startsWith(method + " " + PROJECTS_URL + " [200] ");
        }
    }

    // ==================================================
    // Request lifecycle
    // ==================================================

    @Nested
    class RequestLifecycle {

        @Test
        void invokesFilterChainExactlyOnce() throws ServletException, IOException {

            AtomicInteger invocations = new AtomicInteger();

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> {
                                invocations.incrementAndGet();

                                assertSame(request, req);
                                assertSame(response, res);
                            });

            assertThat(invocations.get()).isEqualTo(1);

            assertThat(appender.list).hasSize(1);
        }

        @Test
        void logsOnlyAfterFilterChainCompletes() throws ServletException, IOException {

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> {
                                assertThat(appender.list).isEmpty();

                                response.setStatus(201);
                            });

            assertThat(singleEvent().getFormattedMessage()).contains("[201]");
        }

        @Test
        void logsExactlyOneCompletionEvent() throws ServletException, IOException {

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> response.setStatus(200));

            assertThat(appender.list).hasSize(1);
        }

        @Test
        void logsNonNegativeRequestDuration() throws ServletException, IOException {

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> response.setStatus(200));

            assertDuration(singleEvent());
        }

        @Test
        void preservesResponseStatus() throws ServletException, IOException {

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> response.setStatus(409));

            assertThat(response.getStatus()).isEqualTo(409);

            assertThat(singleEvent().getFormattedMessage()).contains("[409]");
        }
    }

    // ==================================================
    // Exception handling
    // ==================================================

    @Nested
    class ExceptionHandling {

        @Test
        void propagatesRuntimeExceptionAndLogsError() {

            IllegalStateException failure = new IllegalStateException("Private diagnostic message");

            IllegalStateException thrown = assertThrows(IllegalStateException.class,
                                                        () -> filter.doFilter(request,
                                                                              response,
                                                                              (req,
                                                                               res) -> {
                                                                                  throw failure;
                                                                              }));

            assertSame(failure, thrown);

            assertErrorCompletion();
        }

        @Test
        void propagatesServletExceptionAndLogsError() {

            ServletException failure = new ServletException("Private diagnostic message");

            ServletException thrown = assertThrows(ServletException.class,
                                                   () -> filter.doFilter(request,
                                                                         response,
                                                                         (req,
                                                                          res) -> {
                                                                             throw failure;
                                                                         }));

            assertSame(failure, thrown);

            assertErrorCompletion();
        }

        @Test
        void propagatesIOExceptionAndLogsError() {

            IOException failure = new IOException("Private diagnostic message");

            IOException thrown = assertThrows(IOException.class,
                                              () -> filter.doFilter(request,
                                                                    response,
                                                                    (req,
                                                                     res) -> {
                                                                        throw failure;
                                                                    }));

            assertSame(failure, thrown);

            assertErrorCompletion();
        }

        @Test
        void preservesExistingErrorStatusWhenExceptionOccurs() {

            IllegalStateException failure = new IllegalStateException("Controlled failure");

            IllegalStateException thrown = assertThrows(IllegalStateException.class,
                                                        () -> filter.doFilter(request,
                                                                              response,
                                                                              (req,
                                                                               res) -> {
                                                                                  response.setStatus(503);

                                                                                  throw failure;
                                                                              }));

            assertSame(failure, thrown);

            ILoggingEvent event = singleEvent();

            assertThat(event.getLevel()).isEqualTo(Level.ERROR);

            assertThat(event.getFormattedMessage()).contains("[503]");
        }

        @Test
        void doesNotExposeExceptionDetails() {

            String sensitiveMessage = "password=synthetic-database-secret";

            assertThrows(IllegalStateException.class,
                         () -> filter.doFilter(request,
                                               response,
                                               (req,
                                                res) -> {
                                                   throw new IllegalStateException(sensitiveMessage);
                                               }));

            ILoggingEvent event = singleEvent();

            assertThat(event.getFormattedMessage()).doesNotContain(sensitiveMessage)
                    .doesNotContain("synthetic-database-secret")
                    .doesNotContain("IllegalStateException");

            assertThat(event.getThrowableProxy()).isNull();
        }
    }

    // ==================================================
    // Sensitive information protection
    // ==================================================

    @Nested
    class SensitiveInformationProtection {

        @Test
        void doesNotLogAuthorizationHeader() throws ServletException, IOException {

            request.addHeader("Authorization", "Bearer synthetic-private-token");

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> response.setStatus(200));

            assertThat(singleEvent().getFormattedMessage()).doesNotContain("Authorization")
                    .doesNotContain("Bearer")
                    .doesNotContain("synthetic-private-token");
        }

        @Test
        void doesNotLogBasicAuthenticationCredentials() throws ServletException, IOException {

            request.addHeader("Authorization", "Basic c3ludGhldGljOnRlc3Q=");

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> response.setStatus(200));

            assertThat(singleEvent().getFormattedMessage()).doesNotContain("Authorization")
                    .doesNotContain("Basic")
                    .doesNotContain("c3ludGhldGljOnRlc3Q=");
        }

        @Test
        void doesNotLogCookieHeader() throws ServletException, IOException {

            request.addHeader("Cookie", "SESSION=synthetic-private-session");

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> response.setStatus(200));

            assertThat(singleEvent().getFormattedMessage()).doesNotContain("Cookie")
                    .doesNotContain("SESSION")
                    .doesNotContain("synthetic-private-session");
        }

        @Test
        void doesNotLogVaultToken() throws ServletException, IOException {

            request.addHeader("X-Vault-Token", "synthetic-vault-token");

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> response.setStatus(200));

            assertThat(singleEvent().getFormattedMessage()).doesNotContain("X-Vault-Token")
                    .doesNotContain("synthetic-vault-token");
        }

        @Test
        void doesNotLogQueryParameters() throws ServletException, IOException {

            request.setQueryString("password=synthetic-secret&token=synthetic-token");

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> response.setStatus(200));

            assertThat(singleEvent().getFormattedMessage()).contains(PROJECTS_URL)
                    .doesNotContain("?")
                    .doesNotContain("password")
                    .doesNotContain("synthetic-secret")
                    .doesNotContain("synthetic-token");
        }

        @Test
        void doesNotLogRequestBody() throws ServletException, IOException {

            request.setMethod("POST");
            request.setContentType("application/json");

            request.setContent("""
                               {
                                   "username": "synthetic-user",
                                   "password": "synthetic-password"
                               }
                               """.getBytes(StandardCharsets.UTF_8));

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> response.setStatus(201));

            assertThat(singleEvent().getFormattedMessage()).doesNotContain("username")
                    .doesNotContain("password")
                    .doesNotContain("synthetic-user")
                    .doesNotContain("synthetic-password");
        }

        @Test
        void doesNotLogResponseBody() throws ServletException, IOException {

            String responseBody = """
                                  {
                                      "accessToken": "synthetic-response-token"
                                  }
                                  """;

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> {
                                response.setStatus(200);
                                response.getWriter()
                                        .write(responseBody);
                            });

            assertThat(singleEvent().getFormattedMessage()).doesNotContain("accessToken")
                    .doesNotContain("synthetic-response-token");

            assertThat(response.getContentAsString()).isEqualTo(responseBody);
        }
    }

    // ==================================================
    // Log injection protection
    // ==================================================

    @Nested
    class LogInjectionProtection {

        @ParameterizedTest
        @ValueSource(strings = {"\r", "\n", "\t", "\u0000", "\u001B", "\u007F", "\u2028", "\u2029", "\u202E", "\u200B"})
        void sanitizesControlCharactersInRequestUri(String character) throws ServletException, IOException {

            request.setRequestURI(PROJECTS_URL + character + "injected");

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> response.setStatus(200));

            String message = singleEvent().getFormattedMessage();

            assertThat(message).contains(PROJECTS_URL + "_injected")
                    .doesNotContain(character);
        }

        @Test
        void sanitizesControlCharactersInHttpMethod() throws ServletException, IOException {

            request.setMethod("GET\r\nINJECTED");

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> response.setStatus(200));

            assertThat(singleEvent().getFormattedMessage()).startsWith("GET__INJECTED ")
                    .doesNotContain("\r")
                    .doesNotContain("\n");
        }

        @Test
        void preservesNormalRequestPath() throws ServletException, IOException {

            String path = "/api/v1/projects/project-123/members";

            request.setRequestURI(path);

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> response.setStatus(200));

            assertThat(singleEvent().getFormattedMessage()).startsWith("GET " + path + " [200] ");
        }
    }

    // ==================================================
    // Correlation ID and MDC
    // ==================================================

    @Nested
    class CorrelationIdLogging {

        @Test
        void capturesCorrelationIdFromMdc() throws ServletException, IOException {

            MDC.put(CorrelationIdFilter.MDC_KEY, CORRELATION_ID);

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> response.setStatus(200));

            assertThat(singleEvent().getMDCPropertyMap()).containsEntry(CorrelationIdFilter.MDC_KEY, CORRELATION_ID);
        }

        @Test
        void preservesExistingMdcValues() throws ServletException, IOException {

            MDC.put(CorrelationIdFilter.MDC_KEY, CORRELATION_ID);
            MDC.put("traceId", "existing-trace-id");

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> response.setStatus(200));

            assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isEqualTo(CORRELATION_ID);

            assertThat(MDC.get("traceId")).isEqualTo("existing-trace-id");
        }

        @Test
        void logsSuccessfullyWithoutCorrelationId() throws ServletException, IOException {

            filter.doFilter(request,
                            response,
                            (req,
                             res) -> response.setStatus(200));

            assertThat(singleEvent().getMDCPropertyMap()).doesNotContainKey(CorrelationIdFilter.MDC_KEY);
        }

        @Test
        void capturesCorrelationIdBeforeOuterFilterClearsMdc() throws ServletException, IOException {

            CorrelationIdFilter correlationFilter = new CorrelationIdFilter();

            request.addHeader(CorrelationIdFilter.HEADER, CORRELATION_ID);

            correlationFilter.doFilter(request,
                                       response,
                                       (req,
                                        res) -> filter.doFilter(req,
                                                                res,
                                                                (innerRequest,
                                                                 innerResponse) -> response.setStatus(200)));

            assertThat(singleEvent().getMDCPropertyMap()).containsEntry(CorrelationIdFilter.MDC_KEY, CORRELATION_ID);

            assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo(CORRELATION_ID);

            assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
        }

        @Test
        void capturesCorrelationIdWhenRequestFails() throws ServletException, IOException {

            CorrelationIdFilter correlationFilter = new CorrelationIdFilter();

            request.addHeader(CorrelationIdFilter.HEADER, CORRELATION_ID);

            assertThrows(IllegalStateException.class,
                         () -> correlationFilter.doFilter(request,
                                                          response,
                                                          (req,
                                                           res) -> filter.doFilter(req,
                                                                                   res,
                                                                                   (innerRequest,
                                                                                    innerResponse) -> {
                                                                                       throw new IllegalStateException("Controlled failure");
                                                                                   })));

            ILoggingEvent event = singleEvent();

            assertThat(event.getLevel()).isEqualTo(Level.ERROR);

            assertThat(event.getMDCPropertyMap()).containsEntry(CorrelationIdFilter.MDC_KEY, CORRELATION_ID);

            assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
        }

        @Test
        void independentRequestsCaptureIndependentCorrelationIds() throws ServletException, IOException {

            executeCorrelatedRequest(CORRELATION_ID, PROJECTS_URL + "/first");

            executeCorrelatedRequest(SECOND_CORRELATION_ID, PROJECTS_URL + "/second");

            assertThat(appender.list).hasSize(2);

            assertThat(appender.list.get(0)
                    .getMDCPropertyMap()).containsEntry(CorrelationIdFilter.MDC_KEY, CORRELATION_ID);

            assertThat(appender.list.get(1)
                    .getMDCPropertyMap()).containsEntry(CorrelationIdFilter.MDC_KEY, SECOND_CORRELATION_ID);

            assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
        }
    }

    // ==================================================
    // Concurrent request isolation
    // ==================================================

    @Nested
    class ConcurrentRequestIsolation {

        @Test
        @Timeout(20)
        void concurrentRequestsDoNotLeakCorrelationIds() throws Exception {

            ExecutorService executor = Executors.newFixedThreadPool(2);

            CountDownLatch entered = new CountDownLatch(2);
            CountDownLatch release = new CountDownLatch(1);

            try {

                var first = executor.submit(() -> {
                    executeConcurrentRequest(CORRELATION_ID, PROJECTS_URL + "/first", entered, release);

                    return null;
                });

                var second = executor.submit(() -> {
                    executeConcurrentRequest(SECOND_CORRELATION_ID, PROJECTS_URL + "/second", entered, release);

                    return null;
                });

                assertThat(entered.await(5, TimeUnit.SECONDS)).as("Both requests must enter the filter chain")
                        .isTrue();

                release.countDown();

                first.get(5, TimeUnit.SECONDS);
                second.get(5, TimeUnit.SECONDS);

                List<ILoggingEvent> events = List.copyOf(appender.list);

                assertThat(events).hasSize(2);

                assertThat(events).anySatisfy(event -> {
                    assertThat(event.getFormattedMessage()).contains(PROJECTS_URL + "/first");

                    assertThat(event.getMDCPropertyMap()).containsEntry(CorrelationIdFilter.MDC_KEY, CORRELATION_ID);
                });

                assertThat(events).anySatisfy(event -> {
                    assertThat(event.getFormattedMessage()).contains(PROJECTS_URL + "/second");

                    assertThat(event.getMDCPropertyMap()).containsEntry(CorrelationIdFilter.MDC_KEY, SECOND_CORRELATION_ID);
                });

            } finally {

                release.countDown();

                executor.shutdownNow();

                assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
            }
        }
    }

    // ==================================================
    // Test helpers
    // ==================================================

    private ILoggingEvent singleEvent() {

        assertThat(appender.list).hasSize(1);

        return appender.list.getFirst();
    }

    private void assertErrorCompletion() {

        ILoggingEvent event = singleEvent();

        assertThat(event.getLevel()).isEqualTo(Level.ERROR);

        assertThat(event.getFormattedMessage()).startsWith("GET " + PROJECTS_URL + " [500] ");

        assertThat(event.getThrowableProxy()).isNull();

        assertDuration(event);
    }

    private static void assertDuration(ILoggingEvent event) {

        assertThat(event.getFormattedMessage()).containsPattern(DURATION_PATTERN);

        Object[] arguments = event.getArgumentArray();

        assertThat(arguments).hasSize(4);

        assertThat(arguments[3]).isInstanceOf(Long.class);

        assertThat((Long) arguments[3]).isGreaterThanOrEqualTo(0L);
    }

    private void executeCorrelatedRequest(String correlationId,
                                          String path) throws ServletException, IOException {

        var localRequest = new MockHttpServletRequest("GET",
                                                      path);
        var localResponse = new MockHttpServletResponse();

        localRequest.addHeader(CorrelationIdFilter.HEADER, correlationId);

        new CorrelationIdFilter().doFilter(localRequest,
                                           localResponse,
                                           (req,
                                            res) -> filter.doFilter(req,
                                                                    res,
                                                                    (innerRequest,
                                                                     innerResponse) -> localResponse.setStatus(200)));

        assertThat(localResponse.getHeader(CorrelationIdFilter.HEADER)).isEqualTo(correlationId);

        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    private void executeConcurrentRequest(String correlationId,
                                          String path,
                                          CountDownLatch entered,
                                          CountDownLatch release) throws ServletException, IOException {

        var localRequest = new MockHttpServletRequest("GET",
                                                      path);
        var localResponse = new MockHttpServletResponse();

        localRequest.addHeader(CorrelationIdFilter.HEADER, correlationId);

        try {

            new CorrelationIdFilter().doFilter(localRequest,
                                               localResponse,
                                               (req,
                                                res) -> filter.doFilter(req,
                                                                        res,
                                                                        (innerRequest,
                                                                         innerResponse) -> {
                                                                            assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isEqualTo(correlationId);

                                                                            entered.countDown();

                                                                            awaitRelease(release);

                                                                            assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isEqualTo(correlationId);

                                                                            localResponse.setStatus(200);
                                                                        }));

            assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();

            assertThat(localResponse.getHeader(CorrelationIdFilter.HEADER)).isEqualTo(correlationId);

        } finally {

            MDC.clear();
        }
    }

    private static void awaitRelease(CountDownLatch release) throws ServletException {

        try {

            if (!release.await(5, TimeUnit.SECONDS)) {

                throw new ServletException("Timed out waiting for concurrent request release");
            }

        } catch (InterruptedException exception) {

            Thread.currentThread()
                    .interrupt();

            throw new ServletException("Concurrent request interrupted",
                                       exception);
        }
    }
}
