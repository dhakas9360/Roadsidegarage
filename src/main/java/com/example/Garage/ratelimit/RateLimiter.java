package com.example.Garage.ratelimit;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Token buckets kept in this server's memory, one per key ("login:alice", "api:user:42", ...).
 * Each bucket starts full and refills continuously, so short bursts pass and sustained floods don't.
 * With several server instances each keeps its own buckets; a shared store would be needed to count
 * across them.
 */
@Component
public class RateLimiter {

    /** Memory guard against floods of made-up keys (e.g. spoofed IPs): beyond this, start over. */
    static final int MAX_BUCKETS = 100_000;
    /** Callers choose usernames and forwarded IPs, so don't store huge ones. */
    static final int MAX_KEY_LENGTH = 200;

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

    /** Takes one token. Returns 0 if allowed, otherwise the seconds to wait before trying again. */
    public long tryAcquire(String key, RateLimitProperties.Rule rule) {
        return bucket(key, rule).take();
    }

    public void reset(String key) {
        buckets.remove(key.length() > MAX_KEY_LENGTH ? key.substring(0, MAX_KEY_LENGTH) : key);
    }

    private Bucket bucket(String key, RateLimitProperties.Rule rule) {
        if (key.length() > MAX_KEY_LENGTH) key = key.substring(0, MAX_KEY_LENGTH);
        if (buckets.size() > MAX_BUCKETS) buckets.clear();
        return buckets.computeIfAbsent(key, k -> new Bucket(rule));
    }

    /** Forget buckets that have filled up again: a full bucket behaves exactly like a new one. */
    @Scheduled(fixedDelay = 5 * 60 * 1000)
    void evictIdle() {
        buckets.values().removeIf(Bucket::isFull);
    }

    int size() {
        return buckets.size();
    }

    static final class Bucket {
        private final double capacity;
        private final double tokensPerNano;
        private double tokens;
        private long updated = System.nanoTime();

        Bucket(RateLimitProperties.Rule rule) {
            capacity = rule.capacity();
            tokensPerNano = rule.capacity() / (rule.periodSeconds() * 1e9);
            tokens = capacity;
        }

        synchronized long take() {
            refill();
            if (tokens >= 1) {
                tokens -= 1;
                return 0;
            }
            return Math.max(1, (long) Math.ceil((1 - tokens) / tokensPerNano / 1e9));
        }

        synchronized boolean isFull() {
            refill();
            return tokens >= capacity;
        }

        private void refill() {
            long now = System.nanoTime();
            tokens = Math.min(capacity, tokens + (now - updated) * tokensPerNano);
            updated = now;
        }
    }
}
