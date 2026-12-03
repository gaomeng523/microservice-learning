package com.meng.blog.blog;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 博客服务启动类
 */
@SpringBootApplication(scanBasePackages = {"com.meng.blog.blog", "com.meng.blog.common"})
@MapperScan("com.meng.blog.blog.mapper")
public class BlogServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(BlogServiceApplication.class, args);
    }
}
