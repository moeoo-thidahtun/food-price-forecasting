package com.thida.foodpriceforecasting.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
public class MonitoringSecurityConfiguration {

    // Keep the existing OAuth2 dependency while exposing this read-only demo.
    @Bean
    SecurityFilterChain monitoringSecurity(
            HttpSecurity http,
            @Value("${monitoring.cors.allowed-origin:http://localhost:5173}")
            String allowedOrigin) throws Exception {

        List<String> readOnlyPaths = List.of(
                "/api/regions",
                "/api/foods",
                "/api/monitoring",
                "/api/forecasts/latest");

        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(List.of(allowedOrigin));
        cors.setAllowedMethods(List.of("GET"));
        cors.setAllowedHeaders(List.of("Accept", "Content-Type"));

        UrlBasedCorsConfigurationSource source =
                new UrlBasedCorsConfigurationSource();

        for (String path : readOnlyPaths) {
            source.registerCorsConfiguration(path, cors);
        }

        return http
                .cors(configurer ->
                        configurer.configurationSource(source))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(
                                HttpMethod.GET,
                                readOnlyPaths.toArray(String[]::new))
                        .permitAll()
                        .anyRequest()
                        .denyAll())
                .build();
    }
}
