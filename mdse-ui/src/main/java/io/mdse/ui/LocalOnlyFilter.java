package io.mdse.ui;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

/**
 * Keeps other websites from using mdse-ui through the browser of the person who runs it. There is no sign-in that
 * would stop them.
 */
@Component
@RequiredArgsConstructor
public class LocalOnlyFilter extends OncePerRequestFilter {
    
    private static final Set<String> READS = Set.of("GET", "HEAD", "OPTIONS");
    
    private final UiSettings settings;
    
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("Content-Security-Policy",
                "default-src 'self'; frame-ancestors 'none'; form-action 'self'; base-uri 'none'; object-src 'none'");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Referrer-Policy", "same-origin");
        
        String host = request.getHeader("Host");
        if (host == null || !settings.allowedHosts().contains(host.replaceAll(":\\d+$", ""))) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN,
                    "Open mdse-ui as localhost, or add this name to MDSE_UI_ALLOWED_HOSTS");
        } else if (!READS.contains(request.getMethod()) && isFromAnotherSite(request, host)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "This came from another website");
        } else {
            chain.doFilter(request, response);
        }
    }
    
    private static boolean isFromAnotherSite(HttpServletRequest request, String host) {
        String origin = request.getHeader("Origin");
        if (origin != null) {
            return !origin.equals("http://" + host) && !origin.equals("https://" + host);
        }
        String site = request.getHeader("Sec-Fetch-Site");
        return site != null && !site.equals("same-origin") && !site.equals("none");
    }
}
