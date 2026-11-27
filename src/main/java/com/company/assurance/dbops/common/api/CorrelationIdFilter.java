package com.company.assurance.dbops.common.api;

import java.io.IOException;
import java.util.Enumeration;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.jspecify.annotations.NonNull;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Correlation-Id";
    public static final String REQUEST_ATTRIBUTE = "correlationId";
    public static final String MDC_KEY = "correlationId";

    private static final int MAX_CORRELATION_ID_LENGTH = 64;

    private static final Pattern CORRELATION_ID_PATTERN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {

        String correlationId = resolveCorrelationId(request);
        String previousCorrelationId = MDC.get(MDC_KEY);

        request.setAttribute(REQUEST_ATTRIBUTE, correlationId);
        response.setHeader(HEADER, correlationId);

        MDC.put(MDC_KEY, correlationId);

        try {
            filterChain.doFilter(request, response);
        } finally {
            restoreMdc(previousCorrelationId);
        }
    }

    private static String resolveCorrelationId(HttpServletRequest request) {

        Enumeration<String> values = request.getHeaders(HEADER);

        if (values == null || !values.hasMoreElements()) {
            return generateCorrelationId();
        }

        String correlationId = values.nextElement();

        if (values.hasMoreElements() || !isValid(correlationId)) {
            return generateCorrelationId();
        }

        return correlationId;
    }

    private static boolean isValid(String correlationId) {

        return correlationId != null && !correlationId.isBlank() && correlationId.length() <= MAX_CORRELATION_ID_LENGTH && CORRELATION_ID_PATTERN.matcher(
                                                                                                                                                          correlationId)
                .matches();
    }

    private static String generateCorrelationId() {
        return UUID.randomUUID()
                .toString();
    }

    private static void restoreMdc(String previousCorrelationId) {

        if (previousCorrelationId == null) {
            MDC.remove(MDC_KEY);
        } else {
            MDC.put(MDC_KEY, previousCorrelationId);
        }
    }
}
