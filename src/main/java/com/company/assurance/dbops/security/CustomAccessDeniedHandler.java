package com.company.assurance.dbops.security;

import java.io.IOException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

@Component
public class CustomAccessDeniedHandler implements AccessDeniedHandler {

    private final CustomSpringSecurityErrorResponse errorWriter;

    public CustomAccessDeniedHandler(CustomSpringSecurityErrorResponse errorWriter) {
        this.errorWriter = errorWriter;
    }

    @Override
    public void handle(HttpServletRequest request,
                       HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException, ServletException {

        errorWriter.write(request,
                          response,
                          HttpServletResponse.SC_FORBIDDEN,
                          "ACCESS_DENIED",
                          "You do not have permission to perform this operation",
                          resolveCorrelationId(request));
    }

    private String resolveCorrelationId(HttpServletRequest request) {
        Object value = request.getAttribute("correlationId");
        return value instanceof String id
                ? id
                : null;
    }
}
