package kz.iqadam.esyllabus.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import kz.iqadam.esyllabus.config.HttpRequestLoggingFilter;
import kz.iqadam.esyllabus.integration.digital.DigitalUniversityDirectoryCacheService;
import kz.iqadam.esyllabus.integration.digital.DigitalUniversityUserTokenRegistry;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class DigitalUniversityBearerAuthenticationFilter extends OncePerRequestFilter {

    private final DigitalUniversityJwtService jwtService;
    private final DigitalUniversityUserProvisioningService userProvisioningService;
    private final DigitalUniversityUserTokenRegistry userTokenRegistry;
    private final DigitalUniversityDirectoryCacheService directoryCacheService;
    private final SecurityErrorResponseWriter securityErrorResponseWriter;
    private final EsyllabusSessionService sessions;

    public DigitalUniversityBearerAuthenticationFilter(
            DigitalUniversityJwtService jwtService,
            DigitalUniversityUserProvisioningService userProvisioningService,
            DigitalUniversityUserTokenRegistry userTokenRegistry,
            DigitalUniversityDirectoryCacheService directoryCacheService,
            SecurityErrorResponseWriter securityErrorResponseWriter,
            EsyllabusSessionService sessions
    ) {
        this.jwtService = jwtService;
        this.userProvisioningService = userProvisioningService;
        this.userTokenRegistry = userTokenRegistry;
        this.directoryCacheService = directoryCacheService;
        this.securityErrorResponseWriter = securityErrorResponseWriter;
        this.sessions = sessions;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        var token = bearerToken(request);
        if (token == null) {
            filterChain.doFilter(request, response);
            return;
        }

        try {
            DigitalUniversityJwtClaims claims;
            String bridgeBearer;
            if (token.startsWith(EsyllabusSessionService.PREFIX)) {
                var session = sessions.authenticate(token);
                claims = session.identity();
                bridgeBearer = session.bridgeBearer();
            } else {
                claims = jwtService.verify(token);
                bridgeBearer = token;
                request.setAttribute(EsyllabusSessionService.BRIDGE_CLAIMS, claims);
                userTokenRegistry.remember(token, claims);
                directoryCacheService.requestRefreshWhenTokenAvailable("user-token");
            }
            var user = userProvisioningService.provision(claims, bridgeBearer);
            var authorities = user.roles().stream()
                    .map(RoleNormalizer::toAuthority)
                    .map(SimpleGrantedAuthority::new)
                    .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
            if (user.courseCatalogReadOnly()) {
                authorities.add(new SimpleGrantedAuthority(SecurityConfig.COURSE_CATALOG_READ));
            }
            var authentication = new UsernamePasswordAuthenticationToken(user.email(), bridgeBearer, authorities);
            authentication.setDetails(user);
            SecurityContextHolder.getContext().setAuthentication(authentication);
            request.setAttribute(HttpRequestLoggingFilter.AUTHENTICATED_USER_ATTRIBUTE, user.email());
            filterChain.doFilter(request, response);
        } catch (BadCredentialsException exception) {
            SecurityContextHolder.clearContext();
            securityErrorResponseWriter.write(
                    request,
                    response,
                    HttpServletResponse.SC_UNAUTHORIZED,
                    "INVALID_TOKEN",
                    "Authentication failed"
            );
        }
    }

    private String bearerToken(HttpServletRequest request) {
        var authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        var token = authorization.substring(7).trim();
        return token.isBlank() ? null : token;
    }
}
