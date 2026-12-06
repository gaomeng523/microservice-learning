package com.meng.blog.gateway.filter;

import com.meng.blog.common.constant.AuthConstants;
import com.meng.blog.common.util.JWTUtils;
import io.jsonwebtoken.Claims;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * 网关统一鉴权：
 * 1. 白名单直接放行（登录、注册、发送验证码接口）
 * 2. 校验 user_token，失败返回 401
 * 3. 校验通过后把 userId 写进 X-User-Id 请求头，下游服务直接取用
 * <p>
 * 同时会先删掉客户端自己带的 X-User-Id，防止伪造身份。
 */
@Slf4j
@Component
public class AuthGlobalFilter implements GlobalFilter, Ordered {

    /** 不需要令牌的路径 */
    private static final Set<String> WHITE_LIST = Set.of("/user/login", "/user/register", "/user/sendCode");

    /** 令牌无效时的返回体 */
    private static final String UNAUTHORIZED_BODY = "{\"code\":-1,\"errMsg\":\"未登录或令牌已失效\"}";

    private final JWTUtils jwtUtils;

    public AuthGlobalFilter(JWTUtils jwtUtils) {
        this.jwtUtils = jwtUtils;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getURI().getPath();

        // 跨域预检请求不带令牌，直接放行
        if (HttpMethod.OPTIONS.equals(request.getMethod())) {
            return chain.filter(withUserId(exchange, null));
        }

        // 登录接口放行，同时清掉可能伪造的 X-User-Id
        if (WHITE_LIST.contains(path)) {
            return chain.filter(withUserId(exchange, null));
        }

        String userToken = request.getHeaders().getFirst(AuthConstants.TOKEN_HEADER);

        Claims claims = jwtUtils.parseJWT(userToken);
        Integer userId = jwtUtils.getUserId(claims);
        if (userId == null) {
            log.info("令牌校验失败, 拦截请求: {}", path);
            return unauthorized(exchange);
        }

        log.info("令牌校验通过, userId: {}, 放行: {}", userId, path);
        return chain.filter(withUserId(exchange, userId));
    }

    /**
     * 把 userId 写进请求头；userId 为 null 时只做「删除伪造头」
     */
    private ServerWebExchange withUserId(ServerWebExchange exchange, Integer userId) {
        ServerHttpRequest request = exchange.getRequest().mutate()
                .headers(headers -> {
                    headers.remove(AuthConstants.USER_ID_HEADER);
                    if (userId != null) {
                        headers.set(AuthConstants.USER_ID_HEADER, String.valueOf(userId));
                    }
                }).build();
        return exchange.mutate().request(request).build();
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        DataBuffer buffer = response.bufferFactory()
                .wrap(UNAUTHORIZED_BODY.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }

    /**
     * 数字越小越先执行：鉴权要排在路由转发之前
     */
    @Override
    public int getOrder() {
        return -100;
    }
}
