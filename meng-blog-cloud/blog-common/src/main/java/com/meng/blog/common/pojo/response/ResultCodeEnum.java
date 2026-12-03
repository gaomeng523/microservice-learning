package com.meng.blog.common.pojo.response;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 业务状态码
 */
@Getter
@AllArgsConstructor
public enum ResultCodeEnum {

    /** 业务处理成功 */
    SUCCESS(200),

    /** 业务处理失败 */
    FAIL(-1);

    private final int code;
}
