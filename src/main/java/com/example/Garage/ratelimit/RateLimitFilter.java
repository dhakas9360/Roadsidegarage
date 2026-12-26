package com.example.Garage.ratelimit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Caps how often one user (or one IP address, before sign-in) can call the expensive or abusable
 * endpoints. Runs right after JwtFilter, so signed-in callers are counted by account, not by IP:
 * people sharing a network don't share a limit. Static files and the page itself are never limited.
 *
 * The IP comes from X-Forwarded-For (set by Render's proxy), which a client can fake; that only lets
 * someone dodge the per-IP limits, while the per-account limits still hold.
 */
@Component
@RequiredArgsConstructor
public class RateLimitFilter extends OncePerRequestFilter {

    private final RateLimiter limiter;
    private final RateLimitProperties limits;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !limits.enabled() || !(path.startsWith("/api/") || path.startsWith("/auth/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        boolean post = "POST".equals(request.getMethod());
        String ip = clientIp(request);
        String user = currentUser();
        String who = user != null ? "user:" + user : "ip:" + ip;

        long wait = limiter.tryAcquire("api:" + who, limits.api());
        String message = "You're sending requests too quickly. Please wait %s and try again.";
        if (wait == 0 && post && path.startsWith("/auth/login")) {
            wait = limiter.tryAcquire("login-ip:" + ip, limits.loginIp());
            message = "Too many login attempts from this network. Please wait %s and try again.";
        } else if (wait == 0 && post && path.startsWith("/auth/register")) {
            wait = limiter.tryAcquire("register:" + ip, limits.register());
            message = "Too many new accounts from this network. Please try again in %s.";
        } else if (wait == 0 && post && path.startsWith("/api/ai/")) {
            wait = limiter.tryAcquire("ai:" + who, limits.ai());
            message = "You've used the AI suggestion a lot. Please wait %s, or pick the problem yourself.";
        } else if (wait == 0 && post && (path.startsWith("/api/bookings/place") || path.equals("/api/tows"))) {
            wait = limiter.tryAcquire("booking:" + who, limits.booking());
            message = "You're placing bookings too quickly. Please wait %s and try again.";
        }

        if (wait > 0) {
            reject(response, message.formatted(friendly(wait)), wait);
            return;
        }
        chain.doFilter(request, response);
    }

    /** 45 -> "45 seconds", 200 -> "4 minutes" */
    public static String friendly(long seconds) {
        if (seconds < 90) return seconds == 1 ? "1 second" : seconds + " seconds";
        long minutes = (seconds + 59) / 60;
        return minutes + " minutes";
    }

    static void reject(HttpServletResponse response, String message, long wait) throws IOException {
        response.setStatus(429);
        response.setHeader("Retry-After", String.valueOf(wait));
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"error\":\"" + message.replace("\"", "'") + "\"}");
    }

    private static String currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth == null || auth instanceof AnonymousAuthenticationToken || !auth.isAuthenticated() ? null : auth.getName();
    }

    static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) return forwarded.split(",")[0].trim();
        return request.getRemoteAddr();
    }
}
