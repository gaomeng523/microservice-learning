package com.meng.blog.common.config;

import lombok.extern.slf4j.Slf4j;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.redisson.config.SingleServerConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

/**
 * Redisson 分布式锁客户端按需装配
 * <p>
 * 这里综合运用了三个条件注解：
 * 1. {@link ConditionalOnClass} 放在配置类头顶（避开方法返回类型触发类加载的坑）：
 *    只有显式引入 org.redisson:redisson 的服务才会装配，user-info-service 和网关自动跳过。
 * 2. {@link ConditionalOnProperty}：与 RedisUtil 共用 blog.cache.enabled 开关，设为 false 时一起关闭。
 * 3. {@link ConditionalOnMissingBean}：如果某个服务自己定制了 RedissonClient（如哨兵/集群模式），默认配置自动退让。
 */
@Slf4j
@Configuration
@ConditionalOnClass(Redisson.class)
@ConditionalOnProperty(prefix = "blog.cache", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RedissonConfig {

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnMissingBean(RedissonClient.class)
    public RedissonClient redissonClient(
            @Value("${spring.data.redis.host:127.0.0.1}") String host,
            @Value("${spring.data.redis.port:6379}") int port,
            @Value("${spring.data.redis.database:0}") int database,
            @Value("${spring.data.redis.password:}") String password) {
        Config config = new Config();
        SingleServerConfig serverConfig = config.useSingleServer()
                .setAddress("redis://" + host + ":" + port)
                .setDatabase(database)
                .setConnectionMinimumIdleSize(2)
                .setConnectionPoolSize(10);
        if (StringUtils.hasText(password)) {
            serverConfig.setPassword(password);
        }
        log.info("RedissonClient 已装配进 Spring 容器, address: redis://{}:{}, db: {}", host, port, database);
        return Redisson.create(config);
    }
}
