package dev.promptgate;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.regex.Pattern;

/** Limit browser access to the local dashboard. Host headers do not authenticate callers. */
@Component
public final class LocalBrowserFilter extends OncePerRequestFilter {
    private static final Pattern LOCAL = Pattern.compile(
            "(?:127\\.0\\.0\\.1|localhost|\\[::1])(?::[0-9]{1,5})?", Pattern.CASE_INSENSITIVE);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws IOException, ServletException {
        response.setHeader("Content-Security-Policy", "frame-ancestors 'none'");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Cache-Control", "no-store");

        // Compare against the incoming Host including the published Compose port.
        String host = request.getHeader("Host");
        String origin = request.getHeader("Origin");
        if (host == null || !LOCAL.matcher(host).matches()
                || (origin != null && !origin.equalsIgnoreCase(request.getScheme() + "://" + host))) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        chain.doFilter(request, response);
    }
}
