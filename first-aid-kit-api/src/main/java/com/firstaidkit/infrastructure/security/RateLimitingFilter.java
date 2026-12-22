package com.firstaidkit.infrastructure.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Set;

@Component
@Slf4j
public class RateLimitingFilter extends OncePerRequestFilter {

    /**
     * Endpoints that take a password, send mail to an address or mint a session. Everything else is
     * behind authentication and needs no per-IP brake of its own.
     */
    static final Set<String> RATE_LIMITED_PATHS = Set.of(
            "/api/auth/login",
            "/api/auth/register",
            "/api/auth/refresh",
            "/api/auth/logout",
            "/api/auth/forgot-password",
            "/api/auth/reset-password",
            "/api/auth/resend-verification",
            "/api/auth/change-password"
    );

    /**
     * The path as Spring routes it — decoded, without ;parameters. Matching the raw request URI let
     * {@code /api/auth/%6Cogin} reach the login endpoint while counting nothing.
     */
    private static final UrlPathHelper PATH_HELPER = new UrlPathHelper();

    /**
     * Bounded and expiring. The old map grew forever: one entry per (IP, path) ever seen, and with a
     * client-chosen key that was a memory leak anyone could drive.
     */
    private final Cache<String, Bucket> buckets = Caffeine.newBuilder()
            .maximumSize(100_000)
            .expireAfterAccess(Duration.ofMinutes(10))
            .build();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${app.rate-limit.requests-per-minute:20}")
    private int requestsPerMinute;

    @Value("${app.rate-limit.enabled:true}")
    private boolean rateLimitEnabled;

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain
    )
            throws ServletException, IOException {

        if (!rateLimitEnabled) {
            filterChain.doFilter(request, response);
            return;
        }

        String path = PATH_HELPER.getPathWithinApplication(request);

        if (!RATE_LIMITED_PATHS.contains(path)) {
            filterChain.doFilter(request, response);
            return;
        }

        String clientIp = clientIp(request);
        String key = ClientNetwork.key(clientIp) + ":" + path;

        Bucket bucket = buckets.get(key, k -> createBucket());

        if (bucket.tryConsume(1)) {
            filterChain.doFilter(request, response);
        } else {
            log.warn("Rate limit exceeded for IP: {} on path: {}", clientIp, path);
            sendRateLimitExceededResponse(response, path);
        }
    }

    private Bucket createBucket() {
        Bandwidth limit = Bandwidth.builder()
                .capacity(requestsPerMinute)
                .refillGreedy(requestsPerMinute, Duration.ofMinutes(1))
                .build();
        return Bucket.builder()
                .addLimit(limit)
                .build();
    }

    /**
     * The client's address for the bucket key.
     *
     * <p>⚠️ Never {@code X-Forwarded-For}: its leftmost value is whatever the client wrote, so a new
     * value per request meant a fresh bucket per request and no limit at all. {@code getRemoteAddr()}
     * is no better here — the {@code framework} forwarded-header strategy fills it from that same header.
     * Cloudflare overwrites {@code CF-Connecting-IP} with the real address, and the origin firewall lets
     * only Cloudflare in, so that header is the one the client cannot choose. Without it (local runs)
     * the socket address is all there is.
     */
    static String clientIp(HttpServletRequest request) {
        String cfConnectingIp = request.getHeader("CF-Connecting-IP");
        if (cfConnectingIp != null && !cfConnectingIp.isBlank()) {
            return cfConnectingIp.trim();
        }
        return request.getRemoteAddr();
    }

    private void sendRateLimitExceededResponse(HttpServletResponse response, String path) throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);

        Map<String, Object> body = Map.of(
                "status", 429,
                "message", "Too many requests. Please try again later.",
                "timestamp", OffsetDateTime.now().toString(),
                "path", path
        );

        objectMapper.writeValue(response.getOutputStream(), body);
    }
}
