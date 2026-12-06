# Spring Web 全局增强与条件装配（`blog-common` 核心机制拆解）

## 1. 解决什么问题

微服务拆分后，`user-info-service`、`blog-info-service`、`gateway-service` 共同依赖底层公共包 `blog-common`，面临两个核心工程问题：

1. **每个接口重复写包装与异常处理代码**
   - 如果没有全局增强，每个 Controller 方法都要手动返回 `Result.success(...)`、手动写 `try-catch` 捕获业务异常与参数校验异常，代码高度冗余且容易遗漏。
2. **公共包被不同职责的服务共用时的“依赖冲突与强绑定”**
   - `blog-common` 里放了 `RedisUtil` 和 `RedissonConfig`，但 `gateway-service` 根本没引 Redis，`user-info-service` 也没引 Redisson。如果无条件注册 Bean，没引对应依赖的服务一启动就会因缺类直接崩溃。

---

## 2. 核心概念与底层机制

### 2.1 一次请求在 Spring MVC 中的增强链路

```mermaid
flowchart TD
    Req["前端发起 HTTP 请求"] --> DS["DispatcherServlet 总入口"]
    DS --> Ctrl["反射调用业务 Controller 方法"]
    Ctrl -->|"正常返回对象 body"| RBP["RequestResponseBodyMethodProcessor"]
    Ctrl -->|"抛出异常 (如 BlogException)"| EA["@RestControllerAdvice (ExceptionAdvice)"]

    subgraph AdviceChain["RequestResponseBodyAdviceChain (for 循环接口多态调用)"]
        RBP --> Sup{"1. advice.supports(returnType, ...)"}
        Sup -->|"true (.controller 包下)"| Wrap["2. advice.beforeBodyWrite(...) 包装为 Result"]
        Sup -->|"false (Swagger / Actuator 等)"| Raw["保持原样不包装"]
    end

    EA --> Match["@ExceptionHandler 按子类精确优先匹配"]
    Match --> ErrRes["返回统一错误 Result"]

    Wrap --> Json["HttpMessageConverter 序列化为 JSON"]
    Raw --> Json
    ErrRes --> Json
    Json --> Resp["写回 HTTP 响应给前端"]
```

---

### 2.2 `@RestControllerAdvice` 与 `@ExceptionHandler`：全局异常处理

- **`@RestControllerAdvice` 本质**：`@ControllerAdvice`（全局拦截增强所有 Controller） + `@ResponseBody`（返回值直接序列化为 JSON 写回响应体）。
- **`@ExceptionHandler` 作用**：声明“哪一个方法负责处理哪一类异常”，支持三种常用写法：
  1. **单一异常**：`@ExceptionHandler(BlogException.class)`，默认返回 HTTP `200`，前端根据 `code = -1` 判断业务失败。
  2. **合并多异常 + 指定状态码**：`@ExceptionHandler({A.class, B.class})` 搭配 `@ResponseStatus(HttpStatus.BAD_REQUEST)` 返回 HTTP `400`，方法参数用共同父类 `Exception e` 接收。
  3. **终极兜底**：`@ExceptionHandler(Exception.class)`，服务端记录完整错误堆栈，仅向前端返回通用提示，防止泄露底层 SQL 或表结构细节。
- **核心规则**：
  - **子类精确匹配优先**：抛出 `BlogException` 时优先进入 `handleBlogException`，只有没有任何具体子类匹配上时才落入 `Exception.class`。
  - **位置决定作用域**：写在某个 `@RestController` 内只管当前类；写在 `@RestControllerAdvice` 内则对当前服务所有 Controller 全局生效。

---

### 2.3 `ResponseBodyAdvice`：统一响应包装与回调原理

```java
@Override
public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
    return returnType.getContainingClass().getPackageName().contains(".controller");
}
```

1. **`supports` 的作用**：包装前的“准入开关”。返回 `true` 才进入 `beforeBodyWrite` 套上 `Result` 外壳；返回 `false` 直接原样放行。
2. **`MethodParameter returnType` 是什么**：
   - 它不是业务返回的数据本身，而是刚执行完的那个 Controller 方法的**“方法身份证”**（可拿到方法名 `getMethod()`、返回类型 `getParameterType()`、所在类 `getContainingClass()`、方法注解等）。
   - *为什么叫“方法参数”？* Spring 内部将入参下标编为 `0, 1, 2...`，把**返回值下标定为 `-1`**，统一复用 `MethodParameter` 类表示。
3. **Spring 是怎么调用 `supports` 的？**
   - **不是反射，而是普通的 Java 接口多态（接口回调）**：Spring 启动时扫描所有实现 `ResponseBodyAdvice` 的 `@ControllerAdvice` Bean 放进内部 `List`；每次接口返回并在转 JSON 前，`RequestResponseBodyMethodProcessor` 用 `for` 循环遍历该 `List`，直接通过接口引用调用 `advice.supports(...)` 和 `advice.beforeBodyWrite(...)`。

---

### 2.4 高频语法与注解拆解

#### ① `instanceof` 与 JDK 16+ 模式匹配
运行时判断左边对象是否为右边类（或其子类/接口）的实例；左边为 `null` 时安全返回 `false`。

```java
// 传统写法：判断后还需手动强转
if (e instanceof BindException) {
    BindException ex = (BindException) e;
    ex.getBindingResult();
}

// JDK 16+ 模式匹配写法：判断 + 强转二合一
if (e instanceof BindException ex) {
    ex.getBindingResult(); // 直接使用强转后的 ex
}
```

#### ② `Stream` 流式提取并拼接校验错误信息

