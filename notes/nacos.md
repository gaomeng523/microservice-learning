# Nacos：注册中心与配置中心

## 1. 解决什么问题

单体应用只有一个进程，配置写在 `application.yml`，也不存在“服务地址”问题。拆成微服务后出现两个新问题：

- 服务 A 要调服务 B，但 B 的 IP 和端口会变，而且 B 可能有多台实例 —— 需要**注册中心**
- 同一份代码要在 dev / test / prd 连不同的库和 Redis，改配置就要重新打包 —— 需要**配置中心**

Nacos 一个进程把这两件事都做了，但它们是**两套独立的能力和接口**。

## 2. 两套能力

| 能力 | 做什么 | 客户端配置 | 服务端接口 |
|---|---|---|---|
| 服务注册与发现 | 实例上线时注册地址，调用方按服务名取实例列表 | `spring.cloud.nacos.discovery.*` | `v1/ns/*` |
| 配置管理 | 存配置、推送变更，客户端监听并刷新 | `spring.cloud.nacos.config.*` | `v1/cs/configs` |

判断某条链路通没通，不要靠猜，看现象：

- 服务列表里有实例 → 注册中心通了
- 用服务名能调通（`@FeignClient(name = "xxx")`、`lb://xxx`）→ 服务发现通了
- 配置值不是代码里的默认值 → 配置中心通了

## 3. 关键配置与规则

**Data ID 命名规则**：`${spring.application.name}-${spring.profiles.active}.${file-extension}`

本工程是 `demo-user-service-dev.yaml`，所以 `spring.application.name` 和 `profiles.active` 一起决定了去 Nacos 拉哪一份配置，写错一个字符就是“拉不到”。

**`bootstrap.yml` 而不是 `application.yml`**：它的加载时机早于 `application.yml`，因为要先知道 Nacos 地址、账号和服务名，才能去拉配置。Spring Boot 3 默认不加载它，必须引入：

```xml
<dependency>
    <groupId>org.springframework.cloud</groupId>
    <artifactId>spring-cloud-starter-bootstrap</artifactId>
</dependency>
```

官方现在也支持 `application.yml` + `spring.config.import: optional:nacos:xxx.yaml` 的写法，效果等价。

**discovery 和 config 要分别写** `server-addr` / `username` / `password`，两段不会互相继承。

## 4. 本项目（bite-framework-java）中的位置

- 5 个服务的 `bootstrap.yml` 都有 `discovery` + `shared-configs` 两段
- 配置 data-id：`share-common`、`share-redis`、`share-mysql`、`share-caffeine`、`share-rabbitmq`、`share-map` / `share-sms`，加上每个服务的 `bite-xxx-test.yaml`
- 网关路由也托管在 Nacos 的 `bite-gateway-test.yaml` 里，改完不用重新打包
- 按环境隔离靠命名空间 `frameworkjava-${RUN_ENV}`，SQL 导出里能看到 `tenant_id = frameworkjava-test`

## 5. 踩过的坑

- **命名空间大小写**：仓库里是全小写 `frameworkjava-xxx`，如果 Nacos 服务端建的是大小写不同的 ID，会连上但拉不到配置
- **注册成功但配置为空**：先确认内容真的建了（Data ID、Group、命名空间、是否发布），再看代码
- **服务列表为空且没有明显报错**：多半是 `spring-cloud-starter-bootstrap` 没引，`bootstrap.yml` 整份被忽略
- **多网卡注册错 IP**：VMware / 模拟器会多出虚拟网卡，实例可能注册到 `192.168.x.1` 上。本机学习可固定 `discovery.ip: 127.0.0.1`
