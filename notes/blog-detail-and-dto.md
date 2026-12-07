# DTO 契约、MyBatis-Plus 与博客详情缓存链路精读

## 1. 解决什么问题

在阅读与维护 `meng-blog-cloud` 的查询链路（列表查询 `getList` 与详情查询 `getBlogDetail`）时，串联了微服务分层与高并发缓存设计的五个核心问题：

1. **为什么数据库查出了 `UserInfo` / `BlogInfo`，还要多写一套 `Response` / `Param` 类并单独拆出 `-api` 子模块？**
2. **不写 XML SQL 时，MyBatis-Plus 的 `LambdaQueryWrapper` 是怎么类型安全地拼出查询语句的？**
3. **查出 `List<BlogInfo>` 后，Stream 流 `.stream().map(this::toResponse).toList()` 每一步做了什么？**
4. **高并发下查单篇博客详情 `getBlogDetail`，如何同时做到“平时无锁极速返回、过期瞬间防击穿、恶意假 ID 防穿透、大面积过期防雪崩”？**
5. **缓存穿透到底是什么？和缓存击穿、缓存雪崩怎么快速区分？**

---

## 2. 核心概念与源码拆解

### 2.1 DTO 与微服务 `-api` 契约层

#### ① DO（数据库实体）vs DTO（数据传输对象）
- **DO（Data Object）**：如 `UserInfo`、`BlogInfo`，与数据库表字段严格一一对应，包含加密密码 `password`、逻辑删除标记 `deleteFlag` 等内部字段。
- **DTO（Data Transfer Object）**：如 `pojo/request` 入参类和 `pojo/response` 出参类，专门用于前后端或微服务之间传输数据。
- **核心价值**：
  1. **防敏感字段泄露**：`UserInfoResponse` 剔除了 `password`，从源头杜绝把密码哈希误发给外部。
  2. **按需定制字段与校验**：例如注册入参 `UserRegisterParam` 含有表里不存在的 `code`（6 位验证码）及参数校验注解。
  3. **解耦底层表结构**：将来表字段改名时，只需在 `toResponse` 转换处适配，外部调用方无感。

#### ② 为什么叫「契约（Contract）」并拆出 `xxx-api` 模块？
契约即服务对外签署的“接口合同”（明确约定路径、入参 DTO、出参 DTO）。以“用户服务通过 Feign 调博客服务查作者”为例：
- **如果不拆 `-api`**：用户服务要么直接引整个 `blog-info-service`（把对方的数据库配置、Mapper、业务实现全部耦合进来），要么自己复制粘贴一份 DTO（对方一改字段两边就对不上）。
- **拆出 `blog-info-api` 后**：里面**只有纯干净的 DTO 与 `@FeignClient` 接口**（无任何数据库和业务实现），调用方只需引入这个轻量契约包即可安全发起远程调用。

---

### 2.2 MyBatis-Plus `LambdaQueryWrapper` 条件构造器

源码示例：
```java
List<BlogInfo> blogInfos = blogInfoMapper.selectList(new LambdaQueryWrapper<BlogInfo>()
        .eq(BlogInfo::getDeleteFlag, 0)
        .orderByDesc(BlogInfo::getId));
```

运行时自动生成的等价 SQL：
```sql
SELECT id, title, content, user_id, delete_flag, create_time, update_time
FROM blog_info
WHERE delete_flag = 0
ORDER BY id DESC;
```

- **`blogInfoMapper.selectList(...)`**：Mapper 接口继承 `BaseMapper<BlogInfo>` 后自动拥有 `selectList`（查多条）、`selectOne`（查单条）、`selectById`、`insert`、`updateById` 等通用方法。
- **为什么用 `BlogInfo::getDeleteFlag` 而不是字符串 `"delete_flag"`？**
  `LambdaQueryWrapper` 通过引用实体类的 getter 方法，自动按“驼峰转下划线”推算列名。一旦实体类字段改名，**编译期直接标红报错**，彻底杜绝手敲字符串拼错列名到运行时才报错的隐患。
- **常用条件速查**：

