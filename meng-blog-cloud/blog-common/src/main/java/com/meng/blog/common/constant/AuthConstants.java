package com.meng.blog.common.constant;

/**
 * 鉴权相关的常量：网关与下游服务共用，避免各写各的字符串
 */
public final class AuthConstants {

    /** 前端携带令牌的请求头 */
    public static final String TOKEN_HEADER = "user_token";

    /** 网关校验通过后，把用户 id 放进这个请求头传给下游服务 */
    public static final String USER_ID_HEADER = "X-User-Id";

    /** 令牌载荷中存放用户 id 的 key */
    public static final String CLAIM_USER_ID = "id";

    /** 令牌载荷中存放用户名的 key */
    public static final String CLAIM_USER_NAME = "name";

    private AuthConstants() {
    }
}
