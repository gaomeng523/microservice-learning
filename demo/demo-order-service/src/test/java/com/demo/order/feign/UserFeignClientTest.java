package com.demo.order.feign;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import feign.Feign;
import feign.FeignException;
import feign.codec.Decoder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.openfeign.support.SpringMvcContract;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 不启动 Spring、不连 Nacos，直接用 Feign 构建代理对象，
 * 验证「注解声明的路径」能不能变成真正的 HTTP 请求。
 */
class UserFeignClientTest {

    /** 简易 HTTP 服务，模拟用户服务的返回 */
    private HttpServer server;

    private int port;

    /** 记录实际收到的请求路径，用来断言 Feign 发出的地址 */
    private final AtomicReference<String> requestPath = new AtomicReference<>();

    /** 记录实际收到的查询串，用来断言 @RequestParam 真的拼进了 URL */
    private final AtomicReference<String> requestQuery = new AtomicReference<>();

    /** Feign 默认解码器不支持 Map，这里用 Jackson 兜一下 */
    private static final Decoder JSON_DECODER = (response, type) -> new ObjectMapper()
            .readValue(StreamUtils.copyToByteArray(response.body().asInputStream()),
                    new TypeReference<Map<String, Object>>() {
                    });

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/user/info", exchange -> {
            requestPath.set(exchange.getRequestURI().getPath());
            byte[] body = "{\"service\":\"demo-user-service\",\"port\":\"8081\",\"welcome\":\"这条配置来自 Nacos\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/user/greet", exchange -> {
            String rawQuery = exchange.getRequestURI().getRawQuery();
            requestQuery.set(rawQuery);
            String name = URLDecoder.decode(rawQuery.split("=")[1], StandardCharsets.UTF_8);
            byte[] body = ("{\"service\":\"demo-user-service\",\"port\":\"8081\",\"message\":\"你好，" + name + "\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        port = server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    @DisplayName("接口上的 @GetMapping 会被解析成真实的请求路径，返回的 JSON 能解析成 Map")
    void shouldCallPathDeclaredOnInterface() {
        Map<String, Object> result = client().userInfo();

        assertThat(requestPath.get()).isEqualTo("/user/info");
        assertThat(result)
                .containsEntry("service", "demo-user-service")
                .containsEntry("port", "8081")
                .containsEntry("welcome", "这条配置来自 Nacos");
    }

    @Test
    @DisplayName("@RequestParam 会被拼成 URL 查询参数，并做 URL 编码")
    void shouldSendRequestParamAsQueryString() {
        Map<String, Object> result = client().greet("张三");

        // 原始查询串是 URL 编码后的，解码后应该刚好是 name=张三
        assertThat(URLDecoder.decode(requestQuery.get(), StandardCharsets.UTF_8)).isEqualTo("name=张三");
        assertThat(result).containsEntry("message", "你好，张三");
    }

    @Test
    @DisplayName("服务端返回 404 时抛出 FeignException，并带上状态码")
    void shouldThrowFeignExceptionWhenServerReturnsError() {
        // base url 多拼一段路径，让请求落到一个不存在的地址上
        UserFeignClient brokenClient = Feign.builder()
                .contract(new SpringMvcContract())
                .decoder(JSON_DECODER)
                .target(UserFeignClient.class, "http://127.0.0.1:" + port + "/not-exist");

        assertThatThrownBy(brokenClient::userInfo)
                .isInstanceOf(FeignException.class)
                .satisfies(e -> assertThat(((FeignException) e).status()).isEqualTo(404));
    }

    private UserFeignClient client() {
        // SpringMvcContract 才能识别 @FeignClient 接口里的 @GetMapping
        return Feign.builder()
                .contract(new SpringMvcContract())
                .decoder(JSON_DECODER)
                .target(UserFeignClient.class, "http://127.0.0.1:" + port);
    }
}
