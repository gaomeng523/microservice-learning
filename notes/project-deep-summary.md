# `meng-blog-cloud` 项目全景深度复盘与六大技术难点剖析

> 本文对 `meng-blog-cloud`（Spring Cloud Alibaba + Spring Boot 3 + Vue 3）做一次完整的工程级复盘：从整体架构演进出发，深度拆解项目中真正具有含金量的 **六大核心技术难点与设计权衡**，并梳理当前架构的边界与下一步进阶方向，用于长期巩固与面试复盘。

---

## 一、项目全景架构与请求数据流

### 1.1 模块划分与技术栈全景

```mermaid
flowchart TB
    FE["meng-blog-web<br/>Vue 3 + Vite + Pinia"] -->|"HTTP + user_token"| GW["gateway-service (18080)<br/>Spring Cloud Gateway (WebFlux)<br/>统一路由 + JWT 鉴权 + 身份透传"]

    GW -->|"/user/**"| US["user-info-service (18081)<br/>注册防刷 / 登录签发 / 用户信息 / MQ 消费"]
    GW -->|"/blog/**"| BS["blog-info-service (18082)<br/>博客 CRUD / 分布式锁缓存 / MQ 生产"]

    US -.->|"OpenFeign 同步调用<br/>blog-info-api 契约"| BS
    BS -.->|"RabbitMQ 异步事件<br/>发博数 +1 / -1"| MQ[("RabbitMQ<br/>Direct + DLX/DLQ")]
    MQ -.->|"手动 ACK + 幂等消费"| US

    US --> UDB[("MySQL<br/>meng_blog_user")]
    BS --> BDB[("MySQL<br/>meng_blog_blog")]
    US --> RD[("Redis 6379<br/>验证码防刷 / MQ 幂等状态")]
    BS --> RD2[("Redis + Redisson<br/>详情缓存 / WatchDog 互斥锁")]

    NC[("Nacos 8848<br/>服务注册发现 + 动态路由配置")] -.- GW
    NC -.- US
    NC -.- BS
```

### 1.2 单体到微服务的核心范式转变

| 维度 | 单体阶段 | `meng-blog-cloud` 微服务阶段 |
|---|---|---|
| **鉴权方式** | 每个服务内配 `HandlerInterceptor` 各自验签 | 网关 `AuthGlobalFilter` 统一验签，清洗并注入可信 `X-User-Id` 请求头 |
| **数据存储** | 单库共享表，直接 `SQL JOIN` 连表查询 | 垂直分库（`meng_blog_user` / `meng_blog_blog`），彻底切断跨库直查 |
| **跨领域读** | 本地 Service / Mapper 方法直调 | 依赖 `-api` 轻量契约包，通过 `OpenFeign + LoadBalancer` 远程调用 |
| **跨领域写** | 单机 `@Transactional` 本地 ACID 事务 | `TransactionUtil.afterCommit` + `RabbitMQ` 可靠消息实现**最终一致性** |
| **热点读保护** | 直接打 MySQL 或简单单机缓存 | Redis + Redisson 分布式锁（WatchDog + Double-Check）防穿透/击穿/雪崩 |

---

## 二、项目六大核心技术难点深度剖析

### 难点一：异构容器下的公共包兼容与按需自动装配（WebFlux vs Servlet）

#### 1. 问题本质
`gateway-service`、`user-info-service`、`blog-info-service` 三个服务都依赖底层 [`blog-common`](../meng-blog-cloud/blog-common/pom.xml)，但它们的运行底座完全不同：
- **协议栈冲突**：网关基于响应式 **Spring WebFlux（Netty）**，一旦类路径被传递进 `spring-boot-starter-web`（Servlet API），网关启动会直接报错崩溃；而两个业务服务又依赖 `blog-common` 中的 `@RestControllerAdvice` 全局异常/响应增强（强依赖 Servlet Web）。
- **中间件按需依赖**：网关完全不需要 Redis，用户服务不需要 Redisson 分布式锁，开发环境下也可能不启动 RabbitMQ。若公共包无条件注册 Bean，缺依赖的服务一启动就会抛 `NoClassDefFoundError` 或连接超时。

