# Spring Cloud Gateway

## 1. 解决什么问题

微服务拆分后，浏览器不可能记住每个服务的地址，也不该直接访问内部服务。网关做三件事：

- **统一入口**：前端只访问一个域名/端口，路由由网关决定
- **横切能力收口**：鉴权、日志、限流、跨域、灰度，写一次对所有服务生效
- **隐藏内部结构**：对外路径 `/user/**`，内部是哪个服务、几台实例，前端不需要知道

## 2. 一个网关模块的最小结构

依赖三件套：

```xml
spring-cloud-starter-gateway          <!-- 网关本体，WebFlux 栈 -->
spring-cloud-starter-alibaba-nacos-discovery
spring-cloud-starter-loadbalancer     <!-- lb:// 需要它 -->
```

配置文件要拆成两个，这是 `bootstrap.yml` 存在的典型场景：

| 文件 | 放什么 | 原因 |
|---|---|---|
| `bootstrap.yml` | 服务名、Nacos 地址、账号 | 连不上 Nacos 就拉不到任何配置 |
| `application.yml` | 路由规则 | 业务配置，可搬到 Nacos 动态下发 |

启动类不需要 `@EnableDiscoveryClient`，`spring-cloud-starter-alibaba-nacos-discovery` 自动装配即可；也不要用 `spring-boot-starter-web`，Gateway 基于 WebFlux，两者冲突。

## 3. 路由规则：一条路由的四个字段

```yaml
routes:
  - id: demo-user-service            # ① 标识，日志和报错里显示
    uri: lb://demo-user-service      # ② 目标：服务名 + 负载均衡
    predicates:                      # ③ 条件：什么请求走这条
      - Path=/user/**
    filters:                         # ④ 加工：转发前后做什么
      - AddRequestHeader=X-Gateway, demo-gateway
```

匹配过程：按顺序逐条检查断言，**命中第一条就转发**，后续不再检查。

- 全部不命中 → **404**（没有路由匹配）
- 命中但 `lb://` 找不到实例 → **503**（路由没问题，后端没实例）

这两个状态码是排查的分水岭：404 查配置，503 查注册中心和服务是否启动。

常用断言：`Path`、`Method`、`Header`、`Query`、`Host`、`After/Before`。同一条路由写多个断言是与（AND）关系。

常用过滤器：`StripPrefix`（去掉几段路径）、`AddRequestHeader`、`RewritePath`、`Retry`、`RequestRateLimiter`。

`StripPrefix=1` 的数字是「去掉几段」。写错了会出现「路由命中、后端 404」——网关转发到了错误路径，很容易误判为网关故障。

## 4. 显式路由 vs 自动路由

`discovery.locator.enabled: true` 会让网关按注册中心的服务列表自动生成路由，规则是 `/{服务名}/**`：

```
/demo-user-service/user/info  →  用户服务收到 /user/info
```

| | 显式路由 | 自动路由 |
|---|---|---|
| 配置 | 手写 `routes` | 无需写，自动生成 |
| 路径 | 自定义，如 `/user/**` | 固定带服务名 |
| 过滤器 | 可按路由配 | 只能用全局配置 |

学习时关掉自动路由（`enabled: false`），否则路径写错也能被自动匹配，分不清是哪条规则生效；生产也基本用显式路由，因为路径形态、鉴权、灰度都要可控。

## 5. 两种过滤器

| | `GlobalFilter` | `GatewayFilter`（自定义工厂） |
|---|---|---|
| 范围 | 所有路由，`@Component` 即生效 | 只对引用它的路由生效 |
| 参数 | 一般不需要 | 路由配置里可传参 |
| 场景 | 日志、traceId、鉴权、限流 | 去前缀、加特定 header、老接口兼容 |

自定义 `GatewayFilter` 的写法：继承 `AbstractGatewayFilterFactory<Config>`，类名必须以 `GatewayFilterFactory` 结尾，配置里按「类名去掉后缀」引用，比如 `AddTenantHeader=tenantA`。

两者**不是两套机制**：请求命中路由后，网关把该路由的 `GatewayFilter` 与所有 `GlobalFilter` 合成一条链，按 `getOrder()` 排序执行。

过滤器分两个时机：

```java
return chain.filter(exchange)      // 请求阶段：能改请求
        .then(Mono.fromRunnable(() -> { /* 响应阶段：能读状态码、算耗时 */ }));
```

## 6. 响应式：为什么要返回 Mono\<Void\>

- `Mono<T>`：0 或 1 个结果的异步序列；`Mono<Void>` 表示「只有完成信号，没有值」，即一个动作
- `chain.filter(exchange)` 返回的 `Mono<Void>` 代表「整个请求处理完成」，`.then(...)` 表示它完成后再执行后续
- `Mono` 是**惰性**的：只组装不执行，必须被框架订阅；忘了 `return` 会导致请求永远不返回
- 运行时严禁 `.block()`：会抛 `block()/blockFirst() ... not supported in thread reactor-http-nio-x`。测试里可以 `.block()` 等待结果

## 7. 怎么写单元测试

不启动 Spring、不连 Nacos，两种思路：

