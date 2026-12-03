package com.meng.blog.common.util;

import com.meng.blog.common.constant.AuthConstants;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.StringUtils;

import javax.crypto.SecretKey;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

/**
 * JWT 令牌工具类：用户服务负责签发，网关负责校验，两边必须用同一个密钥
 * <p>
 * 故意不加 @Component：不是每个服务都需要 JWT（比如博客服务），
 * 由真正需要它的服务自己在配置类里注册 Bean。
 */
@Slf4j
public class JWTUtils {

    private final SecretKey secretKey;

    /** 过期时长，单位毫秒 */
    private final long expiration;

    public JWTUtils(@Value("${blog.jwt.secret}") String secret,
                    @Value("${blog.jwt.expiration:86400000}") long expiration) {
        this.secretKey = Keys.hmacShaKeyFor(Decoders.BASE64.decode(secret));
        this.expiration = expiration;
    }

    /**
     * 生成令牌
     *
     * @param claim 自定义载荷，建议只放 id、name 这类非敏感信息
     */
    public String genJwt(Map<String, Object> claim) {
        return Jwts.builder()
                .claims(claim)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + expiration))
                .signWith(secretKey)
                .compact();
    }

    /**
     * 校验并解析令牌
     *
     * @return 解析成功返回载荷；令牌为空、被篡改或已过期时返回 null
     */
    public Claims parseJWT(String jwt) {
        if (!StringUtils.hasLength(jwt)) {
            return null;
        }
        try {
            return Jwts.parser()
                    .verifyWith(secretKey)
                    .build()
                    .parseSignedClaims(jwt)
                    .getPayload();
        } catch (Exception e) {
            log.info("解析令牌失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 从令牌中获取用户 id
     */
    public Integer getUserId(Claims claims) {
        if (claims == null) {
            return null;
        }
        Object userId = new HashMap<>(claims).get(AuthConstants.CLAIM_USER_ID);
        return userId instanceof Number number ? number.intValue() : null;
    }
}
