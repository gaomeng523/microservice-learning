# microservice-learning

微服务学习过程记录：笔记 + 最小 Demo + 每日进展。

参考项目为比特 Java 脚手架（bite-framework-java），本仓库只记录个人学习内容，**不包含其源码**。

## 学习目标与验收

| 目标 | 验收标准 | 状态 |
|---|---|---|
| 服务发现与配置中心 | 能在 Nacos 看到服务实例；改配置不重启生效 | 已完成 |
| 网关 | 能画出 浏览器 → 网关 → 服务 的路径；说清 401/403 来源 | 已完成（路由、过滤器、链路实测、路由托管 Nacos 动态刷新、JWT 统一鉴权） |
| 服务间调用 | 能手写一个 `@FeignClient`，用服务名调通另一个服务 | 已完成 |
| 分布式缓存与消息 | 说清穿透/击穿/雪崩处理方案；锁为何用 Redisson | 已完成（穿透/击穿/雪崩、Redisson 锁、事务后钩子与 RabbitMQ 跨服务最终一致性） |
| 最小可运行 Demo | 网关 + 服务注册成功、经网关访问、配置热更新、Feign 调通 | 已完成 |
| 微服务改造实战 | 把单体博客拆成 网关 + 用户服务 + 博客服务，原接口 27 项验收全过 | 已完成 |

## 目录结构

```
README.md     学习目标、进度与索引
notes/        主题笔记（nacos、gateway、openfeign、redis ...）
daily/        每日记录
demo/         自己搭的最小骨架工程
assets/       截图、时序图
```

## 记录约定

- 每日一记，只写「做了什么 / 卡在哪 / 怎么解决 / 结论」，不抄课件
- commit 前缀：`docs:` 笔记、`feat:` 代码、`fix:` 排错修复
- 卡住的问题开 Issue，解决后补结论再关闭
- 不提交任何密码与密钥，配置统一用环境变量占位符

## 进度

- [x] 2026-12-02 仓库初始化
- [x] 2026-12-02 学习 Nacos 注册中心 / 配置中心、负载均衡、OpenFeign；demo 两个服务跑通「注册 + 服务发现 + Feign 调用」
- [x] 2026-12-03 学习 Gateway：新增 demo-gateway，路由 + 全局/路由过滤器 + 6 个单元测试，三跳链路实测通过；路由托管到 Nacos，改路由不重启生效
- [x] 2026-12-03 ~ 12-04 实战单体博客微服务化改造（`meng-blog-cloud`：网关 JWT 鉴权、用户/博客分库、`api/service` 分层、用户注册）
- [x] 2026-12-06 学习 `@Conditional` 条件装配、封装 `JsonUtil`（Fastjson2）与 `RedisUtil`、升级注册邮箱验证码与防刷、接入 Redisson 解决缓存击穿、通过 `TransactionUtil.afterCommit` 与 RabbitMQ（含 Confirm、手动 ACK、Redis 幂等、死信队列）实现跨服务数据最终一致性