**全局过滤器**：`MockServerWebExchange.from(MockServerHttpRequest.get("/user/info").build())` 造请求，直接调 `filter()`，用一个捕获式的 `GatewayFilterChain` 记录放行情况。日志断言可以挂 logback 的 `ListAppender`。

**路由过滤器**：从工厂 `apply` 出过滤器再执行：

```java
GatewayFilter filter = new StripPrefixGatewayFilterFactory().apply(config);
filter.filter(exchange("/api/user/info"), chain).block();
```

断言要点：`StripPrefix` 是 `exchange.mutate()` 生成**新对象**，必须用 `AtomicReference` 捕获传给 `chain` 的 exchange，断言原对象会误判为没生效。

## 8. 踩过的坑

- `AddRequestHeaderGatewayFilterFactory.Config` 不存在，配置类是父类的 `AbstractNameValueGatewayFilterFactory.NameValueConfig`（`AddRequestHeader` / `SetRequestHeader` / `AddRequestParameter` 共用）
- Feign 的 `Decoder` 在 `feign.codec` 包，不在 `feign` 包
- `spring-boot-starter-test` 不含 `reactor-test`，想用 `StepVerifier` 要单独加依赖
- 单测里断言「日志有没有打印」比断言返回值更能证明过滤器真的执行了

## 9. 路由托管到 Nacos：改路由不重启

路由从本地 `application.yml` 搬到 Nacos 后，改路由不用重新打包、不用重启。

配置放哪：

| 位置 | 内容 | 原因 |
|---|---|---|
| `bootstrap.yml` | `spring.application.name`、`profiles.active`、Nacos 地址 | 不连上 Nacos 什么都拉不到 |
| Nacos `demo-gateway-dev.yaml` | 整个 `spring.cloud.gateway` 块 | 可动态刷新 |
| 本地 `application.yml` | 只剩日志级别 | 减轻本地与远端配置的混淆 |

Data ID 规则：`${spring.application.name}-${spring.profiles.active}.${file-extension}`，本例是 `demo-gateway-dev.yaml`，Group `DEFAULT_GROUP`。

```yaml
spring:
  cloud:
    gateway:
      discovery:
        locator:
          enabled: false
      routes:
        - id: demo-user-service
          uri: lb://demo-user-service
          predicates:
            - Path=/user/**
          filters:
            - AddRequestHeader=X-Gateway, demo-gateway

        - id: demo-order-service
          uri: lb://demo-order-service
          predicates:
            - Path=/order/**
          filters:
            - AddRequestHeader=X-Gateway, demo-gateway
```

生效链路：

```
Nacos 发布配置
  → 长连接 ConfigChangeNotify
  → NacosContextRefresher
  → EnvironmentChangeEvent
  → ConfigurationPropertiesRebinder 重新绑定 GatewayProperties
  → RouteRefreshListener 发出 RefreshRoutesEvent
  → PropertiesRouteDefinitionLocator 重建路由表
```

要点：`GatewayProperties` 是 `@ConfigurationProperties`，`spring-cloud-starter-alibaba-nacos-config` 的刷新已经能触发这条链，所以**不需要给路由加 `@RefreshScope`**，也不需要重启。

实测（网关 PID 27156 全程未变）：

| 操作 | 结果 |
|---|---|
| 启动（路由全部来自 Nacos） | `/user/info` 200、`/order/info` 200 |
| 发布新增 `/api/**` + `StripPrefix=1` | 2 秒内 `/api/user/info` 从 404 变 200 |
| 删掉该路由再发布 | 3 秒内 `/api/user/info` 回到 404 |

网关日志中的刷新证据：

```
Refresh keys changed: [spring.cloud.gateway.routes[2].id,
                       spring.cloud.gateway.routes[2].uri,
                       spring.cloud.gateway.routes[2].predicates[0],
                       spring.cloud.gateway.routes[2].filters[0]]
```

## 10. 动态路由踩过的坑

- **发布的是整份配置，不是增量**：少写一条就等于删掉它。改之前先复制整份，只动要改的那段
- **YAML 语法错 = 全量路由失效**：刷新失败后一条路由都没了，所有请求 404。先在本地校验缩进
- **Data ID 拼错不会报错**：只会静默保留本地配置（本地又没路由），表现就是"全部 404"
- **排查顺序**：先看本地 `application.yml` 有没有残留 routes，再核对 Nacos 的 Data ID / Group / profile
- **验证方式**：直接请求新路径最直观，不要只看日志有没有刷新记录
- 生产上一般不是手改 YAML，而是用 `RouteDefinitionRepository` + 数据库/管理台做增删改，原理仍是发 `RefreshRoutesEvent`

## 11. 对照 bite-framework-java

- 网关路由托管在 Nacos 的 `bite-gateway-test.yaml`，改路由不用重新打包
- `AuthFilter` 是 `GlobalFilter`：校验 JWT、白名单放行、把用户信息写进 header 传给下游
- 路由用 `StripPrefix=1` 把 `/admin/**` 映射到服务内部的 `/dictionary_data/type` 这类路径
- 配置里出现过 `uri: lb://mstemplate` 而服务名是 `bite-mstemplate` 的不一致，属于遗留配置，访问会 503
