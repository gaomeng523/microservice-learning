package com.demo.order.controller;

import com.demo.order.feign.UserFeignClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 订单服务接口：调用用户服务，观察服务发现与负载均衡是否生效
 */
@RestController
@RequestMapping("/order")
public class OrderController {

    private final UserFeignClient userFeignClient;

    @Value("${server.port}")
    private String port;

    public OrderController(UserFeignClient userFeignClient) {
        this.userFeignClient = userFeignClient;
    }

    @GetMapping("/info")
    public Map<String, Object> info() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("caller", "demo-order-service");
        result.put("callerPort", port);
        result.put("user", userFeignClient.userInfo());
        return result;
    }

    @GetMapping("/greet")
    public Map<String, Object> greet(@RequestParam("name") String name) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("caller", "demo-order-service");
        result.put("user", userFeignClient.greet(name));
        return result;
    }
}
