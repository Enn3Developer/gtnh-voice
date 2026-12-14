package com.enn3developer.gtnhvoice.server;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/** Per-key token-bucket rate limiter. */
final class TokenBucketRateLimiter {

    private final int capacity;
    private final double tokensPerMilli;
    private final LongSupplier clock;
    private final ConcurrentHashMap<UUID, Bucket> buckets = new ConcurrentHashMap<>();

    TokenBucketRateLimiter(int capacity, long refillIntervalMillis) {
        this(capacity, refillIntervalMillis, System::currentTimeMillis);
    }

    TokenBucketRateLimiter(int capacity, long refillIntervalMillis, LongSupplier clock) {
        this.capacity = capacity;
        this.tokensPerMilli = 1.0 / refillIntervalMillis;
        this.clock = clock;
    }

    boolean tryAcquire(UUID key) {
        long now = clock.getAsLong();
        Bucket bucket = buckets.computeIfAbsent(key, k -> new Bucket(capacity, now));
        return bucket.tryAcquire(now, capacity, tokensPerMilli);
    }

    void forget(UUID key) {
        buckets.remove(key);
    }

    private static final class Bucket {

        private double tokens;
        private long lastRefillMillis;

        Bucket(double tokens, long now) {
            this.tokens = tokens;
            this.lastRefillMillis = now;
        }

        synchronized boolean tryAcquire(long now, int capacity, double tokensPerMilli) {
            long elapsed = now - lastRefillMillis;
            if (elapsed > 0) {
                tokens = Math.min(capacity, tokens + elapsed * tokensPerMilli);
                lastRefillMillis = now;
            }
            if (tokens < 1.0) return false;

            tokens -= 1.0;
            return true;
        }
    }
}
