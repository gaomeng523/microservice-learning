package com.demo.gateway.filter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 全局过滤器：对所有经过网关的请求生效，打印「方法 + 路径 → 状态码 + 耗时」
 * 用来观察请求在网关里的进出，以及路由是否命中
 */
@Component
public class RequestLogFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(RequestLogFilter.class);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String method = String.valueOf(exchange.getRequest().getMethod());
        String path = exchange.getRequest().getURI().getPath();
        long start = System.currentTimeMillis();

        // chain.filter 是「放行」，.then 里的逻辑在响应返回后执行
        return chain.filter(exchange).then(Mono.fromRunnable(() -> log.info(
                "[gateway] {} {} -> {} ({} ms)",
                method, path, exchange.getResponse().getStatusCode(),
                System.currentTimeMillis() - start)));
    }

    @Override
    public int getOrder() {
        // 数值越小越先执行
        return -1;
    }
}