#### 2. 工程解法（三层解耦闭环）
1. **Maven 依赖传递阻断**（[`blog-common/pom.xml`](../meng-blog-cloud/blog-common/pom.xml)）：
   - 对 `spring-boot-starter-web`、`validation`、`jackson-databind` 声明 `<scope>provided</scope>`；
   - 对 `spring-boot-starter-data-redis`、`redisson`、`spring-tx` 声明 `<optional>true</optional>`。
   - 保证 `blog-common` 编译期可用，但**绝不向依赖方传递任何 Web 或中间件依赖**，谁用谁自己引。
2. **Spring 条件自动装配**（[`RedissonConfig.java`](../meng-blog-cloud/blog-common/src/main/java/com/meng/blog/common/config/RedissonConfig.java)、[`RedisUtil.java`](../meng-blog-cloud/blog-common/src/main/java/com/meng/blog/common/util/RedisUtil.java)）：
   - 利用 Spring 启动期通过 **ASM 字节码读取注解元数据而不触发 JVM 类加载** 的机制，在配置类头顶组合使用：
     - `@ConditionalOnClass`：类路径有对应 jar 包才装配（**必须贴在类头顶**，若只贴在 `@Bean` 方法上，JVM 解析返回类型签名仍会提前报错）；
     - `@ConditionalOnProperty`：实现配置级总开关（缓存用 `matchIfMissing = true` 默认开启，MQ 默认 `false` 按需开启）；
     - `@ConditionalOnMissingBean`：默认单机配置自动向未来自定义的哨兵/集群 Bean 礼貌退让。
   - 对 `JWTUtils` 故意不标 `@Component`，只由真正需要验签/签发的网关和用户服务显式 `@Bean` 注册，博客服务零感知。
3. **消费端 `ObjectProvider` 优雅降级**（[`BlogServiceImpl.java`](../meng-blog-cloud/blog-info/blog-info-service/src/main/java/com/meng/blog/blog/service/impl/BlogServiceImpl.java)）：
   - 业务层不用强注入，改用 `ObjectProvider<RedisUtil>.getIfAvailable()`，当缓存开关关闭导致容器内无 Bean 时安全返回 `null`，代码自动降级为直查 MySQL。

---

### 难点二：无状态网关统一鉴权与“防身份伪造”安全边界

#### 1. 问题本质
把 JWT 校验上收至网关后，下游业务服务不再验签，只通过读取请求头 `X-User-Id` 识别当前登录用户。这里存在两个极易忽视的安全漏洞：
1. **请求头伪造攻击**：如果网关在白名单路径（或客户端自带 `X-User-Id` 头时）没有主动清洗该请求头，恶意客户端只需伪造 `X-User-Id: 1` 就能冒充任意用户！
2. **水平越权（IDOR）与内部接口裸奔**：发布博客 DTO 里带了 `userId`，若后端盲信前端传来的 `userId` 会导致替他人发文；同时供 Feign 调用的免鉴权接口若能经网关路由访问，则鉴权形同虚设。

#### 2. 工程解法
1. **“先擦除、再注入”铁律**（[`AuthGlobalFilter.java`](../meng-blog-cloud/gateway-service/src/main/java/com/meng/blog/gateway/filter/AuthGlobalFilter.java)）：
   - 过滤器优先级设为 `-100`（排在路由转发之前）；
   - 无论是 `OPTIONS` 预检、白名单放行路径、还是普通请求，统一走 `withUserId(exchange, userId)`：**第一步永远是 `headers.remove("X-User-Id")` 删掉客户端可能伪造的头**，仅在 JWT 验签合法时才由网关写入真实 `userId`。
2. **写操作身份强覆盖**：`BlogServiceImpl.addBlog` 强制以网关传下的 `loginUserId` 覆盖入参，更新/删除前强制 `checkAuthor(blogId, loginUserId)` 二次核验归属权。
3. **内外路由物理隔离**：内部 Feign 接口独立放在 [`InternalBlogController`](../meng-blog-cloud/blog-info/blog-info-service/src/main/java/com/meng/blog/blog/controller/InternalBlogController.java)（路径前缀 `/internal/blog/**`），网关 Nacos 路由只转发 `/user/**` 和 `/blog/**`，外网请求永远无法穿透网关触达 `/internal/**`。

---

### 难点三：分库后的领域契约解耦（`-api` / `-service`）与同步/异步通信权衡

