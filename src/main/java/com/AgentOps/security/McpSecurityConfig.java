package com.AgentOps.security;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.modelcontextprotocol.spec.ProtocolVersions;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration(proxyBeanMethods = false)
public class McpSecurityConfig {
    public static final String PATH = "/mcp";
    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]", "::1");
    private static final Set<String> INSPECTOR_ORIGINS = Set.of(
            "http://localhost:6274", "http://127.0.0.1:6274", "http://[::1]:6274");
    private static final Set<String> PROTOCOL_VERSIONS = Set.of(
            ProtocolVersions.MCP_2025_03_26, ProtocolVersions.MCP_2025_06_18, ProtocolVersions.MCP_2025_11_25);
    private static final int MAX_BODY_BYTES = 16 * 1024;

    @Bean
    @Order(2)
    SecurityFilterChain mcpFilterChain(HttpSecurity http, SecurityProblemHandler problems, JwtDecoder decoder,
            JwtAuthenticationConverter converter, MeterRegistry meters,
            @Value("${spring.ai.mcp.server.enabled:false}") boolean enabled) throws Exception {
        return http.securityMatcher(PATH)
                .cors(cors -> cors.disable())
                // This chain resolves bearer headers only. Session cookies never authenticate MCP.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .authorizeHttpRequests(auth -> auth.anyRequest().hasAnyRole("CUSTOMER", "SUPPORT", "ADMIN"))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(problems).accessDeniedHandler(problems))
                .oauth2ResourceServer(resource -> resource.authenticationEntryPoint(problems)
                        .jwt(jwt -> jwt.decoder(decoder).jwtAuthenticationConverter(converter)))
                .addFilterBefore(new BoundaryFilter(enabled, meters), BearerTokenAuthenticationFilter.class)
                .addFilterAfter(new PayloadFilter(), AuthorizationFilter.class)
                .build();
    }

    private static final class BoundaryFilter extends OncePerRequestFilter {
        private final boolean enabled;
        private final MeterRegistry meters;

        private BoundaryFilter(boolean enabled, MeterRegistry meters) {
            this.enabled = enabled;
            this.meters = meters;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if (!enabled) {
                response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            Timer.Sample timer = Timer.start(meters);
            try {
                var origins = Collections.list(request.getHeaders(HttpHeaders.ORIGIN));
                if (!LOCAL_HOSTS.contains(request.getServerName().toLowerCase(Locale.ROOT))
                        || !origins.isEmpty() && (origins.size() != 1 || !INSPECTOR_ORIGINS.contains(origins.getFirst()))) {
                    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    return;
                }
                chain.doFilter(request, response);
            } finally {
                int status = response.getStatus();
                if (status == 401 || status == 403) {
                    meters.counter("agentops.mcp.authorization.failures", "layer", "http").increment();
                }
                String method = switch (request.getMethod()) {
                    case "GET", "POST" -> request.getMethod();
                    default -> "OTHER";
                };
                timer.stop(meters.timer("agentops.mcp.request", "method", method, "status", Integer.toString(status)));
            }
        }
    }

    private static final class PayloadFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if (!"POST".equals(request.getMethod())) {
                response.setHeader(HttpHeaders.ALLOW, "POST");
                response.setStatus(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
                return;
            }
            var versions = Collections.list(request.getHeaders("MCP-Protocol-Version"));
            if (!versions.isEmpty() && (versions.size() != 1 || !PROTOCOL_VERSIONS.contains(versions.getFirst()))) {
                response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                return;
            }
            try {
                if (request.getContentType() == null
                        || !MediaType.APPLICATION_JSON.includes(MediaType.parseMediaType(request.getContentType()))) {
                    response.setStatus(HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE);
                    return;
                }
            } catch (IllegalArgumentException exception) {
                response.setStatus(HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE);
                return;
            }
            if (request.getContentLengthLong() > MAX_BODY_BYTES) {
                response.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
                return;
            }
            byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
            if (body.length > MAX_BODY_BYTES) {
                response.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
                return;
            }
            chain.doFilter(new HttpServletRequestWrapper(request) {
                @Override
                public ServletInputStream getInputStream() {
                    return new ServletInputStream() {
                        private final ByteArrayInputStream input = new ByteArrayInputStream(body);
                        @Override public int read() { return input.read(); }
                        @Override public int read(byte[] target, int offset, int length) { return input.read(target, offset, length); }
                        @Override public boolean isFinished() { return input.available() == 0; }
                        @Override public boolean isReady() { return true; }
                        @Override public void setReadListener(ReadListener listener) {
                            throw new UnsupportedOperationException("MCP reads request bodies synchronously.");
                        }
                    };
                }
            }, response);
        }
    }
}
