package com.computehub.quota;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Component
@ConditionalOnProperty(name = "computehub.infra.mode", havingValue = "memory", matchIfMissing = true)
public class InMemoryQuotaCacheStore implements QuotaCacheStore {

    private final ConcurrentHashMap<String, Entry> store = new ConcurrentHashMap<>();
    private final AtomicInteger broadcastCount = new AtomicInteger(0);
    private volatile boolean failNextDelete = false;

    @Override
    public Optional<String> get(String key) {
        Entry e = store.get(key);
        if (e == null) return Optional.empty();
        if (System.currentTimeMillis() > e.expireAtMs) {
            store.remove(key);
            return Optional.empty();
        }
        return Optional.of(e.value);
    }

    @Override
    public void set(String key, String value, long ttlSeconds) {
        store.put(key, new Entry(value, System.currentTimeMillis() + ttlSeconds * 1000L));
    }

    @Override
    public void delete(String key) {
        if (failNextDelete) {
            failNextDelete = false;
            throw new RuntimeException("Simulated Redis delete failure for key=" + key);
        }
        store.remove(key);
    }

    @Override
    public void publishEvict(String channel, String packageIdKey) {
        broadcastCount.incrementAndGet();
    }

    public void injectNextDeleteFailure() {
        this.failNextDelete = true;
    }

    public int getBroadcastCount() {
        return broadcastCount.get();
    }

    private record Entry(String value, long expireAtMs) {}
}