```java
String message = ex.getAllErrors()                       // 1. 取出所有错误对象列表：[错误对象1, 错误对象2]
        .stream()                                        // 2. 转为 Stream 流水线
        .map(MessageSourceResolvable::getDefaultMessage) // 3. 方法引用（等价于 err -> err.getDefaultMessage()），提取注解上的 message
                                                         //    变为：["用户名不能为空", "邮箱格式不正确"]
        .collect(Collectors.joining("; "));              // 4. 用 "; " 拼接为单个字符串："用户名不能为空; 邮箱格式不正确"
```

#### ③ Lombok `@SneakyThrows`
- **作用**：编译期自动生成 `try-catch` 并利用泛型擦除绕过 Java 编译器的“受检异常（Checked Exception）”检查，无需手写 `try-catch` 或 `throws`。
- **典型场景**：重写父接口 `ResponseBodyAdvice.beforeBodyWrite` 时，内部调用了抛出 `JsonProcessingException` 的 `objectMapper.writeValueAsString(...)`，而 Java 语法规定**子类重写方法不能抛出比父接口范围更大的受检异常**，此时使用 `@SneakyThrows` 最为简洁。

---

### 2.5 `@ConditionalOn...` 条件自动装配与优雅降级

核心目标：**满足指定条件才注册 Bean，不满足则静默跳过（多个条件并列时为 `AND` 关系）**。

| 注解 | 判断依据 | 典型用法与效果 |
|---|---|---|
| `@ConditionalOnClass(Redisson.class)` | 类路径（`pom.xml`）中是否存在该类 | 只有引了 Redisson 的博客服务才装配；网关和用户服务自动跳过，不报缺类错误。 |
| `@ConditionalOnProperty(...)` | `application.yml` 中的配置项值 | **默认开**：`havingValue = "true", matchIfMissing = true`（不配也开启，配 `false` 一键关缓存）；<br/>**默认关**：不写 `matchIfMissing`（默认为 `false`，未启 RabbitMQ 时服务照常启动，配 `true` 才开启）。 |
| `@ConditionalOnMissingBean(RedissonClient.class)` | 容器里是否**还没有**同类 Bean | 默认单机配置的“礼貌退让”：若服务自定义了哨兵/集群版 `RedissonClient`，默认配置自动退让，不报冲突。 |

**消费端配套降级（`ObjectProvider<T>`）**：
当 Bean 可能因条件不满足而未注册时，消费端不能强注入，而是用 `ObjectProvider<RedisUtil>` 配合 `getIfAvailable()` 获取——有则正常使用，无则返回 `null` 自动降级为直查 MySQL。

---

## 3. 在本项目中的对应位置

| 模块 / 文件 | 涉及知识点 |
|---|---|
| [`ExceptionAdvice.java`](../meng-blog-cloud/blog-common/src/main/java/com/meng/blog/common/advice/ExceptionAdvice.java) | `@RestControllerAdvice`、`@ExceptionHandler`、`@ResponseStatus`、`instanceof` 模式匹配、`Stream` 拼接 |
| [`ResponseAdvice.java`](../meng-blog-cloud/blog-common/src/main/java/com/meng/blog/common/advice/ResponseAdvice.java) | `ResponseBodyAdvice`、`supports` / `MethodParameter`、`String` 返回值特判、`@SneakyThrows` |
| [`RedissonConfig.java`](../meng-blog-cloud/blog-common/src/main/java/com/meng/blog/common/config/RedissonConfig.java) | `@ConditionalOnClass` + `@ConditionalOnProperty` + `@ConditionalOnMissingBean` 三重条件装配 |
| [`RedisUtil.java`](../meng-blog-cloud/blog-common/src/main/java/com/meng/blog/common/util/RedisUtil.java) | `@ConditionalOnClass` 与缓存总开关 `blog.cache.enabled` |
| [`RabbitMqConfig.java`](../meng-blog-cloud/user-info/user-info-service/src/main/java/com/meng/blog/user/config/RabbitMqConfig.java) | `@ConditionalOnProperty` 默认关闭（按需开启 MQ） |
| [`BlogServiceImpl.java`](../meng-blog-cloud/blog-info/blog-info-service/src/main/java/com/meng/blog/blog/service/impl/BlogServiceImpl.java) | `ObjectProvider.getIfAvailable()` 无 Bean 时安全降级 |

---

## 4. 容易踩的坑

1. **`ResponseAdvice.supports` 无脑写 `return true`**
   - 会把 Spring Boot 自带的 `/error` 控制器、Swagger/Knife4j 接口文档、Actuator 监控端点的返回值也强行套一层 `Result`，导致文档页面解析失败。用 `.contains(".controller")` 限定只包装业务包即可规避。
2. **Controller 直接返回 `String` 时的类型转换报错**
   - 返回 `String` 时 Spring 会优先选用 `StringHttpMessageConverter`（它要求入参必须是 `String`），如果 `beforeBodyWrite` 直接返回 `Result` 对象会抛 `ClassCastException`。因此在 `body instanceof String` 分支必须手动用 `ObjectMapper` 序列化为 JSON 字符串返回。
3. **`@ConditionalOnClass` 只贴在 `@Bean` 方法上而没贴在配置类头顶**
   - JVM 解析配置类的字节码方法签名时，一旦发现返回类型（如 `RedissonClient`）不存在就会提前报 `NoClassDefFoundError`；必须把 `@ConditionalOnClass(Redisson.class)` 放在 `@Configuration` 类头顶先一步挡住。
4. **滥用 `@SneakyThrows` 吞掉业务感知**
   - 需要重试、回滚、补偿告警的异常（如删缓存失败、发 MQ 失败）必须显式 `try-catch` 处理，不能用 `@SneakyThrows` 一甩了之。
