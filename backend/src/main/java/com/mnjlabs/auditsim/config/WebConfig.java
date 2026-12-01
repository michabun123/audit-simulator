package com.mnjlabs.auditsim.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * The UI is a separate application. In production it calls the API through its own nginx reverse proxy
 * (same origin, no CORS); CORS is only needed when the frontend dev server calls the API directly.
 */
@Configuration
@EnableConfigurationProperties(AuditProperties.class)   // also available in @WebMvcTest slices
public class WebConfig implements WebMvcConfigurer {

    private final AuditProperties props;

    public WebConfig(AuditProperties props) {
        this.props = props;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins(props.corsAllowedOrigins().toArray(String[]::new))
                .allowedMethods("GET", "POST");
    }
}
