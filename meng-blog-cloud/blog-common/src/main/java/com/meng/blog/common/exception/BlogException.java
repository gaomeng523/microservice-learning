package com.meng.blog.common.exception;

import com.meng.blog.common.pojo.response.Result;
import com.meng.blog.common.pojo.response.ResultCodeEnum;
import lombok.Getter;

/**
 * 业务异常：抛出后由全局异常处理器统一转成 {"code":-1,"errMsg":"..."}
 */
@Getter
public class BlogException extends RuntimeException {

    private final Result<Void> errorResult = new Result<>();

    public BlogException(String message) {
        super(message);
        this.errorResult.setCode(ResultCodeEnum.FAIL.getCode());
        this.errorResult.setErrMsg(message);
    }
}
