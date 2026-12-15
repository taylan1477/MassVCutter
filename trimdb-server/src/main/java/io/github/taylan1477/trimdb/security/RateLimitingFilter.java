package io.github.taylan1477.trimdb.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Component
public class RateLimitingFilter extends OncePerRequestFilter {

    private static final long WINDOW_MS = 60_000L;
    private static final int MAX_BUCKET_ENTRIES = 10_000;
    private static final Set<String> WRITE_METHODS = Set.of("POST", "PUT", "DELETE", "PATCH");

    private final boolean enabled;
    private final int requestsPerMinute;
    private final int writeRequestsPerMinute;
    private final boolean trustProxy;
    private final ConcurrentHashMap<String, WindowBucket> buckets = new ConcurrentHashMap<>();

    public RateLimitingFilter(boolean enabled, int requestsPerMinute, int writeRequestsPerMinute) {
        this(enabled, requestsPerMinute, writeRequestsPerMinute, false);
    }

    @Autowired
    public RateLimitingFilter(
            @Value("${trimdb.rate-limit.enabled:true}") boolean enabled,
            @Value("${trimdb.rate-limit.requests-per-minute:60}") int requestsPerMinute,
            @Value("${trimdb.rate-limit.write-requests-per-minute:15}") int writeRequestsPerMinute,
            @Value("${trimdb.rate-limit.trust-proxy:false}") boolean trustProxy) {
        this.enabled = enabled;
        this.requestsPerMinute = requestsPerMinute;
        this.writeRequestsPerMinute = writeRequestsPerMinute;
        this.trustProxy = trustProxy;
    }

    public void reset() {
        buckets.clear();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!enabled) {
            return true;
        }
        return "/api/health".equals(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        boolean isWrite = WRITE_METHODS.contains(request.getMethod());
        int limit = isWrite ? writeRequestsPerMinute : requestsPerMinute;
        String clientIp = extractClientIp(request);
        String key = clientIp + (isWrite ? ":WRITE" : ":READ");

        long now = System.currentTimeMillis();
        if (buckets.size() >= MAX_BUCKET_ENTRIES) {
            buckets.entrySet().removeIf(e -> now - e.getValue().windowStartMs >= WINDOW_MS);
            if (buckets.size() >= MAX_BUCKET_ENTRIES) {
                buckets.clear();
            }
        }

        WindowBucket bucket = buckets.compute(key, (k, existing) -> {
            if (existing == null || now - existing.windowStartMs >= WINDOW_MS) {
                return new WindowBucket(now, new AtomicInteger(1));
            }
            existing.count.incrementAndGet();
            return existing;
        });

        int currentCount = bucket.count.get();
        if (currentCount > limit) {
            long retryAfterSec = Math.max(1L, (WINDOW_MS - (now - bucket.windowStartMs)) / 1000L);
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader("Retry-After", String.valueOf(retryAfterSec));
            response.setContentType("application/json");
            response.getWriter().write(
                    "{\"error\":\"RATE_LIMITED\",\"message\":\"Too many requests. Please slow down.\",\"retryAfterSeconds\":"
                            + retryAfterSec + "}"
            );
            return;
        }

        filterChain.doFilter(request, response);
    }

    private String extractClientIp(HttpServletRequest request) {
        if (trustProxy) {
            String cfIp = request.getHeader("CF-Connecting-IP");
            if (cfIp != null && !cfIp.isBlank()) {
                return cfIp.trim();
            }
            String realIp = request.getHeader("X-Real-IP");
            if (realIp != null && !realIp.isBlank()) {
                return realIp.trim();
            }
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                // Trust rightmost proxy-appended IP, never client-controlled leftmost hop
                String[] parts = forwarded.split(",");
                for (int i = parts.length - 1; i >= 0; i--) {
                    String candidate = parts[i].trim();
                    if (!candidate.isEmpty()) {
                        return candidate;
                    }
                }
            }
        }
        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
    }

    private static final class WindowBucket {
        final long windowStartMs;
        final AtomicInteger count;

        WindowBucket(long windowStartMs, AtomicInteger count) {
            this.windowStartMs = windowStartMs;
            this.count = count;
        }
    }
}
