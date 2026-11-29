package com.unihub.backend.config;

import com.unihub.backend.filter.RateLimiterFilter;
import com.unihub.backend.controller.StripeWebhookController;
import com.unihub.backend.security.JwtAuthFilter;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthFilter jwtAuthFilter;
    private final RateLimiterFilter rateLimiterFilter;
    private final Environment environment;

    @Value("${spring.application.frontend-url}")
    private String frontendUrl;

    private static final String[] SWAGGER_WHITELIST = {
            "/v3/api-docs/**",
            "/swagger-ui/**",
            "/swagger-ui.html"
    };

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        boolean production = environment.acceptsProfiles(Profiles.of("prod"));
        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health/**", "/actuator/prometheus").permitAll()
                        .requestMatchers("/api/test").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/admin/email-deliveries").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/admin/workshops/*/audit-log",
                                "/api/v1/admin/workshops/*/attendances/export.csv").hasRole("ADMIN")
                        .requestMatchers("/api/v1/admin/workshops/*/staff/**", "/api/v1/admin/workshops/*/staff-policy",
                                "/api/v1/admin/workshops/*/checkin-handoffs/**").hasRole("ADMIN")
                        .requestMatchers("/api/v1/staff/**", "/api/v1/checkins/sync",
                                "/api/v1/workshops/*/attendees").hasRole("STAFF")
                        .requestMatchers("/api/v1/auth/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/certificates/verify/*").permitAll()
                        .requestMatchers("/api/v1/admin/workshops/*/feedback-summary",
                                "/api/v1/admin/workshops/*/certificates/**").hasRole("ADMIN")
                        .requestMatchers("/api/v1/me/registrations/*/feedback", "/api/v1/me/registrations/*/followup",
                                "/api/v1/me/registrations/*/certificate").hasRole("STUDENT")
                        .requestMatchers("/api/v1/telegram/webhook").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/admin/payments/*/refunds").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, StripeWebhookController.PATH)
                        .access((authentication, context) -> new AuthorizationDecision(!production &&
                                "STRIPE_SANDBOX".equals(environment.getProperty("app.payment-gateway.provider"))))
                        .requestMatchers(HttpMethod.POST, "/api/v1/payments/**")
                        .access((authentication, context) -> new AuthorizationDecision(!production &&
                                "MOCK".equals(environment.getProperty("app.payment-gateway.provider"))))
                        .requestMatchers(HttpMethod.GET, "/api/v1/workshops").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/workshops/*/waitlist/me").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/workshops/**").permitAll()
                        .requestMatchers(SWAGGER_WHITELIST).permitAll()
                        .anyRequest().authenticated())
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(rateLimiterFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public org.springframework.web.cors.CorsConfigurationSource corsConfigurationSource() {
        org.springframework.web.cors.CorsConfiguration configuration = new org.springframework.web.cors.CorsConfiguration();

        configuration.setAllowedOrigins(java.util.List.of(frontendUrl));

        // Basic method HTTP
        configuration.setAllowedMethods(java.util.List.of("GET", "POST", "PUT", "DELETE", "OPTIONS", "PATCH"));

        configuration.setAllowedHeaders(java.util.List.of("Authorization", "Content-Type", "Accept", "Idempotency-Key"));
        configuration.setExposedHeaders(java.util.List.of("X-Request-ID", "Retry-After"));

        configuration.setAllowCredentials(true);

        org.springframework.web.cors.UrlBasedCorsConfigurationSource source = new org.springframework.web.cors.UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
