# OpenFeign：服务间调用

## 1. 解决什么问题

服务间调用最初用 `RestTemplate` + 手写 URL，问题是地址写死、参数拼接难维护。Feign 的做法是**声明一个接口**，调用方像调本地方法一样调远程服务，HTTP 细节由框架生成。

## 2. 最小用法

```java
// 1. 启动类开启扫描
@EnableFeignClients

// 2. 声明接口：写服务名，不写 IP
@FeignClient(name = "demo-user-service")
public interface UserFeignClient {
    @GetMapping("/user/info")
    Map<String, Object> userInfo();
}

// 3. 直接注入使用
```

`name` 是 Nacos 里的服务名，Feign 会在调用时向注册中心要实例列表，再经负载均衡挑一台。

## 3. 契约模式（本项目用的）

参考项目 bite-framework-java 里，Feign 接口不写在消费方，而是抽到 `xxx-api` 模块：

- `bite-admin-api` 里定义 `DictionaryFeignClient`（接口 + DTO）
- 服务提供方的 Controller **实现**这个接口
- 消费方（如 portal）依赖 `bite-admin-api`，直接注入接口

好处：路径、参数、返回类型只写一遍，两端不可能不一致。

## 4. 和负载均衡的关系

- 写 IP:端口 → 绕过注册中心和负载均衡，多加一台实例也分担不到流量
- 写服务名 → 走 `Spring Cloud LoadBalancer`，默认策略是轮询
- 网关里的 `lb://demo-user-service` 是同一套机制，只是换成了网关的过滤器在选实例

## 5. 踩过的坑

- **`No instances available for xxx`**：注册中心里没有该服务的在线实例。先确认提供方启动成功、服务名拼写一致
- **服务名大小写/连字符**：`demo-user-service` 和 `demo_user_service` 是两个服务
- **启动类没加 `@EnableFeignClients`**：接口不会被代理，注入时报找不到 Bean
- **返回 500 但提供方日志没有请求**：说明请求根本没发出去，问题在服务发现或负载均衡，不在业务代码
- **本地多实例调试**：两个实例要分别注册为同一个服务名，只改端口，观察返回值里的端口是否交替即可验证轮询
