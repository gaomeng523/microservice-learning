# 事务一致性边界与 RabbitMQ 跨服务最终一致性

## 1. 解决什么问题

当单体博客拆分为 `blog-info-service`（`meng_blog_blog` 库）和 `user-info-service`（`meng_blog_user` 库）后，数据库层面的外键与单机事务不再跨库生效。在维护「用户累计发博数 `blog_count`」及「缓存双写」时面临两大核心难题：

1. **单服务内：本地 `@Transactional` 与外部副作用（删缓存 / 发 MQ / 释放锁）的时序错位**
   - 如果在 `@Transactional` 方法还没 `commit` 时就提前删了 Redis 缓存，并发读线程回源会读到未提交前的旧数据并写回缓存（脏缓存）。
   - 如果在 `@Transactional` 方法还没 `commit` 时就发出了 MQ 消息，一旦后续代码异常触发数据库回滚，下游用户服务却已经把 `blog_count + 1`（幽灵消息）。
   - 如果把分布式锁 `lock.unlock()` 写在 `@Transactional` 方法内部的 `finally` 里，**锁释放早于事务提交**，下一个抢到锁的线程依然读到未提交的旧数据。
2. **跨微服务：用同步 Feign 更新 `blog_count` 的弊端**
   - **强耦合**：用户服务重启维护期间，博客服务连发文章都会报错。
   - **数据不一致**：博客落库成功但 Feign 调用超时失败，两边计数永久失准。

---

## 2. 核心概念与方案

### 2.1 `TransactionUtil.afterCommit` 事务提交后钩子（第 2 站核心）

利用 Spring 的 `TransactionSynchronizationManager.registerSynchronization` 注册 `afterCommit()` 回调：

```text
开启本地事务 → 执行 MySQL 增删改 → 方法返回触发真正 commit
                                         ↓（仅 commit 成功后触发）
                           afterCommit 回调：删 Redis 缓存（带重试） + 发送 RabbitMQ 消息
```

配合两条铁律：
1. **加锁与事务的包裹顺序**：若写操作需加分布式锁，**锁必须包在 `@Transactional` 外面**（即「加锁 → 开启事务 → 提交事务 → 释放锁」），绝不能在事务未提交时提前放锁。
2. **删缓存异常隔离 + 重试**：`afterCommit` 中对 `redisUtil.delete(key)` 做 2 次立即重试并捕获异常打告警日志，既降低网络闪断带来的不一致概率，又防止因缓存异常把已提交成功的 HTTP 请求误报为 500。

### 2.2 RabbitMQ 消息拓扑设计（含死信队列 DLX / DLQ）

```text
blog-info-service (Producer)
      │  routingKey = blog.count.change
      ▼
[blog.direct.exchange] (durable)
      │
      ▼
[blog.user.count.queue] (durable) ── 首次异常 basicNack(requeue=true) 重试 1 次
      │
      │ 重试仍失败 / 毒消息 basicNack(requeue=false)
      ▼
[blog.dlx.exchange] ──► [blog.user.count.dlq] ──► onDeadLetter 告警待补偿
```

### 2.3 消息队列面试必问三大保障

#### （1）如何保证消息不丢失？（三段链路全保）

| 阶段 | 风险 | 本项目落地方案 |
|---|---|---|
| **生产者 → Broker** | 网络丢包、路由不到队列 | 开启 `publisher-confirm-type: correlated` + `publisher-returns: true` + `mandatory: true`，在 `BlogCountProducer` 注册 `ConfirmCallback` 与 `ReturnsCallback` 告警 |
| **Broker 自身** | RabbitMQ 宕机内存丢失 | Exchange `durable = true`、Queue `durable = true`、Spring AMQP 消息默认 `PERSISTENT` 持久化 |
| **Broker → 消费者** | 自动 ACK 下业务刚拿到消息就崩了 | 配置 `acknowledge-mode: manual`（手动确认），必须等 MySQL 更新落库后才调 `channel.basicAck` |

#### （2）如何解决重复消费？（消费端幂等性）

