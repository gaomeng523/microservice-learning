package com.meng.blog.common.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * Redis 常用操作封装
 * <p>
 * 目标：业务代码只关心 key / value / 过期时间，不碰 RedisTemplate，也不关心序列化方式。
 * 统一用 JSON 存储（String 类型原样存），方便直接用 redis-cli 查看。
 * <p>
 * 双重条件装配：
 * 1. {@link ConditionalOnClass}：只有引入 spring-boot-starter-data-redis 的服务才考虑注册，
 *    没引的服务（如 user-info-service）扫描时自动跳过，不会因缺少 StringRedisTemplate 报错。
 * 2. {@link ConditionalOnProperty}：支持通过 blog.cache.enabled=false 一键关闭缓存 Bean；
 *    matchIfMissing=true 表示未配置该属性时默认开启。
 */
@Slf4j
@Component
@ConditionalOnClass(StringRedisTemplate.class)
@ConditionalOnProperty(prefix = "blog.cache", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RedisUtil {

    private final StringRedisTemplate redisTemplate;

    public RedisUtil(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
        log.info("RedisUtil 已装配进 Spring 容器");
    }

    /**
     * 写入并设置过期时间
     *
     * @param ttl 为 null 表示不过期
     */
    public void set(String key, Object value, Duration ttl) {
        String text = JsonUtil.toJson(value);
        if (ttl == null) {
            redisTemplate.opsForValue().set(key, text);
            return;
        }
        redisTemplate.opsForValue().set(key, text, ttl);
    }

    /**
     * 写入且不过期
     */
    public void set(String key, Object value) {
        set(key, value, null);
    }

    /**
     * 读取并反序列化为单个对象，不存在返回 null
     *
     * @param type 目标类型；传 String.class 时返回原始文本
     */
    public <T> T get(String key, Class<T> type) {
        String text = redisTemplate.opsForValue().get(key);
        if (text == null) {
            return null;
        }
        T result = JsonUtil.parseObject(text, type);
        if (result == null) {
            // 结构变更导致旧缓存解析失败：删掉让它回源重建，避免一直报错
            delete(key);
        }
        return result;
    }

    /**
     * 读取并反序列化为 List 集合，不存在返回 null
     */
    public <T> List<T> getList(String key, Class<T> elementType) {
        String text = redisTemplate.opsForValue().get(key);
        if (text == null) {
            return null;
        }
        List<T> result = JsonUtil.parseList(text, elementType);
        if (result == null) {
            delete(key);
        }
        return result;
    }

    public boolean hasKey(String key) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(key));
    }

    public boolean delete(String key) {
        return Boolean.TRUE.equals(redisTemplate.delete(key));
    }

    public boolean expire(String key, Duration ttl) {
        return Boolean.TRUE.equals(redisTemplate.expire(key, ttl));
    }

    /**
     * 剩余存活时间（秒），-1 永不过期，-2 key 不存在
     */
    public Long getExpire(String key) {
        return redisTemplate.getExpire(key);
    }

    /**
     * key 不存在时才写入（SETNX + 过期），用于互斥重建缓存、简单分布式锁
     */
    public boolean setIfAbsent(String key, String value, Duration ttl) {
        return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(key, value, ttl));
    }
}
