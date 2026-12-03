package com.meng.blog.blog.controller;

import com.meng.blog.blog.service.BlogService;
import com.meng.blog.common.pojo.response.Result;
import jakarta.validation.constraints.NotNull;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 内部接口：只给其他服务通过 Feign 调用，网关不会路由 /internal/**，
 * 所以外部访问不到，也就不需要校验令牌。
 */
@Validated
@RestController
@RequestMapping("/internal/blog")
public class InternalBlogController {

    private final BlogService blogService;

    public InternalBlogController(BlogService blogService) {
        this.blogService = blogService;
    }

    /**
     * 查某篇博客的作者 id，供用户服务组装「作者信息」
     */
    @GetMapping("/authorId")
    public Result<Integer> getAuthorId(@NotNull(message = "blogId不能为空") Integer blogId) {
        return Result.success(blogService.getAuthorId(blogId));
    }
}
