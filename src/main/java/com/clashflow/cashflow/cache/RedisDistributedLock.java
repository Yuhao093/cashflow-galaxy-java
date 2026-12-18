package com.clashflow.cashflow.cache;

import com.clashflow.cashflow.config.CashFlowProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 基于 Redis SET NX PX 的分布式锁，解锁使用 Lua 脚本保证「校验持有者 + 删除」原子性。
 * Redis 不可用时降级为同进程 ReentrantLock，保证单机仍可用。
 */
@Component
public class RedisDistributedLock {

    private static final Logger log = LoggerFactory.getLogger(RedisDistributedLock.class);

    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redis;
    private final boolean redisEnabled;
    private final ConcurrentHashMap<String, ReentrantLock> localLocks = new ConcurrentHashMap<>();

    public RedisDistributedLock(StringRedisTemplate redis, CashFlowProperties properties) {
        this.redis = redis;
        this.redisEnabled = properties.isRedisEnabled();
    }

    public Handle tryLock(String key, Duration ttl) {
        String token = UUID.randomUUID().toString();
        if (!redisEnabled) {
            return localLock(key, token);
        }
        try {
            Boolean acquired = redis.opsForValue().setIfAbsent(key, token, ttl);
            return new Handle(this, key, token, Boolean.TRUE.equals(acquired), null);
        } catch (Exception ex) {
            log.warn("redis lock unavailable, degrade to local lock, key={}: {}", key, ex.getMessage());
            return localLock(key, token);
        }
    }

    private Handle localLock(String key, String token) {
        ReentrantLock local = localLocks.computeIfAbsent(key, k -> new ReentrantLock());
        boolean acquired = local.tryLock();
        return new Handle(this, key, token, acquired, acquired ? local : null);
    }

    private void release(Handle handle) {
        if (handle.localLock != null) {
            handle.localLock.unlock();
            return;
        }
        try {
            redis.execute(UNLOCK_SCRIPT, List.of(handle.key), handle.token);
        } catch (Exception ex) {
            log.warn("redis unlock failed, key={}, lock expires by ttl: {}", handle.key, ex.getMessage());
        }
    }

    public static class Handle implements AutoCloseable {

        private final RedisDistributedLock owner;
        private final String key;
        private final String token;
        private final boolean acquired;
        private final ReentrantLock localLock;
        private final AtomicBoolean closed = new AtomicBoolean(false);

        private Handle(RedisDistributedLock owner, String key, String token, boolean acquired, ReentrantLock localLock) {
            this.owner = owner;
            this.key = key;
            this.token = token;
            this.acquired = acquired;
            this.localLock = localLock;
        }

        public boolean isAcquired() {
            return acquired;
        }

        @Override
        public void close() {
            if (acquired && closed.compareAndSet(false, true)) {
                owner.release(this);
            }
        }
    }
}
