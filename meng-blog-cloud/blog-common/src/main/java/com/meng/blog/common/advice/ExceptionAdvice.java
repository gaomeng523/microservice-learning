package com.meng.blog.common.advice;

import com.meng.blog.common.exception.BlogException;
import com.meng.blog.common.pojo.response.Result;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.HttpStatus;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.stream.Collectors;

/**
 * 全局异常处理：每个 Servlet 服务都会通过 common-web 自动获得这套处理
 */
@Slf4j
@RestControllerAdvice
public class ExceptionAdvice {

    /**
     * 业务异常：HTTP 状态保持 200，业务码返回 -1，前端按 code 判断
     */
    @ExceptionHandler(BlogException.class)
    public Result<Void> handleBlogException(BlogException e) {
        log.warn("业务异常: {}", e.getMessage());
        return e.getErrorResult();
    }

    /**
     * 参数校验失败：返回 400
     */
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    @ExceptionHandler({HandlerMethodValidationException.class, BindException.class,
            ConstraintViolationException.class})
    public Result<Void> handleVerifyException(Exception e) {
        String message = extractMessage(e);
        log.warn("参数校验失败: {}", message);
        return Result.fail(message);
    }

    /**
     * 静态资源或接口路径不存在：返回 404，避免被兜底异常打成 ERROR
     */
    @ResponseStatus(HttpStatus.NOT_FOUND)
    @ExceptionHandler(NoResourceFoundException.class)
    public Result<Void> handleNotFound(NoResourceFoundException e) {
        log.warn("资源不存在: {}", e.getResourcePath());
        return Result.fail("请求的资源不存在");
    }

    /**
     * 兜底异常：详细堆栈只记服务端日志，绝不向前端暴露底层 SQL 或类名细节
     */
    @ExceptionHandler(Exception.class)
    public Result<Void> handleException(Exception e) {
        log.error("发生未预期异常", e);
        return Result.fail("服务器内部错误，请稍后重试");
    }

    private String extractMessage(Exception e) {
        if (e instanceof HandlerMethodValidationException ex) {
            String message = ex.getAllErrors().stream()
                    .map(MessageSourceResolvable::getDefaultMessage)
                    .collect(Collectors.joining("; "));
            return message.isEmpty() ? "参数校验失败" : message;
        }
        if (e instanceof BindException ex) {
            String message = ex.getBindingResult().getFieldErrors().stream()
                    .map(FieldError::getDefaultMessage)
                    .collect(Collectors.joining("; "));
            return message.isEmpty() ? "参数校验失败" : message;
        }
        if (e instanceof ConstraintViolationException ex) {
            return ex.getConstraintViolations().stream()
                    .map(v -> v.getMessage())
                    .collect(Collectors.joining("; "));
        }
        return "参数校验失败";
    }
}
