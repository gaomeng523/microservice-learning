package com.meng.blog.blog.feign;

import com.meng.blog.common.pojo.response.Result;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * 博客服务对外暴露的远程调用契约
 * <p>
 * 放在 blog-info-api 里：别的服务想调博客服务，只依赖契约包即可，
 * 不需要知道实现、数据表、甚至服务部署在哪台机器。
 */
@FeignClient(name = "blog-info-service")
public interface BlogInfoClient {

    /**
     * 查某篇博客的作者 id
     */
    @GetMapping("/internal/blog/authorId")
    Result<Integer> getAuthorId(@RequestParam("blogId") Integer blogId);
}
