package com.company.assurance.dbops.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import com.company.assurance.dbops.common.api.ApiError;

import tools.jackson.databind.ObjectMapper;

@Component
public class CustomSpringSecurityErrorResponse {

    private final ObjectMapper objectMapper;

    @Autowired
    public CustomSpringSecurityErrorResponse(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void write(HttpServletRequest request,
                      HttpServletResponse response,
                      int status,
                      String code,
                      String message,
                      String correlationId) throws IOException {

        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");

        ApiError error = ApiError.of(code, message);

        // Use your existing global response wrapper here.
        // Do not introduce a second ApiError type.
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", false);
        body.put("error", error);
        body.put("correlationId", correlationId);

        objectMapper.writeValue(response.getOutputStream(), body);
    }
}
