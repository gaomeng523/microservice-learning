# demo

这里放自己手搭的最小可运行骨架（不复制参考项目源码）。

计划包含：

- `demo-parent`：父 pom，统一依赖版本
- `demo-gateway`：Spring Cloud Gateway，端口 8080
- `demo-order-service`：一个业务服务，端口 8081

做到以下 4 条即算完成：

1. 网关与服务都注册进 Nacos
2. 通过网关地址访问到服务接口
3. 在 Nacos 改配置，服务不重启即可读到新值
4. 服务间用 `@FeignClient` + 服务名调通