| SQL 语义 | `LambdaQueryWrapper` 写法 |
|---|---|
| `=` / `!=` | `.eq(BlogInfo::getDeleteFlag, 0)` / `.ne(...)` |
| `>` / `>=` / `<` / `<=` | `.gt(...)` / `.ge(...)` / `.lt(...)` / `.le(...)` |
| `LIKE '%关键词%'` | `.like(BlogInfo::getTitle, "微服务")` |
| `IN (...)` | `.in(BlogInfo::getId, List.of(1, 2, 3))` |
| `ORDER BY id DESC / ASC` | `.orderByDesc(BlogInfo::getId)` / `.orderByAsc(...)` |
| 动态拼接（条件成立才拼接） | `.eq(title != null, BlogInfo::getTitle, title)` |

---

### 2.3 Stream 流式 DO 转 DTO：`stream().map(...).toList()`

```java
return blogInfos.stream()        // 1. 将 List<BlogInfo> 放上 Stream 流水线
        .map(this::toResponse)   // 2. 一对一转换：等价于 blog -> this.toResponse(blog)，通过 BeanUtils.copyProperties 拷贝同名字段并自动过滤掉 deleteFlag
        .toList();               // 3. JDK 16+ 终结操作：打包为 List<BlogInfoResponse> 返回
```

> [!NOTE]
> `.toList()` 返回的是**不可变列表（Unmodifiable List）**，直接作为 Controller 返回值序列化 JSON 最合适；若后续代码还需要对该列表执行 `.add()` / `.sort()` 修改操作，应改用 `new ArrayList<>(...)` 或 `Collectors.toCollection(ArrayList::new)`。

---

### 2.4 获取博客详情 `getBlogDetail` 逐层闯关解析

```mermaid
flowchart TD
    Req["getBlogDetail(blogId)"] --> Degrade{"0. redisUtil == null?"}
    Degrade -->|"是 (未开缓存)"| DirectDB["直接查 MySQL 转 DTO 返回"]
    Degrade -->|"否"| L1{"1. 一重查 Redis 命中?"}
    L1 -->|"命中 (99.9% 无锁快路径)"| Unwrap1["unwrapCachedDetail: id==null 则抛博客不存在，否则直接返回"]
    L1 -->|"未命中"| Lock["2. 抢 Redisson 细粒度锁 lock:blog:detail:{blogId}<br/>tryLock(5s) 不传 leaseTime 激活 WatchDog"]
    Lock -->|"5s 超时未抢到"| Busy["抛异常: 当前访问人数过多"]
    Lock -->|"抢锁成功"| L2{"3. 二重查 Redis (Double-Check) 命中?"}
    L2 -->|"命中 (前序线程已填好)"| Unwrap2["直接返回缓存，避免重复打库"]
    L2 -->|"仍未命中 (仅首个线程)"| QueryDB{"4. 回源查 MySQL"}
    QueryDB -->|"库中不存在"| CacheEmpty["防穿透: 写入空 BlogInfoResponse (TTL 2分钟)<br/>抛异常: 博客不存在"]
    QueryDB -->|"库中存在"| CacheReal["防雪崩: 写入真实 DTO (TTL 30分钟 + 随机 0~300秒)"]
    Unwrap2 --> Finally["5. finally: if (locked && lock.isHeldByCurrentThread()) lock.unlock()"]
    CacheEmpty --> Finally
    CacheReal --> Finally
```

关键工程细节：
1. **一重无锁快路径**：绝大多数请求在第 1 步直接从 Redis 返回，完全不碰分布式锁。
2. **细粒度锁 + WatchDog 看门狗**：
   - 锁 key 精确到 `lock:blog:detail:{blogId}`，单篇热点文章重建缓存不影响其他文章读取。
   - `lock.tryLock(5, TimeUnit.SECONDS)` **只传 `waitTime`、不传 `leaseTime`**，Redisson 才会开启看门狗（默认 30s 租期，业务未结束每 10s 自动续期；机器宕机则 30s 自动过期防死锁）。
3. **抢锁后的 Double-Check（二重检查）**：
   - 热点过期的瞬间，20 个并发请求会同时穿过第 1 步去排队等锁；第 1 个线程查库填完缓存释放锁后，第 2~20 个线程依次拿到锁进来，靠二重检查直接命中缓存返回，**20 个并发最终只查 1 次 MySQL**。
