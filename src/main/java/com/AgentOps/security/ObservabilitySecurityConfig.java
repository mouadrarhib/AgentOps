package com.AgentOps.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
public class ObservabilitySecurityConfig {
    private static final String USERNAME = "agentops-monitor";

    @Bean
    @Order(1)
    SecurityFilterChain observabilityFilterChain(HttpSecurity http, PasswordEncoder encoder,
            @Value("${security.observability.password:}") String password) throws Exception {
        if (!password.isEmpty() && (password.length() < 32 || password.isBlank())) {
            throw new IllegalStateException("OBSERVABILITY_PASSWORD must contain at least 32 characters.");
        }
        String passwordHash = password.isEmpty() ? null : encoder.encode(password);
        return http.securityMatcher(EndpointRequest.toAnyEndpoint())
                .authenticationManager(authentication -> {
                    if (passwordHash == null || !USERNAME.equals(authentication.getName())
                            || !encoder.matches(authentication.getCredentials().toString(), passwordHash)) {
                        throw new BadCredentialsException("Invalid monitoring credentials.");
                    }
                    return UsernamePasswordAuthenticationToken.authenticated(USERNAME, null,
                            AuthorityUtils.createAuthorityList("ROLE_OBSERVABILITY"));
                })
                .httpBasic(Customizer.withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/**").hasRole("OBSERVABILITY")
                        .requestMatchers(HttpMethod.HEAD, "/**").hasRole("OBSERVABILITY")
                        .anyRequest().denyAll())
                .build();
    }
}
