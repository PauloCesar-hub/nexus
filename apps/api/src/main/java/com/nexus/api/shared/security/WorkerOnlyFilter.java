package com.nexus.api.shared.security;

import com.nexus.api.shared.config.RuntimeRoles;
import com.nexus.api.shared.interfaces.rest.ProblemResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * A worker-only instance (ADR-030) keeps its HTTP server for health probes
 * only: every other path is 404, before authentication even runs - nothing of
 * the API is reachable through a worker by mistake.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
public class WorkerOnlyFilter extends OncePerRequestFilter {

    private final RuntimeRoles roles;
    private final ObjectMapper objectMapper;

    public WorkerOnlyFilter(RuntimeRoles roles, ObjectMapper objectMapper) {
        this.roles = roles;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return roles.api() || path.equals("/actuator/health") || path.startsWith("/actuator/health/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setStatus(HttpStatus.NOT_FOUND.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), ProblemResponse.of(HttpStatus.NOT_FOUND, "not_found",
                "This instance runs background work only."));
    }
}
