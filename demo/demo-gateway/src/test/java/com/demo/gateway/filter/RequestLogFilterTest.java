package com.demo.gateway.filter;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 不启动 Spring、不连 Nacos，直接调用过滤器的 filter 方法，
 * 验证它会不会放行请求、以及响应返回后是否打印了日志。
 */
class RequestLogFilterTest {

    private final RequestLogFilter filter = new RequestLogFilter();

    /** 挂在过滤器的 logger 上，用来捕获日志内容 */
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    private Logger logger;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(RequestLogFilter.class);
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    @DisplayName("过滤器会把请求交给后面的过滤器链，而不是拦截掉")
    void shouldPassRequestToNextFilter() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/user/info").build());

        AtomicBoolean chainCalled = new AtomicBoolean(false);
        GatewayFilterChain chain = e -> {
            chainCalled.set(true);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertThat(chainCalled).isTrue();
    }

    @Test
    @DisplayName("响应返回后会打印方法、路径和状态码")
    void shouldLogMethodPathAndStatus() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/user/info").build());
        exchange.getResponse().setStatusCode(HttpStatus.OK);

        filter.filter(exchange, e -> Mono.empty()).block();

        assertThat(appender.list)
                .anySatisfy(event -> assertThat(event.getFormattedMessage())
                        .contains("[gateway]")
                        .contains("GET /user/info")
                        .contains("200"));
    }

    @Test
    @DisplayName("执行顺序为 -1，保证比默认过滤器更早执行")
    void shouldRunBeforeDefaultFilters() {
        assertThat(filter.getOrder()).isEqualTo(-1);
    }
}
