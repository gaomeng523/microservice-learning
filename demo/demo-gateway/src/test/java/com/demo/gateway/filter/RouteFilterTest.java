package com.demo.gateway.filter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.factory.AbstractNameValueGatewayFilterFactory;
import org.springframework.cloud.gateway.filter.factory.AddRequestHeaderGatewayFilterFactory;
import org.springframework.cloud.gateway.filter.factory.StripPrefixGatewayFilterFactory;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 路由过滤器（GatewayFilter）的单元测试：
 * 直接从工厂里 apply 出过滤器，验证它对请求做了哪些改造。
 */
class RouteFilterTest {

    /** 记录传给下一个过滤器的 exchange，用来断言被改造后的请求 */
    private final AtomicReference<ServerWebExchange> passedExchange = new AtomicReference<>();

    private final GatewayFilterChain chain = exchange -> {
        passedExchange.set(exchange);
        return Mono.empty();
    };

    @Test
    @DisplayName("AddRequestHeader 会给请求加一个 header，然后继续放行")
    void shouldAddRequestHeader() {
        AbstractNameValueGatewayFilterFactory.NameValueConfig config =
                new AbstractNameValueGatewayFilterFactory.NameValueConfig();
        config.setName("X-Gateway");
        config.setName("X-Gateway");
        config.setValue("demo-gateway");

        GatewayFilter filter = new AddRequestHeaderGatewayFilterFactory().apply(config);
        filter.filter(exchange("/user/info"), chain).block();

        assertThat(passedExchange.get().getRequest().getHeaders().getFirst("X-Gateway"))
                .isEqualTo("demo-gateway");
    }

    @Test
    @DisplayName("StripPrefix=1 会去掉路径的第一段，再交给下游")
    void shouldStripFirstPathSegment() {
        StripPrefixGatewayFilterFactory.Config config = new StripPrefixGatewayFilterFactory.Config();
        config.setParts(1);

        GatewayFilter filter = new StripPrefixGatewayFilterFactory().apply(config);
        filter.filter(exchange("/api/user/info"), chain).block();

        // 下游服务看到的是 /user/info，而不是 /api/user/info
        assertThat(passedExchange.get().getRequest().getURI().getPath()).isEqualTo("/user/info");
    }

    @Test
    @DisplayName("StripPrefix 只影响路径，查询参数保持原样")
    void shouldKeepQueryStringWhenStrippingPrefix() {
        StripPrefixGatewayFilterFactory.Config config = new StripPrefixGatewayFilterFactory.Config();
        config.setParts(1);

        GatewayFilter filter = new StripPrefixGatewayFilterFactory().apply(config);
        filter.filter(exchange("/api/user/greet?name=zhangsan"), chain).block();

        assertThat(passedExchange.get().getRequest().getURI().getPath()).isEqualTo("/user/greet");
        assertThat(passedExchange.get().getRequest().getURI().getQuery()).isEqualTo("name=zhangsan");
    }

    private MockServerWebExchange exchange(String path) {
        return MockServerWebExchange.from(MockServerHttpRequest.get(path).build());
    }
}
