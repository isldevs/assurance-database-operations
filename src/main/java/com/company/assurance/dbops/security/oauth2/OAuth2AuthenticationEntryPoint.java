package com.company.assurance.dbops.security.oauth2;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

@Component
public final class OAuth2AuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final ObjectMapper objectMapper;

    public OAuth2AuthenticationEntryPoint(ObjectMapper objectMapper) {

        this.objectMapper = objectMapper;
    }

    @Override
    public void commence(HttpServletRequest request,
                         HttpServletResponse response,
                         AuthenticationException exception) throws IOException {

        if (response.isCommitted()) {
            return;
        }

        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");

        String challenge = exception instanceof InvalidBearerTokenException
                ? "Bearer error=\"invalid_token\""
                : "Bearer";

        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, challenge);

        Map<String, Object> error = new LinkedHashMap<>();

        error.put("code", "UNAUTHORIZED");
        error.put("message", "Authentication is required");
        error.put("details", null);

        Map<String, Object> body = new LinkedHashMap<>();

        body.put("success", false);
        body.put("error", error);
        body.put("correlationId", request.getAttribute("correlationId"));

        objectMapper.writeValue(response.getOutputStream(), body);
    }
}