#### 1. 问题本质
拆分独立数据库后，跨领域协作面临两个架构抉择：
- 服务 A 调服务 B 时，如何共享 DTO 和接口定义而不引入对方的数据库与业务实现？
- 哪些跨服务交互该用同步 Feign，哪些该用异步 MQ？

#### 2. 工程解法
1. **面向契约的 Maven 双层拆分**：
   - `blog-info-api` 仅存放请求/响应 DTO 与 `@FeignClient` 接口契约（[`BlogInfoClient.java`](../meng-blog-cloud/blog-info/blog-info-api/src/main/java/com/meng/blog/blog/feign/BlogInfoClient.java)）；
   - `user-info-service` 仅依赖 `blog-info-api` 即可发起远程调用，在编译期彻底屏蔽了 `blog-info-service` 的表结构与实现细节。
2. **读写通信模型按场景分治**：
   - **同步调用（OpenFeign）**：用于前端页面等待实时渲染的**跨库读请求**（如 `getAuthorInfo` 根据 `blogId` 查作者信息）。
   - **异步解耦（RabbitMQ）**：用于发博/删博后更新用户表的累计发博数 `blog_count`。若此处误用同步 Feign，一旦用户服务重启维护，核心发博接口就会跟着报错（可用性耦合），且 Feign 超时会导致两边计数永久不一致；改用 MQ 后博客落库即返回，用户服务削峰异步消费实现最终一致。

---

### 难点四：高并发热点读下的缓存“穿透 / 击穿 / 雪崩”一体化防御

#### 1. 问题本质
单篇爆款文章缓存过期的瞬间，成百上千个并发请求会同时发现 Redis 未命中并打向 MySQL（缓存击穿）；同时还要防范恶意遍历不存在 ID（缓存穿透）以及大批缓存同一时刻集体失效（缓存雪崩）。若使用原生 `SETNX` 手写锁，则会面临“慢查询导致锁提前过期误删他人锁”和“不可重入/盲轮询”的缺陷。

#### 2. 工程解法（[`BlogServiceImpl.getBlogDetail`](../meng-blog-cloud/blog-info/blog-info-service/src/main/java/com/meng/blog/blog/service/impl/BlogServiceImpl.java)）
1. **一重无锁快路径 + 细粒度互斥锁 + 二重检查（DCL）**：
   - 常规请求在一重检查直接命中 Redis 返回，**完全不碰分布式锁**；
   - 未命中时按 `lock:blog:detail:{blogId}` 锁单篇文章（互不阻塞其他文章），抢到锁后**必须执行第二次 Redis 检查（Double-Check）**，让排队线程直接复用首个线程重建好的缓存（经 [`breakdown_test.py`](../meng-blog-cloud/scripts/breakdown_test.py) 20 线程栅栏并发实测，仅产生 1 次 SQL 回源）。
2. **激活 Redisson WatchDog 看门狗**：
   - `lock.tryLock(5, TimeUnit.SECONDS)` 只传等待时间、**不传 `leaseTime`**，使 Redisson 自动启动看门狗（默认 30s 租期，业务未跑完每 10s 自动续期），配合 `finally` 中 `if (locked && lock.isHeldByCurrentThread()) lock.unlock()` 严谨释放。
3. **穿透与雪崩闭环**：
   - 查库为空时写入空壳 `new BlogInfoResponse()`（`id == null`），设置 **2 分钟短 TTL** 拦截穿透；
   - 真实数据设置 **30 分钟 + 0~300 秒随机抖动 TTL**，打散过期时间防雪崩。

---

### 难点五：本地 `@Transactional` 事务提交时机与外部副作用的时序陷阱

#### 1. 问题本质
Spring 的 `@Transactional` 基于 AOP 代理：**业务方法执行完最后一行代码时，数据库事务其实还没有 `COMMIT`**（要等退出代理方法时才真正提交）。如果在事务方法内部直接执行 `redisUtil.delete(key)` 或 `rabbitTemplate.convertAndSend(...)`，会引发两个隐蔽的并发 Bug：
- **脏缓存回填**：A 线程在事务提交前删了缓存 → B 线程立刻并发读，发现没缓存于是去查 MySQL → 此时 A 还没提交，B 读出**旧数据**重新塞回 Redis，直到 30 分钟过期前全都是脏数据！
- **幽灵 MQ 消息**：A 线程发出了“发博数 +1”的 MQ 消息，紧接着事务提交阶段因约束冲突或网络抖动回滚了，博客根本没创建成功，但下游用户服务已经把 `blog_count + 1` 了！

