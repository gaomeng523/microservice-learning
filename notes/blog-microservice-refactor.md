# 实战：把单体博客改造成微服务

## 1. 起点

`meng-blog` 是单体 Spring Boot 应用：一个 `src`，6 个接口，2 张表，JWT 校验靠 `HandlerInterceptor`，`getAuthorInfo` 直接在自己进程里查 `blog_info` 表。

改造后代码在 `meng-blog-cloud`，原单体保留不动，方便对照。

## 2. 目标结构

```
meng-blog-cloud
├── meng-blog-common-core   统一返回 / 业务异常 / JWT / 密码工具（不依赖 Web）
├── meng-blog-common-web    统一返回包装 / 全局异常处理（Servlet 专用）
├── meng-blog-user-service  18081：登录签发令牌、用户信息、作者信息
├── meng-blog-blog-service  18082：博客列表 / 详情 / 增删改
└── meng-blog-gateway       18080：路由 + JWT 鉴权
```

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

## 4. 为什么 common 要拆成两个模块

网关是 WebFlux，只要 classpath 上出现 `spring-boot-starter-web` 就会启动失败（Spring MVC 与 WebFlux 冲突）。所以：

- `common-core`：只有 POJO、工具类，网关和 Servlet 服务都能引
- `common-web`：`ResponseBodyAdvice`、`@RestControllerAdvice` 这些基于 Servlet 的东西，只有两个业务服务引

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

## 7. 和单体比，多了什么、多了哪些成本

多出来的能力：

- 用户和博客可以独立部署、独立扩容（`--server.port` 起第二个实例就能负载均衡）
- 鉴权收口到网关，新增服务不用再写一遍拦截器
- 网关路由在 Nacos 里改，不重启生效

付出的成本：

- 一个请求要跨 2~3 个进程，排查问题必须能画出链路
- 数据库拆开后，原来一句 join 变成一次远程调用，还要处理「博客存在但作者被删」
- 需要额外的注册中心、配置中心，本地开发至少多起 1 个 Nacos
