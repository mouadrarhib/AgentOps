package com.AgentOps.config;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.config.MeterFilter;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class ObservabilityMetricsConfig {
    private static final Set<String> HTTP_METHODS = Set.of("GET", "HEAD", "POST", "PUT", "PATCH",
            "DELETE", "OPTIONS", "TRACE", "CONNECT");

    @Bean
    MeterFilter boundHttpMethodTag() {
        return new MeterFilter() {
            @Override
            public Meter.Id map(Meter.Id id) {
                String method = id.getTag("method");
                if (id.getName().equals("http.server.requests") && method != null && !HTTP_METHODS.contains(method)) {
                    return id.withTag(io.micrometer.core.instrument.Tag.of("method", "OTHER"));
                }
                return id;
            }
        };
    }
}