MQ 为保证不丢消息采用 **At-Least-Once（至少投递一次）**，网络抖动重发会导致同一条消息到达多次。`BlogCountConsumer` 使用 **全局唯一 `messageId` + Redis 三态幂等表**：

1. 收到消息先查 `mq:idempotent:blog_count:{messageId}`：若状态为 `DONE`，直接跳过 SQL 并 `basicAck`。
2. 用 `redisUtil.setIfAbsent(key, "PROCESSING", 5min)` 抢占执行权，防止多实例并发消费同一条消息。
3. 执行数据库原子更新：`UPDATE user_info SET blog_count = GREATEST(0, IFNULL(blog_count, 0) + #{delta}) WHERE id = #{userId}`（避免先 `select` 再 `update` 造成并发覆盖）。
4. 成功后将 key 更新为 `DONE`（保留 24 小时），再手动 `basicAck`；若抛异常则 `delete` 掉 `PROCESSING` 标记允许重试。

#### （3）毒消息与死循环怎么防？

如果某条消息本身 JSON 损坏或触发数据库死错，无脑 `requeue = true` 会导致每秒几千次无限死循环重投：
- JSON 非法的毒消息：直接 `basicNack(tag, false, false)` 送进死信队列 `blog.user.count.dlq`。
- 业务执行异常：检查 `amqpMessage.getMessageProperties().getRedelivered()`——首次失败 `requeue = true` 重试一次；重试仍失败则 `requeue = false` 转入死信队列并触发告警日志。

---

## 3. 在本项目中的对应位置

- 事务提交后执行工具：`meng-blog-cloud/blog-common/.../util/TransactionUtil.java`
- MQ 交换机/队列/死信常量与契约：`meng-blog-cloud/blog-common/.../constant/MqConstants.java`、`pojo/mq/BlogCountMessage.java`
- 生产者（含 Confirm/Return 回调）：`meng-blog-cloud/blog-info/blog-info-service/.../mq/BlogCountProducer.java`
- 触发端（发博 `+1`、删博 `-1`、事务后删缓存重试）：`meng-blog-cloud/blog-info/blog-info-service/.../service/impl/BlogServiceImpl.java`
- 队列与死信拓扑声明：`meng-blog-cloud/user-info/user-info-service/.../config/RabbitMqConfig.java`
- 消费者（手动 ACK + Redis 三态幂等 + 死信监听）：`meng-blog-cloud/user-info/user-info-service/.../mq/BlogCountConsumer.java`
- RabbitMQ Docker Compose：`meng-blog-cloud/deploy/docker/docker-compose-rabbitmq.yml`

---

## 4. 本地开启与验证步骤

默认 `blog.mq.enabled` 为 `false`（通过 `@ConditionalOnProperty` 和 `auto-startup: false` 保证未启动 RabbitMQ 时服务不报连接错）。启动体验完整跨服务同步时：

1. **给已有用户表补上 `blog_count` 列**（新库执行 `sql/init-user.sql` 已自带）：
   ```sql
   ALTER TABLE meng_blog_user.user_info ADD COLUMN blog_count INT NOT NULL DEFAULT 0 AFTER email;
   ```
2. **启动 RabbitMQ**（Docker 方式）：
   ```powershell
   docker compose -f meng-blog-cloud/deploy/docker/docker-compose-rabbitmq.yml up -d
   ```
   管理后台：`http://127.0.0.1:15672`（账号密码 `guest / guest`）。
3. **开启 MQ 开关启动用户服务与博客服务**：
   在环境变量中加 `BLOG_MQ_ENABLED=true`（或直接把两个服务 `application.yml` 里的 `blog.mq.enabled` 改为 `true`）。
4. **验证效果**：
   调用 `POST /blog/add` 发一篇博客 → 观察 `blog-info-service` 打印发送日志与 Confirm 确认 → `user-info-service` 收到消息把 `blog_count + 1` → 调用 `GET /user/getUserInfo?userId=1` 看到 `blogCount` 自动增加！
