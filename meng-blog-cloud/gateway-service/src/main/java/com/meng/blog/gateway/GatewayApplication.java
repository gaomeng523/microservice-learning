package com.meng.blog.gateway;

import com.meng.blog.common.util.JWTUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

/**
 * 网关启动类
 * <p>
 * 不扫描 com.meng.blog.common，避免把 common-web 里基于 Servlet 的
 * 全局异常处理/统一返回带进来；JWTUtils 只在这里手动注册成 Bean。
 */
@SpringBootApplication
public class GatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }

    @Bean
    public JWTUtils jwtUtils(@Value("${blog.jwt.secret}") String secret,
                             @Value("${blog.jwt.expiration:86400000}") long expiration) {
        return new JWTUtils(secret, expiration);
    }
}
