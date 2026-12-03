package com.demo.user.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 用户服务接口：返回当前实例信息，用于观察注册、负载均衡与配置刷新
 */
@RestController
@RequestMapping("/user")
@RefreshScope
public class UserController {

    /** 当前实例端口，多实例启动时用来区分请求落到了哪一台 */
    @Value("${server.port}")
    private String port;

    /** 来自 Nacos 的配置，读取不到时使用默认值 */
    @Value("${demo.welcome:未从 Nacos 读到配置}")
    private String welcome;

    @GetMapping("/info")
    public Map<String, Object> info() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("service", "demo-user-service");
        result.put("port", port);
        result.put("welcome", welcome);
        return result;
    }

    @GetMapping("/greet")
    public Map<String, Object> greet(@RequestParam("name") String name) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("service", "demo-user-service");
        result.put("port", port);
        result.put("message", "你好，" + name + "，这次请求落到了 " + port);
        return result;
    }
}
