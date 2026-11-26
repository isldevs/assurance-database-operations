package com.company.assurance.dbops.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

@Component
public class CustomAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final CustomSpringSecurityErrorResponse errorWriter;

    public CustomAuthenticationEntryPoint(CustomSpringSecurityErrorResponse errorWriter) {
        this.errorWriter = errorWriter;
    }

    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException authException)
            throws IOException, ServletException {

        // Preserve the HTTP Basic authentication challenge.
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"dbops\"");

        errorWriter.write(
                request,
                response,
                HttpServletResponse.SC_UNAUTHORIZED,
                "UNAUTHORIZED",
                "Authentication is required",
                resolveCorrelationId(request));
    }

    private String resolveCorrelationId(HttpServletRequest request) {
        // Replace with your existing correlation ID resolver.
        Object value = request.getAttribute("correlationId");
        return value instanceof String id ? id : null;
    }
}
