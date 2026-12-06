package com.meng.blog.common.util;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.TypeReference;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * JSON 序列化工具类（基于 Fastjson2）
 * <p>
 * 之所以选用 Fastjson2 而不是 1.x：项目运行在 JDK 17 + Spring Boot 3 上，
 * Fastjson2 原生兼容 Java 17 模块系统与 {@code LocalDateTime}，且默认关闭了不安全的 AutoType。
 */
@Slf4j
public class JsonUtil {

    private JsonUtil() {
    }

    /**
     * 对象转 JSON 字符串（若本身就是 String 则原样返回）
     */
    public static String toJson(Object obj) {
        if (obj == null) {
            return null;
        }
        if (obj instanceof String text) {
            return text;
        }
        try {
            return JSON.toJSONString(obj);
        } catch (Exception e) {
            log.error("对象转 JSON 失败, class: {}", obj.getClass().getName(), e);
            throw new IllegalStateException("JSON 序列化失败: " + obj.getClass().getName(), e);
        }
    }

    /**
     * JSON 字符串转指定类型的对象，解析失败或空串返回 null
     */
    public static <T> T parseObject(String json, Class<T> clazz) {
        if (json == null || clazz == null) {
            return null;
        }
        if (clazz == String.class) {
            return clazz.cast(json);
        }
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return JSON.parseObject(json, clazz);
        } catch (Exception e) {
            log.warn("JSON 转对象失败, target: {}, json: {}", clazz.getSimpleName(), json, e);
            return null;
        }
    }

    /**
     * JSON 字符串转复杂泛型对象
     * <p>
     * 示例：{@code JsonUtil.parseObject(json, new TypeReference<Result<BlogInfoResponse>>() {})}
     */
    public static <T> T parseObject(String json, TypeReference<T> typeReference) {
        if (!StringUtils.hasText(json) || typeReference == null) {
            return null;
        }
        try {
            return JSON.parseObject(json, typeReference);
        } catch (Exception e) {
            log.warn("JSON 转泛型对象失败, type: {}, json: {}", typeReference.getType(), json, e);
            return null;
        }
    }

    /**
     * JSON 数组字符串转 List 集合，解析失败或空串返回 null（注意："{}"/"[]" 中的 "[]" 会正常返回空集合）
     */
    public static <T> List<T> parseList(String json, Class<T> clazz) {
        if (!StringUtils.hasText(json) || clazz == null) {
            return null;
        }
        try {
            return JSON.parseArray(json, clazz);
        } catch (Exception e) {
            log.warn("JSON 转集合失败, elementType: {}, json: {}", clazz.getSimpleName(), json, e);
            return null;
        }
    }
}
