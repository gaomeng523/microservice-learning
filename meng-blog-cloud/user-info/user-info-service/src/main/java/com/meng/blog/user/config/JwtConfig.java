package com.meng.blog.user.config;

import com.meng.blog.common.util.JWTUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 只有需要签发令牌的用户服务才注册 JWTUtils
 */
@Configuration
public class JwtConfig {

    @Bean
    public JWTUtils jwtUtils(@Value("${blog.jwt.secret}") String secret,
                             @Value("${blog.jwt.expiration:86400000}") long expiration) {
        return new JWTUtils(secret, expiration);
    }
}
