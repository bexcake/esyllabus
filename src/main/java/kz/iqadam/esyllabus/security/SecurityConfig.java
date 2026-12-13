package kz.iqadam.esyllabus.security;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;

@Configuration
public class SecurityConfig {

    static final String COURSE_CATALOG_READ = "COURSE_CATALOG_READ";

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            DigitalUniversityBearerAuthenticationFilter digitalUniversityBearerAuthenticationFilter,
            SecurityErrorResponseWriter securityErrorResponseWriter
    ) throws Exception {
        http
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(
                                "/",
                                "/error",
                                "/actuator",
                                "/actuator/**",
                                "/api/public/**",
                                "/swagger-ui.html",
                                "/swagger-ui/**",
                                "/v3/api-docs/**"
                        ).permitAll()
                        .requestMatchers(
                                "/api/me",
                                "/api/auth/me",
                                "/api/auth/session",
                                "/api/directory/sync-status",
                                "/api/auth/access-denied"
                        ).authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/courses", "/api/directory/degree-levels", "/api/directory/languages")
                        .hasAnyAuthority("ROLE_TEACHER", "ROLE_DIRECTOR", "ROLE_LIBRARIAN", COURSE_CATALOG_READ)
                        .requestMatchers(HttpMethod.POST, "/api/syllabi", "/api/syllabi/")
                        .hasAnyRole("TEACHER", "DIRECTOR")
                        .requestMatchers("/api/**").hasAnyRole("TEACHER", "DIRECTOR", "LIBRARIAN")
                        .anyRequest().authenticated()
                )
                .httpBasic(httpBasic -> httpBasic.disable())
                .formLogin(formLogin -> formLogin.disable())
                .headers(headers -> headers
                        .httpStrictTransportSecurity(hsts -> hsts
                                .maxAgeInSeconds(31536000)
                                .includeSubDomains(false))
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
                                        + "img-src 'self' data:; font-src 'self'; connect-src 'self'; "
                                        + "object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'self'"))
                        .frameOptions(frame -> frame.sameOrigin())
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy", "camera=(), microphone=(), geolocation=()")))
                .addFilterBefore(digitalUniversityBearerAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .exceptionHandling(exceptionHandling -> exceptionHandling
                        .authenticationEntryPoint((request, response, exception) -> securityErrorResponseWriter.write(
                                request,
                                response,
                                HttpServletResponse.SC_UNAUTHORIZED,
                                "AUTH_REQUIRED",
                                "Authentication is required"
                        ))
                        .accessDeniedHandler((request, response, exception) -> securityErrorResponseWriter.write(
                                request,
                                response,
                                HttpServletResponse.SC_FORBIDDEN,
                                "ACCESS_DENIED",
                                "Access denied"
                        )))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable());

        return http.build();
    }
}
