package com.meng.blog.blog.service;

import com.meng.blog.blog.pojo.request.AddBlogInfoParam;
import com.meng.blog.blog.pojo.request.UpBlogParam;
import com.meng.blog.blog.pojo.response.BlogInfoResponse;

import java.util.List;

/**
 * 博客业务接口
 */
public interface BlogService {

    List<BlogInfoResponse> getList();

    BlogInfoResponse getBlogDetail(Integer blogId);

    Boolean addBlog(AddBlogInfoParam param, Integer loginUserId);

    Boolean update(UpBlogParam param, Integer loginUserId);

    Boolean delete(Integer blogId, Integer loginUserId);

    /**
     * 内部接口：查询博客作者 id
     */
    Integer getAuthorId(Integer blogId);
}
