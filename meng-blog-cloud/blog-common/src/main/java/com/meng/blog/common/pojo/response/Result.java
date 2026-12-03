package com.meng.blog.common.pojo.response;

import lombok.Data;

/**
 * 统一返回结果
 *
 * @param <T> 业务数据类型
 */
@Data
public class Result<T> {

    /** 业务状态码：200 成功，-1 失败 */
    private int code;

    /** 失败时的错误信息 */
    private String errMsg;

    /** 业务数据 */
    private T data;

    public static <T> Result<T> success(T data) {
        Result<T> result = new Result<>();
        result.setCode(ResultCodeEnum.SUCCESS.getCode());
        result.setData(data);
        return result;
    }

    public static <T> Result<T> fail(String errMsg) {
        Result<T> result = new Result<>();
        result.setCode(ResultCodeEnum.FAIL.getCode());
        result.setErrMsg(errMsg);
        return result;
    }
}
