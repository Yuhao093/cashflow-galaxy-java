package com.clashflow.cashflow.cache;

import com.clashflow.cashflow.config.CashFlowProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Optional;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.redis.core.ScanOptions;

/**
 * Redis 旁路缓存（Cache-Aside）：读时先查缓存、未命中查库后回填；
 * 可用 cashflow.redis-enabled=false 关闭，Redis 异常时也自动降级为直接查库。
 */
@Service
public class CacheService {

    private static final Logger log = LoggerFactory.getLogger(CacheService.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final boolean enabled;

    public CacheService(StringRedisTemplate redis, ObjectMapper objectMapper, CashFlowProperties properties) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.enabled = properties.isRedisEnabled();
    }

    public <T> Optional<T> get(String key, Class<T> type) {
        if (!enabled) {
            return Optional.empty();
        }
        try {
            String json = redis.opsForValue().get(key);
            if (json == null) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(json, type));
        } catch (Exception ex) {
            log.warn("redis cache get failed, key={}, fallback to db: {}", key, ex.getMessage());
            return Optional.empty();
        }
    }

    public void put(String key, Object value, Duration ttl) {
        if (!enabled) {
            return;
        }
        try {
            redis.opsForValue().set(key, objectMapper.writeValueAsString(value), ttl);
        } catch (Exception ex) {
            log.warn("redis cache put failed, key={}: {}", key, ex.getMessage());
        }
    }

    /**
     * 按前缀批量失效（新流水入库后刷新现金流看板缓存）。
     */
    public void evictByPrefix(String prefix) {
        if (!enabled) {
            return;
        }
        try {
            try (var cursor = redis.scan(ScanOptions.scanOptions().match(prefix + "*").count(128).build())) {
                List<String> batch = new ArrayList<>(128);
                while (cursor.hasNext()) {
                    batch.add(cursor.next());
                    if (batch.size() == 128) { redis.delete(batch); batch.clear(); }
                }
                if (!batch.isEmpty()) redis.delete(batch);
            }
        } catch (Exception ex) {
            log.warn("redis cache evict failed, prefix={}: {}", prefix, ex.getMessage());
        }
    }
}
