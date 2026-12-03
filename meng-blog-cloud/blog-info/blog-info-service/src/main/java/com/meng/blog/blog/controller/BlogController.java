package com.meng.blog.blog.controller;

import com.meng.blog.blog.pojo.request.AddBlogInfoParam;
import com.meng.blog.blog.pojo.request.UpBlogParam;
import com.meng.blog.blog.pojo.response.BlogInfoResponse;
import com.meng.blog.blog.service.BlogService;
import com.meng.blog.common.constant.AuthConstants;
import com.meng.blog.common.pojo.response.Result;
import jakarta.validation.constraints.NotNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 博客接口
 * <p>
 * 登录用户 id 不再从拦截器取，而是网关校验 JWT 后通过 X-User-Id 请求头传下来
 */
@Slf4j
@Validated
@RestController
@RequestMapping("/blog")
public class BlogController {

    private final BlogService blogService;

    public BlogController(BlogService blogService) {
        this.blogService = blogService;
    }

    /**
     * 博客列表
     * GET /blog/getList
     */
    @GetMapping("/getList")
    public List<BlogInfoResponse> getList() {
        return blogService.getList();
    }

    /**
     * 博客详情
     * GET /blog/getBlogDetail?blogId=1
     */
    @GetMapping("/getBlogDetail")
    public BlogInfoResponse getBlogDetail(@NotNull(message = "blogId不能为空") Integer blogId) {
        log.info("getBlogDetail, blogId: {}", blogId);
        return blogService.getBlogDetail(blogId);
    }

    /**
     * 发布博客
     * POST /blog/add
     */
    @PostMapping("/add")
    public Result<Boolean> addBlog(@Validated @RequestBody AddBlogInfoParam param,
                                   @RequestHeader(value = AuthConstants.USER_ID_HEADER, required = false) Integer loginUserId) {
        log.info("addBlog, loginUserId: {}, param: {}", loginUserId, param);
        return Result.success(blogService.addBlog(param, loginUserId));
    }

    /**
     * 修改博客
     * POST /blog/update
     */
    @PostMapping("/update")
    public Boolean updateBlog(@Validated @RequestBody UpBlogParam param,
                              @RequestHeader(value = AuthConstants.USER_ID_HEADER, required = false) Integer loginUserId) {
        log.info("updateBlog, loginUserId: {}, param: {}", loginUserId, param);
        return blogService.update(param, loginUserId);
    }

    /**
     * 删除博客（逻辑删除）
     * POST /blog/delete?blogId=1
     */
    @PostMapping("/delete")
    public Boolean deleteBlog(@NotNull(message = "blogId不能为空") Integer blogId,
                              @RequestHeader(value = AuthConstants.USER_ID_HEADER, required = false) Integer loginUserId) {
        log.info("deleteBlog, loginUserId: {}, blogId: {}", loginUserId, blogId);
        return blogService.delete(blogId, loginUserId);
    }
}