#### 2. 工程解法（[`TransactionUtil.afterCommit`](../meng-blog-cloud/blog-common/src/main/java/com/meng/blog/common/util/TransactionUtil.java)）
基于 Spring `TransactionSynchronizationManager.registerSynchronization` 封装事务提交后钩子：

```text
开启本地事务 → 执行 MySQL 增删改 → 退出代理触发真正 COMMIT 成功
                                              ↓（仅在 COMMIT 成功后触发）
                        afterCommit 钩子：删 Redis 缓存（带 2 次重试） / 发 RabbitMQ 消息 / 销毁注册验证码
```

- 在修改/删除博客时：先提交数据库更新，再在 `afterCommit` 中执行带重试的缓存删除（`evictDetailCacheWithRetry`），并捕获缓存异常避免将已提交成功的业务误报为 500。
- 在用户注册链路中（[`UserServiceImpl.java`](../meng-blog-cloud/user-info/user-info-service/src/main/java/com/meng/blog/user/service/impl/UserServiceImpl.java)）：利用 `SETNX` 60 秒冷却防刷 → 校验 Redis 验证码 → 数据库 `UNIQUE` 索引 + `DuplicateKeyException` 兜底并发重名 → **`afterCommit` 成功后才清理验证码缓存**（防止因重名报错回滚却把用户刚收到的有效验证码误删了）。

---

### 难点六：RabbitMQ 跨服务最终一致性的“防丢、幂等、原子、死信”全链路设计

#### 1. 问题本质
引入 MQ 异步维护 `blog_count` 后，必须回答分布式消息的灵魂四问：**消息发丢了怎么办？Broker 挂了怎么办？消费者崩了怎么办？同一条消息重复投递了怎么办？遇到永远处理不了的毒消息卡死队列怎么办？**

#### 2. 工程解法（四端闭环）
1. **生产端防丢**（[`BlogCountProducer.java`](../meng-blog-cloud/blog-info/blog-info-service/src/main/java/com/meng/blog/blog/mq/BlogCountProducer.java)）：开启 `publisher-confirm-type: correlated` 与 `publisher-returns: true`，注册 `ConfirmCallback` 与 `ReturnsCallback`，每个消息携带唯一 `UUID messageId`。
2. **Broker 持久化与死信拓扑**（[`RabbitMqConfig.java`](../meng-blog-cloud/user-info/user-info-service/src/main/java/com/meng/blog/user/config/RabbitMqConfig.java)）：业务交换机、业务队列、死信交换机（`DLX`）、死信队列（`DLQ`）全部声明为 `durable = true` 持久化，业务队列绑定死信路由。
3. **消费端三态幂等 + 数据库原子更新 + 手动 ACK**（[`BlogCountConsumer.java`](../meng-blog-cloud/user-info/user-info-service/src/main/java/com/meng/blog/user/mq/BlogCountConsumer.java)、[`UserInfoMapper.java`](../meng-blog-cloud/user-info/user-info-service/src/main/java/com/meng/blog/user/mapper/UserInfoMapper.java)）：
   - 关闭自动确认，采用 `acknowledge-mode: manual`；
   - 基于 Redis `mq:blog:count:{messageId}` 实现三态幂等控制：`DONE`（已消费直接 `ACK` 跳过）→ `SETNX PROCESSING`（5 分钟防多实例并发抢占）→ 落库成功后标记 `DONE`（保留 24 小时）再手动 `basicAck`；
   - SQL 层使用单条原子更新 `UPDATE user_info SET blog_count = GREATEST(0, IFNULL(blog_count, 0) + #{delta}) WHERE id = #{userId}`，彻底避免“先查再改”并发覆盖与减成负数。
4. **有限重试与死信兜底**：
   - 反序列化失败的“毒消息”直接 `basicNack(..., requeue = false)` 送入死信队列；
   - 业务异常先清除 `PROCESSING` 锁，通过 `amqpMessage.getMessageProperties().getRedelivered()` 判断：首次失败重回队列重试 1 次，再次失败则拒绝重回队列、自动转入 `DLQ` 由 `@RabbitListener(queues = BLOG_USER_COUNT_DLQ)` 打印明确补偿告警日志，绝不阻塞正常消息消费。

