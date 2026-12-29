package com.pypocket.api;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/** Single-instance quotas. A global ceiling also bounds anonymous account churn. */
@Component
public class RequestQuota {
    private final Cache<String, AtomicInteger> users = Caffeine.newBuilder()
        .maximumSize(100_000).expireAfterWrite(Duration.ofMinutes(1)).build();
    private final ApiSettings settings;
    private long windowStarted = System.nanoTime();
    private int hourlyRequests;

    public RequestQuota(ApiSettings settings) { this.settings = settings; }

    public synchronized boolean allow(String uid) {
        long now = System.nanoTime();
        if (now - windowStarted >= Duration.ofHours(1).toNanos()) {
            windowStarted = now;
            hourlyRequests = 0;
        }
        if (hourlyRequests >= settings.requestsPerHour()) return false;
        var count = users.get(uid, key -> new AtomicInteger());
        if (count.get() >= settings.requestsPerMinute()) return false;
        count.incrementAndGet();
        hourlyRequests++;
        return true;
    }
}
