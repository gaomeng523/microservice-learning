# demo — Nacos 学习验证工程

两个服务，专门用来验证注册中心、配置中心、服务发现与负载均衡是否跑通。

| 服务 | 端口 | 作用 |
|---|---|---|
| `demo-gateway` | 18080 | 统一入口；`/user/**`、`/order/**` 按路径转发到对应服务 |
| `demo-user-service` | 8081 | 注册到 Nacos；`/user/info` 返回自己的端口和一条来自 Nacos 的配置 |
| `demo-order-service` | 8082 | 注册到 Nacos；通过 Feign + 服务名调用用户服务 |

技术栈：Spring Boot 3.3.3 + Spring Cloud 2023.0.3 + Spring Cloud Alibaba 2023.0.1.2，JDK 17。

## 一、启动前准备

1）启动 Nacos（单机模式）

```powershell
cd C:\nacos\nacos\bin
.\startup.cmd -m standalone
```

2）在 Nacos 控制台新建配置

- 地址：http://localhost:8848/nacos ，默认账号 `nacos / nacos`
- Data ID：`demo-user-service-dev.yaml`
- Group：`DEFAULT_GROUP`
- 格式：`YAML`
- 内容：

```yaml
demo:
  welcome: 这条配置来自 Nacos
```

Data ID 的命名规则是 `${spring.application.name}-${profile}.${file-extension}`，本工程的 profile 默认是 `dev`。

## 二、启动三个服务

方式一：IDEA 打开 `demo/pom.xml`，分别运行 `GatewayApplication`、`UserServiceApplication`、`OrderServiceApplication`。

方式二：命令行（Maven 在 IDEA 内部，若 PATH 里没有 mvn 就用方式一）

```powershell
cd C:\Users\a\Desktop\microservice-learning\demo
mvn -pl demo-user-service spring-boot:run
```

```powershell
mvn -pl demo-order-service spring-boot:run
```

```powershell
mvn -pl demo-gateway spring-boot:run
```

## 三、验证清单

| # | 操作 | 预期结果 |
|---|---|---|
| 1 | 打开 Nacos → 服务管理 → 服务列表 | 出现 `demo-user-service`、`demo-order-service` 两个服务，各有 1 个实例 |
| 2 | 访问 http://localhost:8081/user/info | `port` 为 8081，`welcome` 是 Nacos 里配的值 |
| 3 | 访问 http://localhost:8082/order/info | `user` 字段里能看到用户服务返回的内容，说明 Feign 按服务名调通了 |
| 4 | 在 Nacos 改 `demo.welcome` 并发布，再刷新第 2 步 | **不重启**也能看到新值，说明 `@RefreshScope` 生效 |
| 5 | 再起一个用户服务实例：`$env:SERVER_PORT=8083` 后重新启动 | Nacos 里该服务变成 2 个实例；连续刷新第 3 步，`user.port` 在 8081 / 8083 之间交替，说明负载均衡生效 |
| 6 | 访问 http://localhost:8082/order/greet?name=张三 | `user.message` 返回「你好，张三，这次请求落到了 8081」，说明参数经 Feign 传到了提供方 |
| 7 | 访问 http://localhost:18080/order/info | 返回内容与直连 8082 完全一致，说明网关按 `Path=/order/**` 转发成功 |
| 8 | 访问 http://localhost:18080/user/info | 返回用户服务的信息；网关日志里有 `[gateway] GET /user/info -> 200` 一行 |

## 四、可覆盖的参数

`bootstrap.yml` 里的值都支持用环境变量覆盖，方便换环境：

| 变量 | 默认值 |
|---|---|
| `NACOS_ADDR` | `127.0.0.1:8848` |
| `NACOS_USERNAME` / `NACOS_PASSWORD` | `nacos` / `nacos` |
| `RUN_ENV` | `dev` |
| `SERVER_PORT` | 8081 / 8082 / 18080 |

## 五、常见问题

- **启动就报连接 Nacos 失败**：确认 Nacos 已启动，且 8848、9848 端口都通；账号密码与 Nacos 一致
- **服务注册上了，但 `/order/info` 报 500**：确认两个服务在同一命名空间、同一 Group；`@FeignClient(name = ...)` 的名字必须和服务名完全一致
- **`welcome` 一直是默认值**：检查 Data ID 是否拼错、profile 是否为 `dev`、配置是否已发布
- **8083 实例起来了但请求不交替**：Feign 有本地缓存，等几秒再试；或确认两个实例都显示在 Nacos 的服务详情里
- **经网关访问返回 404**：路径没命中 `Path` 断言，注意 `Path=/user/**` 是前缀匹配，`/users/x` 不匹配
- **经网关访问返回 503**：路由命中了，但 `lb://xxx` 找不到在线实例，检查后端服务是否启动、服务名是否一致
- **网关启动报 WebFlux 相关错误**：网关模块不能引入 `spring-boot-starter-web`，两者冲突

