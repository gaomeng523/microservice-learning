package com.demo.order.feign;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.Map;

/**
 * 用户服务远程调用：写服务名而不是 IP，才会经过注册中心与负载均衡
 */
@FeignClient(name = "demo-user-service")
public interface UserFeignClient {

    @GetMapping("/user/info")
    Map<String, Object> userInfo();

    /** @RequestParam 会被拼成查询参数：GET /user/greet?name=xxx */
    @GetMapping("/user/greet")
    Map<String, Object> greet(@RequestParam("name") String name);
}