---

## 三、清醒认知：当前架构的局限性与下一步进阶路线

深度复盘不仅要知道“做对了什么”，更要清楚“当前方案的边界在哪里”，这也是后续继续打磨项目与准备深入追问的最佳切入点：

| 当前架构边界 / 局限 | 触发场景 | 生产级进阶演进方案（下一步可动手实践） |
|---|---|---|
| **1. `afterCommit` 发 MQ 并非 100% 绝对可靠** | 本地 MySQL 事务刚 `COMMIT` 成功，还没来得及执行 `afterCommit` 发 MQ 时 JVM 突然断电或 `kill -9`，会导致这条消息丢失（目前仅靠 `catch` 日志人工补偿） | **本地消息表（Transactional Outbox 模式）**：在博客库建一张 `mq_outbox` 表，业务落库与写消息表放在**同一个本地事务**里提交，再由后台定时任务扫表投递 MQ，达到 100% 必达。 |
| **2. 列表接口全量传输与作者信息 N+1 查询** | `/blog/getList` 目前未分页、返回完整 `content` 正文且只有 `userId`，前端需按去重后的 `userId` 多次查作者信息 | ① 接入 MyBatis-Plus `PaginationInnerInterceptor` 分页插件并拆分列表摘要字段；<br/>② 用户服务提供内部批量查询接口 `/internal/user/batchMap`，博客列表一次 Feign 批量组装作者名；<br/>③ 叠加 **Caffeine + Redis 两级缓存**。 |
| **3. 跨服务调用缺乏熔断降级与全链路追踪** | 若 `blog-info-service` 响应变慢，用户服务的 `getAuthorInfo` Feign 线程会被拖慢堆积；排查跨服务请求时日志没有统一串联 ID | ① 引入 **Sentinel** 为 OpenFeign 配置超时熔断与 Fallback 降级（如作者服务繁忙时降级展示匿名作者，不影响正文阅读）；<br/>② 引入 **Micrometer Tracing** 在网关生成 `traceId` 透传全链路与 MQ 消息头。 |
| **4. JWT 无状态令牌无法主动踢人下线 & 密码算法升级** | 用户退出登录或修改密码后，旧 JWT 在过期前依然能通过网关验签；密码当前为加盐 MD5 | ① 登录态结合 Redis 存储令牌版本号或黑名单（修改密码/登出时使旧令牌立即失效）；<br/>② `SecurityUtil` 从加盐 MD5 升级自适应慢哈希 **BCrypt**。 |

---

## 四、自我检验清单（能脱稿讲清这 8 个问题说明彻底吃透）

1. 为什么 `blog-common` 里的 `spring-boot-starter-web` 必须设成 `provided`，而 `RedissonConfig` 上的 `@ConditionalOnClass` 必须贴在类头顶不能只贴在 `@Bean` 方法上？
2. 如果客户端在调用白名单接口或普通接口时自己带了一个 `X-User-Id: 1` 请求头，网关是怎么防止身份伪造的？
3. 为什么要把微服务拆成 `xxx-api` 和 `xxx-service` 两个模块？查博客作者和更新用户发博数为什么一个用 Feign、一个用 RabbitMQ？
4. 画出一遍 `getBlogDetail` 的完整执行流程：穿透、击穿、雪崩分别在哪一行代码解决？删掉锁里面的第二次 `redisUtil.get` 会发生什么？
5. Redisson 的 WatchDog 看门狗在什么条件下才会启动？为什么 `finally` 解锁前要判断 `locked && lock.isHeldByCurrentThread()`？
6. 为什么不能在 `@Transactional` 方法里面直接删 Redis 缓存或发 RabbitMQ 消息？`TransactionUtil.afterCommit` 解决了什么时序问题？
7. 如果 `afterCommit` 还没执行完机器突然断电了，怎么进一步演进才能保证本地事务和发 MQ 100% 一致？
8. 消费者收到一条重复投递的发博数 MQ 消息，或者收到一条导致 SQL 报错的消息，在 `BlogCountConsumer` 里分别会经历怎样的状态流转？
