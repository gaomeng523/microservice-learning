package com.meng.blog.common.util;

import org.springframework.util.DigestUtils;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * 密码加密工具：加盐 MD5
 * <p>
 * 存储格式为「32 位盐值 + md5(盐值 + 明文)」，共 64 位。
 */
public class SecurityUtil {

    private static final int SALT_LENGTH = 32;

    private static final int FINAL_PASSWORD_LENGTH = 64;

    private SecurityUtil() {
    }

    /**
     * 加密：每次生成不同的盐值，返回 64 位密文
     */
    public static String encrypt(String password) {
        String salt = UUID.randomUUID().toString().replace("-", "");
        String finalPassword = DigestUtils.md5DigestAsHex((salt + password).getBytes(StandardCharsets.UTF_8));
        return salt + finalPassword;
    }

    /**
     * 校验密码
     *
     * @param password      用户输入的明文密码
     * @param finalPassword 数据库中存储的加盐密文
     */
    public static boolean verify(String password, String finalPassword) {
        if (!StringUtils.hasLength(password) || !StringUtils.hasLength(finalPassword)) {
            return false;
        }
        if (finalPassword.length() != FINAL_PASSWORD_LENGTH) {
            return false;
        }
        String salt = finalPassword.substring(0, SALT_LENGTH);
        String securityPassword = DigestUtils.md5DigestAsHex((salt + password).getBytes(StandardCharsets.UTF_8));
        return (salt + securityPassword).equals(finalPassword);
    }
}
