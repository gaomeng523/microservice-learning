# Redis 缓存、Redisson 分布式锁与条件装配

## 1. 解决什么问题

在微服务工程 `meng-blog-cloud` 中，引入 Redis 与 Redisson 主要解决三类核心问题：

1. **读多写少场景下的数据库减负，以及随之而来的缓存三大灾害**：
   - **缓存穿透**：恶意请求不存在的 `blogId`（如 `99999`），缓存和数据库都查不到，每次请求直击 MySQL。
   - **缓存雪崩**：同一批缓存 key 在同一时刻集体过期，导致请求洪峰压垮数据库。
   - **缓存击穿**：某个超热点的 `blogId` 在过期瞬间，成百上千个并发请求同时发现缓存未命中，同时回源查库。
2. **有状态验证码与防刷控制**：
   - 注册邮箱验证码需要「5 分钟自动过期」与「同一邮箱 60 秒内禁止重复发送」的原子控制。
3. **公共模块跨服务按需装配（`@Conditional`）**：
   - `RedisUtil` 和 `RedissonConfig` 放在共享模块 `blog-common`，但网关不需要 Redis、用户服务初期不需要 Redisson，如何让各服务按自身依赖与配置开关自动决定是否注册 Bean、且关闭开关时优雅降级。

---

## 2. 核心概念与方案

### 2.1 缓存三大问题的工程解法

| 问题 | 本项目落地方案 | 关键细节 |
|---|---|---|
| **穿透** | 缓存空对象 `new BlogInfoResponse()`，短 TTL（2 分钟） | 用 `cached.getId() == null` 识别空标记，一次 `GET` 完成判断，避免二次 RTT |
| **雪崩** | 基础 30 分钟 TTL + `0~300 秒` 随机抖动 | 打散过期时间点，避免集体失效 |
| **击穿** | Redisson `RLock` 互斥锁 + **Double-Check 双重检查** | 99.9% 常规流量走一重无锁快路径；过期瞬间仅 1 个线程回源查库，其余排队线程在二重检查直接命中缓存 |

### 2.2 为什么分布式锁要用 Redisson 而不是手写 `SETNX`？

如果直接用 `RedisUtil.setIfAbsent`（底层 `SETNX`）加锁、`delete` 解锁，存在 **4 个致命缺陷**：

1. **误删别人的锁**：线程 A 业务卡顿超过锁 TTL，锁自动过期后被线程 B 抢走，线程 A 执行完进入 `finally` 把线程 B 的锁删掉。
2. **判断 + 删除非原子**：即便 value 存入线程唯一标识，先 `get` 判断再 `delete` 中间若发生 Full GC 停顿，依然会误删新锁——必须使用 **Lua 脚本**保证原子性。
3. **过期时间难以精确评估（缺自动续期）**：
   - Redisson 提供 **WatchDog（看门狗）机制**：在不显式指定 `leaseTime` 时（如 `lock.tryLock(5, TimeUnit.SECONDS)`），默认租期 **30 秒**，后台定时任务每 **10 秒（`30 / 3`）** 检查当前线程是否仍持锁，未执行完则自动续回 30 秒；若服务宕机，看门狗线程消失，最多 30 秒自动释放不死锁。
4. **不可重入 & 盲等消耗 CPU**：
   - Redisson 底层采用 Redis `Hash` 结构（field 为 `UUID:threadId`，value 为重入次数）支持可重入；抢锁失败时通过 Redis **Pub/Sub** 订阅解锁通知，而非 `sleep` 死循环轮询。

### 2.3 `@Conditional` 条件装配机制

- **关系**：Spring 原生根注解是 `@Conditional(Condition.class)`，Spring Boot 在其之上封装了 `@ConditionalOnClass`、`@ConditionalOnProperty`、`@ConditionalOnMissingBean` 等派生注解。
- **底层原理**：在注册 `BeanDefinition` 阶段（早于实例化），Spring 使用 **ASM 字节码技术**读取 `.class` 元数据判断类是否存在，不触发 JVM 类加载，因此缺少依赖 jar 时不会抛 `NoClassDefFoundError`。
- **优雅降级配合 `ObjectProvider<T>`**：当 `blog.cache.enabled=false` 时，`RedisUtil` 与 `RedissonClient` 不注册，下游 `BlogServiceImpl` 用 `ObjectProvider.getIfAvailable()` 拿到 `null` 自动切回直查 MySQL，不会因强依赖缺失启动崩溃。

### 2.4 微服务下的三层数据一致性认知

| 一致性边界 | 当前保障级别 | 说明 |
|---|---|---|
| **单库并发写** | 强一致 | 数据库 `user_name_UNIQUE` + `email_UNIQUE` 唯一索引兜底 + 捕获 `DuplicateKeyException` |
| **MySQL ↔ Redis** | 最终一致 | Cache-Aside（先改库、再删缓存）+ TTL 兜底；极端删缓存失败或读写并发可通过事务重试、MQ 异步重试或 `RReadWriteLock` 补强 |
| **跨微服务分库写** | 需分布式方案 | 分库后无物理外键；纯读无冲突，一旦引入跨库写（如发文章更新用户文章数）需引入 MQ 可靠消息最终一致性或 Seata |

---

## 3. 在本项目中的对应位置

- Fastjson2 序列化工具：`meng-blog-cloud/blog-common/.../util/JsonUtil.java`
- Redis 通用操作封装（含双重条件装配）：`meng-blog-cloud/blog-common/.../util/RedisUtil.java`
- Redisson 按需配置类：`meng-blog-cloud/blog-common/.../config/RedissonConfig.java`
- 博客详情「穿透 + 雪崩 + 击穿」完整实现：`meng-blog-cloud/blog-info/blog-info-service/.../service/impl/BlogServiceImpl.java`
- 注册邮箱验证码（60 秒 `SETNX` 防刷 + 5 分钟有效 + 唯一性兜底）：`meng-blog-cloud/user-info/user-info-service/.../service/impl/UserServiceImpl.java`
- 20 线程并发击穿验证脚本：`meng-blog-cloud/scripts/breakdown_test.py`

---

## 4. 自己踩过的坑与注意事项

1. **`@ConditionalOnClass` 不要只贴在返回缺失类型的 `@Bean` 方法上**：一旦外层 `@Configuration` 类被加载，反射扫描方法返回类型就会因缺 jar 报错；应贴在 `@Configuration` 类头顶（见 `RedissonConfig`）。
2. **`@ConditionalOnProperty` 不配属性时默认不匹配**：做公共组件的默认开启开关时，必须显式加上 `matchIfMissing = true`。
3. **开启 Redisson 看门狗不能传 `leaseTime`**：调用 `tryLock(waitTime, leaseTime, unit)` 写死租期后看门狗不会启动；应调用 `tryLock(waitTime, unit)`。
4. **`finally` 解锁必须先判断持锁状态**：务必写 `if (locked && lock.isHeldByCurrentThread()) { lock.unlock(); }`，防止抢锁超时未拿到锁却调用 `unlock()` 抛出 `IllegalMonitorStateException`。
5. **逻辑删除与唯一索引冲突 + 异常信息泄露**：`select` 查重过滤了 `delete_flag = 0`，但唯一索引建在全表列上，并发或同名重注册会抛 `DuplicateKeyException`；必须在业务层捕获转友好提示，且全局 `ExceptionAdvice` 兜底不能直接将 `e.getMessage()`（含表名和 SQL）暴露给前端。
