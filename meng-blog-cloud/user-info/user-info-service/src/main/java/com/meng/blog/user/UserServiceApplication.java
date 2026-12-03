package com.meng.blog.user;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * 用户服务启动类
 * <p>
 * scanBasePackages 要包含 com.meng.blog.common：统一返回与全局异常处理放在 common-web 模块里，
 * 默认扫描范围只到 com.meng.blog.user，不显式加扫就扫不到。
 */
@SpringBootApplication(scanBasePackages = {"com.meng.blog.user", "com.meng.blog.common"})
@EnableFeignClients(basePackages = "com.meng.blog")
@MapperScan("com.meng.blog.user.mapper")
public class UserServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(UserServiceApplication.class, args);
    }
}