4. **中断恢复与安全解锁**：
   - `catch (InterruptedException)` 中调用 `Thread.currentThread().interrupt()` 恢复被清除的中断标志位。
   - `finally` 中必须判断 `if (locked && lock.isHeldByCurrentThread())` 再 `unlock()`——因为等锁超时（`locked == false`）抛异常退出时同样会经过 `finally`，若无判断直接解锁会抛 `IllegalMonitorStateException` 覆盖掉业务异常提示。

---

### 2.5 缓存穿透与“缓存三兄弟”对比

#### 什么是缓存穿透？
大量请求查询一个**“既不在 Redis 缓存中，也根本不在 MySQL 数据库中”**的不存在数据（如恶意狂刷 `blogId = 9999999`）。
- **危害**：因为数据库也查不到，若不往 Redis 写入任何标记，Redis 永远为空，每一次请求都会像穿透透明玻璃一样 100% 直接打到 MySQL 上。
- **三道防线**：
  1. **参数校验拦截**：拦截 `<= 0` 等明显非法 ID；
  2. **缓存空对象（本项目采用）**：查库为空时写入空壳 `new BlogInfoResponse()`（`id` 为 `null`），设 **2 分钟短 TTL**，读取时在 `unwrapCachedDetail` 中发现 `id == null` 直接拦截；
  3. **布隆过滤器（Bloom Filter）**：应对每次随机换不同假 ID 的海量穿透攻击，在 Redis 前用位图快速筛除不存在的 ID。

#### 缓存三兄弟一表区分

| 问题 | 核心场景 | 解决方案 |
|---|---|---|
| **缓存穿透** | 查的数据**根本不存在**（Redis 无 + MySQL 也无） | 参数校验 + **缓存短 TTL 空对象** / 布隆过滤器 |
| **缓存击穿** | **某 1 个热点数据**（MySQL 有）在缓存**刚过期瞬间**被高并发打穿 | **Redisson 细粒度互斥锁 + Double-Check 二重检查** |
| **缓存雪崩** | **大批 key 在同一时刻集体过期**（或 Redis 宕机） | **基础过期时间 + 随机抖动值** / Redis 高可用集群 |

---

## 3. 在本项目中的对应位置

| 模块 / 文件 | 涉及知识点 |
|---|---|
| [`blog-info-api`](../meng-blog-cloud/blog-info/blog-info-api) / [`user-info-api`](../meng-blog-cloud/user-info/user-info-api) | 微服务对外 DTO 与 Feign 客户端契约分层 |
| [`BlogInfoMapper.java`](../meng-blog-cloud/blog-info/blog-info-service/src/main/java/com/meng/blog/blog/mapper/BlogInfoMapper.java) | 继承 MyBatis-Plus `BaseMapper<BlogInfo>` |
| [`BlogServiceImpl.java`](../meng-blog-cloud/blog-info/blog-info-service/src/main/java/com/meng/blog/blog/service/impl/BlogServiceImpl.java) | `LambdaQueryWrapper`、Stream DO→DTO、`getBlogDetail` 双重检查锁与防穿透/击穿/雪崩完整实现 |
| [`breakdown_test.py`](../meng-blog-cloud/scripts/breakdown_test.py) | 20 并发栅栏对齐压测脚本，实测验证 Double-Check 只触发 1 次回源 SQL |

---

## 4. 容易踩的坑

1. **只加了分布式锁，忘了写锁内的 Double-Check**：排队的 N 个线程拿到锁后依然挨个回源查库，分布式锁形同虚设。
2. **`tryLock` 顺手传了固定的 `leaseTime`**：会导致 Redisson WatchDog 看门狗失效，一旦慢 SQL 超过租期就会发生“锁提前过期被别人抢走 + 自己执行完误删别人锁”的并发事故。
3. **`finally` 无条件调 `lock.unlock()`**：未抢到锁的线程也会进 `finally`，直接调 `unlock()` 会抛 `IllegalMonitorStateException`。
4. **防穿透的空对象 TTL 设得太长**：若设成 30 分钟，万一该数据随后被真实创建，用户要等半小时才能刷出来；空标记保持 1~2 分钟短 TTL 即可。
