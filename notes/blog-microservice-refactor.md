# 实战：把单体博客改造成微服务

## 1. 起点

`meng-blog` 是单体 Spring Boot 应用：一个 `src`，6 个接口，2 张表，JWT 校验靠 `HandlerInterceptor`，`getAuthorInfo` 直接在自己进程里查 `blog_info` 表。

改造后代码在 `meng-blog-cloud`，原单体保留不动，方便对照。

## 2. 目标结构

```
meng-blog-cloud
├── blog-common                 统一返回 / 业务异常 / JWT / 密码工具 / 全局异常处理
├── blog-info
│   ├── blog-info-api           DTO + Feign 接口（别的服务只依赖这个）
│   └── blog-info-service       18082：博客列表 / 详情 / 增删改
├── user-info
│   ├── user-info-api           登录 / 用户信息 DTO
│   └── user-info-service       18081：登录签发令牌、用户信息、作者信息
├── gateway-service             18080：路由 + JWT 鉴权
└── pom.xml
```

领域拆成 `-api` + `-service` 的意义：

| 模块 | 放什么 | 谁能引 |
|---|---|---|
| `xxx-api` | DTO、Feign 接口 | 任何需要调用该领域的服务 |
| `xxx-service` | Controller、Service、Mapper、Entity、启动类 | 不对外，只由自己打包运行 |

用户服务调博客服务时，只依赖 `blog-info-api`，看不到 `blog-info-service` 里的表结构、Mapper 和实现。这就是「面向契约编程」在微服务里的落地：对方内部怎么改，只要契约不变，调用方不用动。

三个决策：

| 决策 | 选择 | 原因 |
|---|---|---|
| 拆分粒度 | 用户 + 博客 + 网关 | 两个领域边界清楚，跨服务调用点只有一个 |
| 数据库 | `meng_blog_user` / `meng_blog_blog` 两个库 | 强迫自己不能「偷偷 join 别人的表」 |
| 鉴权位置 | 网关统一校验 | 和 bite-framework-java 的 `AuthFilter` 一致，服务只认 `X-User-Id` |

## 3. 请求怎么走

```
POST /user/login   → 网关白名单 → 用户服务（验密码、签 JWT）
GET  /blog/getList → 网关校验 user_token → 加 X-User-Id → 博客服务
GET  /user/getAuthorInfo?blogId=2
                   → 网关 → 用户服务 → Feign(lb://meng-blog-blog-service)
                                          → 博客服务 /internal/blog/authorId
                                          → 用户服务再查自己的库
```

两个细节：

- `/internal/**` 网关**不配置路由**，外部访问是 404；服务之间走服务名直连，不走网关
- 网关转发前先删掉客户端自带的 `X-User-Id`，再写入令牌里的 userId

## 4. common 模块怎么同时喂饱网关和业务服务

网关是 WebFlux，只要 classpath 上出现 `spring-boot-starter-web` 就会启动失败（Spring MVC 与 WebFlux 冲突）。但统一返回、全局异常处理又确实是 Servlet 才有的东西。

做法：`blog-common` 里把 `spring-boot-starter-web`、`spring-boot-starter-validation`、`jackson-databind` 全部标成 `provided`——

- 编译期能用到 `@RestControllerAdvice`、`ResponseBodyAdvice`，代码写得出来
- `provided` 不传递，网关依赖 `blog-common` 时不会被带进 MVC
- 两个业务服务自己声明 `spring-boot-starter-web`，聚合出的 fat jar 里有完整依赖

同理，`JWTUtils` 不加 `@Component`：博客服务根本不需要 JWT，被扫描到反而会因为缺少 `blog.jwt.secret` 启动失败。改成「谁用谁注册 Bean」。

## 5. 实测结果

用原项目自带的 `scripts/api_test.py`（27 项断言，BASE 已指向 18080）验收：**27/27 通过**。

额外验证的四个微服务特征：

| 验证 | 结果 |
|---|---|
| 不带 `user_token` 访问 | 网关返回 **401**，请求没有打到服务 |
| 登录后带伪造 `X-User-Id: 2` 发布博客 | 落库作者仍是令牌里的 **userId=1** |
| 绕过网关直连 18082 写入 | `{"code":-1,"errMsg":"未登录"}` |
| 网关访问 `/internal/blog/authorId` | **404**（未配置路由，内部接口不暴露） |
| `/user/getAuthorInfo?blogId=2` | 返回 `lisi`，链路 网关 → 用户服务 → Feign → 博客服务 |

## 6. 踩的坑

1. **`JWTUtils` 带 `@Component`**：被所有服务扫描，博客服务没有 `blog.jwt.secret` 直接启动失败 → 去掉注解，由用户服务和网关各自注册 Bean
2. **Nacos 配置编码**：用 PowerShell 把带中文注释的 YAML 发布上去，落库变成乱码，网关报 `MalformedInputException: Input length = 1`，所有路由丢失 → Nacos 里的内容改成纯 ASCII，注释留在仓库文件里
3. **jar 被占用**：服务还在跑时 `mvn package` 报 `Unable to rename ... .jar`，必须先停进程再打包
4. **`scanBasePackages`**：启动类在 `com.meng.blog.user`，默认扫不到 `com.meng.blog.common` 下的统一返回/异常处理，必须显式加扫
5. **MySQL 客户端路径**：`source` 命令带中文路径会 `Failed to open file`，先把 SQL 复制到 ASCII 路径再执行
6. **拆 api/service 时误删 `pojo/dataobject`**：把 DTO 挪到 `-api` 后顺手删了整个 `pojo` 目录，实体类 `BlogInfo`/`UserInfo` 一起没了，编译才报「找不到符号」。拆模块时按「类」搬，不要按「目录」删

## 7. 和单体比，多了什么、多了哪些成本

多出来的能力：

- 用户和博客可以独立部署、独立扩容（`--server.port` 起第二个实例就能负载均衡）
- 鉴权收口到网关，新增服务不用再写一遍拦截器
- 网关路由在 Nacos 里改，不重启生效

付出的成本：

- 一个请求要跨 2~3 个进程，排查问题必须能画出链路
- 数据库拆开后，原来一句 join 变成一次远程调用，还要处理「博客存在但作者被删」
- 需要额外的注册中心、配置中心，本地开发至少多起 1 个 Nacos

## 8. 本地怎么跑起来

前置：MySQL 5.7+、Nacos 单机（8848）。

```powershell
# 1. 建库（两个独立库）
mysql -uroot -p --default-character-set=utf8mb4 --execute="source sql/init-user.sql"
mysql -uroot -p --default-character-set=utf8mb4 --execute="source sql/init-blog.sql"

# 2. 发布网关路由到 Nacos（Data ID: gateway-service-dev.yaml，Group: DEFAULT_GROUP）
#    内容照抄 deploy/nacos/gateway-service-dev.yaml

# 3. 打包
mvn -o -DskipTests clean package

# 4. 数据库密码走环境变量，仓库里不存明文
$env:DB_PASSWORD='你的密码'
java -jar user-info/user-info-service/target/user-info-service-1.0.0.jar
java -jar blog-info/blog-info-service/target/blog-info-service-1.0.0.jar
java -jar gateway-service/target/gateway-service-1.0.0.jar
```

登录账号：`zhangsan` / `123456`、`lisi` / `123456`。

验收：`python ../meng-blog/scripts/api_test.py`（27 项断言，BASE 指向 18080）。

`deploy/nacos/gateway-service-dev.yaml` 是 Nacos 配置的仓库副本：它不会被程序读取，但必须和 Nacos 里的内容保持一致，否则换机器重建环境时路由会丢。