## 六、Feign 单元测试

`demo-order-service/src/test/java/com/demo/order/feign/UserFeignClientTest.java` 是一个**不依赖 Spring 和 Nacos** 的单元测试：用 JDK 自带的 `HttpServer` 起一个假服务，再用 `Feign.builder()` 把 `UserFeignClient` 接口变成代理对象去调它。

```powershell
cd C:\Users\a\Desktop\microservice-learning\demo
mvn -pl demo-order-service test
```

也可以直接在 IDEA 里点测试类左侧的绿色箭头运行。

它验证了三件事：

1. 接口上的 `@GetMapping("/user/info")` 会被 `SpringMvcContract` 解析成真实的请求路径，返回的 JSON 能正确反序列化成 `Map`
2. `@RequestParam` 会被拼成查询串，并且做了 URL 编码（`greet("张三")` 实际发出的是 `?name=%E5%BC%A0%E4%B8%89`）
3. 服务端返回 404 时，Feign 抛 `FeignException` 并带上状态码

注意：这个测试**不覆盖**负载均衡和服务发现——`Feign.builder()` 直接指定了 `http://127.0.0.1:端口`，没有经过 Nacos。那部分要靠上面的验证清单第 3、5 条。

## 七、网关是怎么配的

网关模块是唯一按「引导配置 / 业务配置」拆成两个文件的例子：

- `bootstrap.yml`：Nacos 地址、账号、服务名（连配置中心前必须知道的东西）
- `application.yml`：路由规则（`spring.cloud.gateway.routes`）

一条路由由三部分组成：

```yaml
- id: demo-user-service          # 路由标识，随便起，但要唯一
  uri: lb://demo-user-service    # 转发目标：lb:// + 服务名，经注册中心和负载均衡
  predicates:                    # 断言：什么请求才走这条路由
    - Path=/user/**
  filters:                       # 过滤器：转发前对请求做加工
    - AddRequestHeader=X-Gateway, demo-gateway
```

另外 `RequestLogFilter` 是一个**全局过滤器**（`GlobalFilter`），对所有路由生效，用来打印每个请求的方法、路径、状态码和耗时，和 `filters:` 里那种只作用于单条路由的局部过滤器不是一回事。

`discovery.locator.enabled` 我设成了 `false`：打开后不写路由也能用 `/{服务名}/**` 访问，但这会掩盖路由配置本身，学习时建议先保留显式路由，理解后再打开对比。

## 八、过滤器的单元测试

`demo-gateway/src/test/java/com/demo/gateway/filter/RequestLogFilterTest.java`，同样不启动 Spring、不连 Nacos，直接调用过滤器的 `filter()`：

```powershell
mvn -pl demo-gateway test
```

三个用例：

| 用例 | 验证点 |
|---|---|
| `shouldPassRequestToNextFilter` | 调用 `chain.filter` 放行，而不是把请求拦下 |
| `shouldLogMethodPathAndStatus` | 响应返回后日志里出现 `[gateway] GET /user/info ... 200` |
| `shouldRunBeforeDefaultFilters` | `getOrder()` 返回 -1，比默认过滤器更早执行 |

日志断言的做法是把 logback 的 `ListAppender` 挂到 `RequestLogFilter` 的 logger 上，测试跑完再摘掉，这样能直接断言“日志有没有打印出来”，不用去看控制台。

注意它只覆盖**全局过滤器本身**，不覆盖 `application.yml` 里的路由断言和 `AddRequestHeader` 这类路由级过滤器——那部分要靠第 7、8 条验证清单。

路由级过滤器另有 `RouteFilterTest`，直接从工厂 `apply` 出过滤器再断言它对请求做了什么改造：

| 用例 | 验证点 |
|---|---|
| `shouldAddRequestHeader` | `AddRequestHeader` 给请求加上了 `X-Gateway: demo-gateway` |
| `shouldStripFirstPathSegment` | `/api/user/info` 经 `StripPrefix=1` 变成 `/user/info` |
| `shouldKeepQueryStringWhenStrippingPrefix` | 去前缀时查询串 `?name=zhangsan` 原样保留 |

```powershell
mvn -pl demo-gateway test
```

