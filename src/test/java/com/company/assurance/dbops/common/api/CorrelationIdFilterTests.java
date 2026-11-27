package com.company.assurance.dbops.common.api;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CorrelationIdFilterTests {

    private static final String HEADER = CorrelationIdFilter.HEADER;
    private static final String REQUEST_ATTRIBUTE = CorrelationIdFilter.REQUEST_ATTRIBUTE;
    private static final String MDC_KEY = CorrelationIdFilter.MDC_KEY;

    private static final String VALID_CORRELATION_ID = "79c3e403-22f2-438f-a987-483108a0a721";

    private static final String PREVIOUS_CORRELATION_ID = "previous-request-id";

    private static final String UNRELATED_MDC_KEY = "traceId";
    private static final String UNRELATED_MDC_VALUE = "existing-trace-id";

    private static final int MAX_CORRELATION_ID_LENGTH = 64;

    private CorrelationIdFilter filter;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {

        MDC.clear();

        filter = new CorrelationIdFilter();
        request = new MockHttpServletRequest();
        response = new MockHttpServletResponse();
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Nested
    class ValidCorrelationIds {

        @ParameterizedTest
        @ValueSource(strings = {"79c3e403-22f2-438f-a987-483108a0a721", "WING_PAYMENT_123456", "gateway.request-123", "request_123", "Request-ABC-123", "ABC123", "abc123", "123456", "A", "0", "a.b_c-d"})
        void preservesValidCorrelationId(String correlationId) throws Exception {

            request.addHeader(HEADER, correlationId);

            filter.doFilter(request, response, assertingChain(correlationId));

            assertCorrelationId(correlationId);
            assertNull(MDC.get(MDC_KEY));
        }

        @Test
        void acceptsMaximumAllowedLength() throws Exception {

            String correlationId = "A".repeat(MAX_CORRELATION_ID_LENGTH);

            request.addHeader(HEADER, correlationId);

            filter.doFilter(request, response, assertingChain(correlationId));

            assertCorrelationId(correlationId);
        }

        @Test
        void acceptsCaseInsensitiveHeaderName() throws Exception {

            request.addHeader("x-correlation-id", VALID_CORRELATION_ID);

            filter.doFilter(request, response, assertingChain(VALID_CORRELATION_ID));

            assertCorrelationId(VALID_CORRELATION_ID);
        }
    }

    @Nested
    class GeneratedCorrelationIds {

        @Test
        void generatesCorrelationIdWhenHeaderIsMissing() throws Exception {

            filter.doFilter(request, response, generatedIdChain());

            assertGeneratedCorrelationId();
        }

        @ParameterizedTest
        @ValueSource(strings = {"", " ", "   ", "\t", "\n", "\r\n"})
        void generatesCorrelationIdForBlankHeader(String correlationId) throws Exception {

            request.addHeader(HEADER, correlationId);

            filter.doFilter(request, response, generatedIdChain());

            assertGeneratedCorrelationId();
        }

        @Test
        void generatesDifferentIdsForIndependentRequests() throws Exception {

            Set<String> generatedIds = new HashSet<>();

            for (int i = 0; i < 100; i++) {

                MockHttpServletRequest currentRequest = new MockHttpServletRequest();

                MockHttpServletResponse currentResponse = new MockHttpServletResponse();

                filter.doFilter(currentRequest,
                                currentResponse,
                                (servletRequest,
                                 servletResponse) -> {
                                    String correlationId = currentResponse.getHeader(HEADER);

                                    assertUuidV4(correlationId);

                                    assertEquals(correlationId, servletRequest.getAttribute(REQUEST_ATTRIBUTE));

                                    assertEquals(correlationId, MDC.get(MDC_KEY));
                                });

                String correlationId = currentResponse.getHeader(HEADER);

                assertTrue(generatedIds.add(correlationId), "Generated correlation ID must be unique within the test");

                assertNull(MDC.get(MDC_KEY));
            }

            assertEquals(100, generatedIds.size());
        }
    }

    @Nested
    class InvalidCorrelationIds {

        @ParameterizedTest
        @ValueSource(strings = {" request-123", "request-123 ", "request 123", "-request", "_request", ".request", "request/123", "request\\123", "request:123", "request;123", "request,123", "request=123", "request@123", "request#123", "request%123", "request+123", "request?123", "request\"123", "request'123", "<script>alert(1)</script>", "${jndi:ldap://example.invalid/a}", "request\u0000id", "request\rid", "request\nid", "request\tid", "request\u001Bid", "request\u007Fid", "request\u2028id", "request\u2029id", "request\u202Eid", "request-é", "request-ខ្មែរ", "request-日本語"})
        void replacesInvalidCorrelationId(String invalidId) throws Exception {

            request.addHeader(HEADER, invalidId);

            filter.doFilter(request, response, generatedIdChain());

            String generatedId = assertGeneratedCorrelationId();

            assertNotEquals(invalidId, generatedId, "Invalid correlation ID must not be propagated");
        }

        @ParameterizedTest
        @ValueSource(ints = {65, 128, 256, 1024, 8192})
        void replacesOversizedCorrelationId(int length) throws Exception {

            String invalidId = "A".repeat(length);

            request.addHeader(HEADER, invalidId);

            filter.doFilter(request, response, generatedIdChain());

            String generatedId = assertGeneratedCorrelationId();

            assertNotEquals(invalidId, generatedId);
        }

        @Test
        void preventsCrLfHeaderInjection() throws Exception {

            String maliciousId = "request-123\r\nX-Injected-Header: malicious";

            request.addHeader(HEADER, maliciousId);

            filter.doFilter(request, response, generatedIdChain());

            String generatedId = assertGeneratedCorrelationId();

            assertFalse(generatedId.contains("\r"));
            assertFalse(generatedId.contains("\n"));
            assertFalse(generatedId.contains("malicious"));

            assertNull(response.getHeader("X-Injected-Header"));
        }
    }

    @Nested
    class DuplicateHeaders {

        @Test
        void replacesMultipleDifferentHeaderValues() throws Exception {

            request.addHeader(HEADER, "request-one");
            request.addHeader(HEADER, "request-two");

            filter.doFilter(request, response, generatedIdChain());

            String generatedId = assertGeneratedCorrelationId();

            assertNotEquals("request-one", generatedId);
            assertNotEquals("request-two", generatedId);
        }

        @Test
        void replacesMultipleIdenticalHeaderValues() throws Exception {

            request.addHeader(HEADER, VALID_CORRELATION_ID);
            request.addHeader(HEADER, VALID_CORRELATION_ID);

            filter.doFilter(request, response, generatedIdChain());

            assertNotEquals(VALID_CORRELATION_ID, assertGeneratedCorrelationId());
        }

        @Test
        void replacesValidHeaderCombinedWithBlankHeader() throws Exception {

            request.addHeader(HEADER, VALID_CORRELATION_ID);
            request.addHeader(HEADER, "");

            filter.doFilter(request, response, generatedIdChain());

            assertNotEquals(VALID_CORRELATION_ID, assertGeneratedCorrelationId());
        }

        @Test
        void replacesCommaSeparatedHeaderValues() throws Exception {

            request.addHeader(HEADER, "request-one,request-two");

            filter.doFilter(request, response, generatedIdChain());

            assertGeneratedCorrelationId();
        }

        @Test
        void replacesDuplicateHeadersWithDifferentCasing() throws Exception {

            request.addHeader("X-Correlation-Id", "request-one");
            request.addHeader("x-correlation-id", "request-two");

            filter.doFilter(request, response, generatedIdChain());

            assertGeneratedCorrelationId();
        }
    }

    @Nested
    class RequestAndResponsePropagation {

        @Test
        void propagatesCorrelationIdBeforeInvokingFilterChain() throws Exception {

            request.addHeader(HEADER, VALID_CORRELATION_ID);

            filter.doFilter(request,
                            response,
                            (servletRequest,
                             servletResponse) -> {
                                assertSame(request, servletRequest);
                                assertSame(response, servletResponse);

                                assertEquals(VALID_CORRELATION_ID, servletRequest.getAttribute(REQUEST_ATTRIBUTE));

                                assertEquals(VALID_CORRELATION_ID, response.getHeader(HEADER));

                                assertEquals(VALID_CORRELATION_ID, MDC.get(MDC_KEY));
                            });

            assertCorrelationId(VALID_CORRELATION_ID);
        }

        @Test
        void invokesFilterChainExactlyOnce() throws Exception {

            AtomicInteger invocationCount = new AtomicInteger();

            request.addHeader(HEADER, VALID_CORRELATION_ID);

            filter.doFilter(request,
                            response,
                            (servletRequest,
                             servletResponse) -> invocationCount.incrementAndGet());

            assertEquals(1, invocationCount.get());
        }

        @Test
        void replacesExistingRequestAttribute() throws Exception {

            request.setAttribute(REQUEST_ATTRIBUTE, "untrusted-existing-value");
            request.addHeader(HEADER, VALID_CORRELATION_ID);

            filter.doFilter(request, response, assertingChain(VALID_CORRELATION_ID));

            assertCorrelationId(VALID_CORRELATION_ID);
        }

        @Test
        void replacesExistingResponseHeader() throws Exception {

            response.setHeader(HEADER, "previous-response-value");
            request.addHeader(HEADER, VALID_CORRELATION_ID);

            filter.doFilter(request, response, assertingChain(VALID_CORRELATION_ID));

            assertCorrelationId(VALID_CORRELATION_ID);

            assertEquals(1,
                         response.getHeaders(HEADER)
                                 .size());
        }
    }

    @Nested
    class MdcLifecycle {

        @Test
        void setsCorrelationIdDuringRequestProcessing() throws Exception {

            request.addHeader(HEADER, VALID_CORRELATION_ID);

            assertNull(MDC.get(MDC_KEY));

            filter.doFilter(request,
                            response,
                            (servletRequest,
                             servletResponse) -> assertEquals(VALID_CORRELATION_ID, MDC.get(MDC_KEY)));

            assertNull(MDC.get(MDC_KEY));
        }

        @Test
        void removesCorrelationIdAfterSuccessfulRequest() throws Exception {

            request.addHeader(HEADER, VALID_CORRELATION_ID);

            filter.doFilter(request, response, assertingChain(VALID_CORRELATION_ID));

            assertNull(MDC.get(MDC_KEY));
        }

        @Test
        void restoresPreviousCorrelationId() throws Exception {

            MDC.put(MDC_KEY, PREVIOUS_CORRELATION_ID);

            request.addHeader(HEADER, VALID_CORRELATION_ID);

            filter.doFilter(request, response, assertingChain(VALID_CORRELATION_ID));

            assertEquals(PREVIOUS_CORRELATION_ID, MDC.get(MDC_KEY));
        }

        @Test
        void preservesUnrelatedMdcEntries() throws Exception {

            MDC.put(UNRELATED_MDC_KEY, UNRELATED_MDC_VALUE);

            request.addHeader(HEADER, VALID_CORRELATION_ID);

            filter.doFilter(request,
                            response,
                            (servletRequest,
                             servletResponse) -> {
                                assertEquals(VALID_CORRELATION_ID, MDC.get(MDC_KEY));

                                assertEquals(UNRELATED_MDC_VALUE, MDC.get(UNRELATED_MDC_KEY));
                            });

            assertNull(MDC.get(MDC_KEY));

            assertEquals(UNRELATED_MDC_VALUE, MDC.get(UNRELATED_MDC_KEY));
        }

        @Test
        void restoresPreviousIdWithoutRemovingUnrelatedMdcEntries() throws Exception {

            MDC.put(MDC_KEY, PREVIOUS_CORRELATION_ID);
            MDC.put(UNRELATED_MDC_KEY, UNRELATED_MDC_VALUE);

            request.addHeader(HEADER, VALID_CORRELATION_ID);

            filter.doFilter(request, response, assertingChain(VALID_CORRELATION_ID));

            assertEquals(PREVIOUS_CORRELATION_ID, MDC.get(MDC_KEY));

            assertEquals(UNRELATED_MDC_VALUE, MDC.get(UNRELATED_MDC_KEY));
        }

        @Test
        void doesNotLeakCorrelationIdBetweenSequentialRequests() throws Exception {

            request.addHeader(HEADER, "request-one");

            filter.doFilter(request, response, assertingChain("request-one"));

            assertNull(MDC.get(MDC_KEY));

            MockHttpServletRequest secondRequest = new MockHttpServletRequest();

            MockHttpServletResponse secondResponse = new MockHttpServletResponse();

            secondRequest.addHeader(HEADER, "request-two");

            filter.doFilter(secondRequest,
                            secondResponse,
                            (servletRequest,
                             servletResponse) -> assertEquals("request-two", MDC.get(MDC_KEY)));

            assertEquals("request-two", secondResponse.getHeader(HEADER));

            assertNull(MDC.get(MDC_KEY));
        }
    }

    @Nested
    class ExceptionHandling {

        @Test
        void clearsMdcWhenServletExceptionOccurs() {

            request.addHeader(HEADER, VALID_CORRELATION_ID);

            ServletException expectedException = new ServletException("Test servlet failure");

            ServletException actualException = assertThrows(ServletException.class,
                                                            () -> filter.doFilter(request,
                                                                                  response,
                                                                                  (servletRequest,
                                                                                   servletResponse) -> {
                                                                                      assertEquals(VALID_CORRELATION_ID, MDC.get(MDC_KEY));

                                                                                      throw expectedException;
                                                                                  }));

            assertSame(expectedException, actualException);
            assertNull(MDC.get(MDC_KEY));

            assertCorrelationId(VALID_CORRELATION_ID);
        }

        @Test
        void clearsMdcWhenIOExceptionOccurs() {

            request.addHeader(HEADER, VALID_CORRELATION_ID);

            IOException expectedException = new IOException("Test I/O failure");

            IOException actualException = assertThrows(IOException.class,
                                                       () -> filter.doFilter(request,
                                                                             response,
                                                                             (servletRequest,
                                                                              servletResponse) -> {
                                                                                 throw expectedException;
                                                                             }));

            assertSame(expectedException, actualException);
            assertNull(MDC.get(MDC_KEY));
        }

        @Test
        void clearsMdcWhenRuntimeExceptionOccurs() {

            request.addHeader(HEADER, VALID_CORRELATION_ID);

            IllegalStateException expectedException = new IllegalStateException("Test runtime failure");

            IllegalStateException actualException = assertThrows(IllegalStateException.class,
                                                                 () -> filter.doFilter(request,
                                                                                       response,
                                                                                       (servletRequest,
                                                                                        servletResponse) -> {
                                                                                           throw expectedException;
                                                                                       }));

            assertSame(expectedException, actualException);
            assertNull(MDC.get(MDC_KEY));
        }

        @Test
        void restoresPreviousMdcWhenExceptionOccurs() {

            MDC.put(MDC_KEY, PREVIOUS_CORRELATION_ID);
            MDC.put(UNRELATED_MDC_KEY, UNRELATED_MDC_VALUE);

            request.addHeader(HEADER, VALID_CORRELATION_ID);

            assertThrows(ServletException.class,
                         () -> filter.doFilter(request,
                                               response,
                                               (servletRequest,
                                                servletResponse) -> {
                                                   throw new ServletException("Test failure");
                                               }));

            assertEquals(PREVIOUS_CORRELATION_ID, MDC.get(MDC_KEY));

            assertEquals(UNRELATED_MDC_VALUE, MDC.get(UNRELATED_MDC_KEY));
        }

        @Test
        void clearsGeneratedCorrelationIdWhenExceptionOccurs() {

            assertThrows(ServletException.class,
                         () -> filter.doFilter(request,
                                               response,
                                               (servletRequest,
                                                servletResponse) -> {
                                                   assertUuidV4(MDC.get(MDC_KEY));

                                                   throw new ServletException("Test failure");
                                               }));

            assertGeneratedCorrelationId();
            assertNull(MDC.get(MDC_KEY));
        }
    }

    @Nested
    class ConcurrentRequestIsolation {

        @Test
        @Timeout(20)
        void isolatesCorrelationIdsAcrossConcurrentRequests() throws Exception {

            CountDownLatch enteredFilterChain = new CountDownLatch(2);
            CountDownLatch releaseFilterChain = new CountDownLatch(1);

            ExecutorService executor = Executors.newFixedThreadPool(2);

            try {

                Future<String> firstRequest = executor.submit(concurrentRequest("request-one", enteredFilterChain, releaseFilterChain));

                Future<String> secondRequest = executor.submit(concurrentRequest("request-two", enteredFilterChain, releaseFilterChain));

                assertTrue(enteredFilterChain.await(5, TimeUnit.SECONDS), "Both requests must enter the filter chain");

                releaseFilterChain.countDown();

                assertEquals("request-one", firstRequest.get(5, TimeUnit.SECONDS));

                assertEquals("request-two", secondRequest.get(5, TimeUnit.SECONDS));

                assertNull(MDC.get(MDC_KEY));

            } finally {

                releaseFilterChain.countDown();

                shutdownExecutor(executor);
            }
        }

        @Test
        @Timeout(20)
        void doesNotLeakCorrelationIdWhenWorkerThreadIsReused() throws Exception {

            ExecutorService executor = Executors.newSingleThreadExecutor();

            try {

                List<String> correlationIds = List.of("request-one", "request-two", "request-three");

                for (String correlationId : correlationIds) {

                    Future<String> result = executor.submit(() -> {
                        assertNull(MDC.get(MDC_KEY), "Reused worker must not contain a previous request ID");

                        MockHttpServletRequest currentRequest = new MockHttpServletRequest();

                        MockHttpServletResponse currentResponse = new MockHttpServletResponse();

                        currentRequest.addHeader(HEADER, correlationId);

                        filter.doFilter(currentRequest,
                                        currentResponse,
                                        (servletRequest,
                                         servletResponse) -> assertEquals(correlationId, MDC.get(MDC_KEY)));

                        assertNull(MDC.get(MDC_KEY), "Worker MDC must be cleaned after request");

                        return currentResponse.getHeader(HEADER);
                    });

                    assertEquals(correlationId, result.get(5, TimeUnit.SECONDS));
                }

            } finally {
                shutdownExecutor(executor);
            }
        }
    }

    private FilterChain assertingChain(String expectedCorrelationId) {

        return (servletRequest,
                servletResponse) -> {
            assertEquals(expectedCorrelationId, servletRequest.getAttribute(REQUEST_ATTRIBUTE));

            assertEquals(expectedCorrelationId, response.getHeader(HEADER));

            assertEquals(expectedCorrelationId, MDC.get(MDC_KEY));
        };
    }

    private FilterChain generatedIdChain() {

        return (servletRequest,
                servletResponse) -> {
            String correlationId = response.getHeader(HEADER);

            assertUuidV4(correlationId);

            assertEquals(correlationId, servletRequest.getAttribute(REQUEST_ATTRIBUTE));

            assertEquals(correlationId, MDC.get(MDC_KEY));
        };
    }

    private void assertCorrelationId(String expectedCorrelationId) {

        assertEquals(expectedCorrelationId, request.getAttribute(REQUEST_ATTRIBUTE), "Request attribute must contain the expected correlation ID");

        assertEquals(expectedCorrelationId, response.getHeader(HEADER), "Response header must contain the expected correlation ID");
    }

    private String assertGeneratedCorrelationId() {

        String correlationId = response.getHeader(HEADER);

        assertUuidV4(correlationId);
        assertCorrelationId(correlationId);

        assertNull(MDC.get(MDC_KEY), "MDC must be cleaned after request processing");

        return correlationId;
    }

    private static void assertUuidV4(String correlationId) {

        assertNotNull(correlationId, "Correlation ID must not be null");

        UUID uuid = assertDoesNotThrow(() -> UUID.fromString(correlationId), "Correlation ID must be a valid UUID");

        assertEquals(4, uuid.version(), "Generated correlation ID must be a version 4 UUID");

        assertEquals(2, uuid.variant(), "Generated correlation ID must use the RFC UUID variant");

        assertEquals(uuid.toString(), correlationId, "Generated correlation ID must use canonical UUID format");
    }

    private Callable<String> concurrentRequest(String correlationId,
                                               CountDownLatch enteredFilterChain,
                                               CountDownLatch releaseFilterChain) {

        return () -> {
            assertNull(MDC.get(MDC_KEY));

            MockHttpServletRequest currentRequest = new MockHttpServletRequest();

            MockHttpServletResponse currentResponse = new MockHttpServletResponse();

            currentRequest.addHeader(HEADER, correlationId);

            filter.doFilter(currentRequest,
                            currentResponse,
                            (servletRequest,
                             servletResponse) -> {
                                assertEquals(correlationId, MDC.get(MDC_KEY));

                                enteredFilterChain.countDown();

                                try {

                                    assertTrue(releaseFilterChain.await(5, TimeUnit.SECONDS), "Concurrent request release timed out");

                                } catch (InterruptedException exception) {

                                    Thread.currentThread()
                                            .interrupt();

                                    throw new ServletException("Concurrent request interrupted",
                                                               exception);
                                }

                                assertEquals(correlationId, MDC.get(MDC_KEY), "Another request must not overwrite this correlation ID");

                                assertEquals(correlationId, servletRequest.getAttribute(REQUEST_ATTRIBUTE));

                                assertEquals(correlationId, currentResponse.getHeader(HEADER));
                            });

            assertNull(MDC.get(MDC_KEY), "Worker MDC must be cleaned after request");

            return currentResponse.getHeader(HEADER);
        };
    }

    private static void shutdownExecutor(ExecutorService executor) {

        executor.shutdownNow();

        try {

            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS), "Executor must terminate within the timeout");

        } catch (InterruptedException exception) {

            Thread.currentThread()
                    .interrupt();

            throw new AssertionError("Executor shutdown interrupted",
                                     exception);
        }
    }
}
