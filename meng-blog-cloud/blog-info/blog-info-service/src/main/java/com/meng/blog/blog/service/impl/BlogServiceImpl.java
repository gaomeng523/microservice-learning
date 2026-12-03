package com.meng.blog.blog.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.meng.blog.blog.mapper.BlogInfoMapper;
import com.meng.blog.blog.pojo.dataobject.BlogInfo;
import com.meng.blog.blog.pojo.request.AddBlogInfoParam;
import com.meng.blog.blog.pojo.request.UpBlogParam;
import com.meng.blog.blog.pojo.response.BlogInfoResponse;
import com.meng.blog.blog.service.BlogService;
import com.meng.blog.common.exception.BlogException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 博客业务实现
 */
@Slf4j
@Service
public class BlogServiceImpl implements BlogService {

    private final BlogInfoMapper blogInfoMapper;

    public BlogServiceImpl(BlogInfoMapper blogInfoMapper) {
        this.blogInfoMapper = blogInfoMapper;
    }

    @Override
    public List<BlogInfoResponse> getList() {
        List<BlogInfo> blogInfos = blogInfoMapper.selectList(new LambdaQueryWrapper<BlogInfo>()
                .eq(BlogInfo::getDeleteFlag, 0)
                .orderByDesc(BlogInfo::getId));

        return blogInfos.stream()
                .map(this::toResponse)
                .toList();
    }

    @Override
    public BlogInfoResponse getBlogDetail(Integer blogId) {
        return toResponse(getExistBlog(blogId));
    }

    @Override
    public Boolean addBlog(AddBlogInfoParam param, Integer loginUserId) {
        checkLogin(loginUserId);

        BlogInfo blogInfo = new BlogInfo();
        BeanUtils.copyProperties(param, blogInfo);
        // 作者以网关传下来的用户为准，避免客户端伪造 userId
        blogInfo.setUserId(loginUserId);
        blogInfo.setDeleteFlag(0);
        return blogInfoMapper.insert(blogInfo) == 1;
    }

    @Override
    public Boolean update(UpBlogParam param, Integer loginUserId) {
        checkLogin(loginUserId);
        checkAuthor(param.getId(), loginUserId);

        BlogInfo blogInfo = new BlogInfo();
        blogInfo.setId(param.getId());
        blogInfo.setTitle(param.getTitle());
        blogInfo.setContent(param.getContent());
        return blogInfoMapper.updateById(blogInfo) >= 1;
    }

    @Override
    public Boolean delete(Integer blogId, Integer loginUserId) {
        checkLogin(loginUserId);
        checkAuthor(blogId, loginUserId);

        // 逻辑删除
        BlogInfo blogInfo = new BlogInfo();
        blogInfo.setId(blogId);
        blogInfo.setDeleteFlag(1);
        return blogInfoMapper.updateById(blogInfo) >= 1;
    }

    @Override
    public Integer getAuthorId(Integer blogId) {
        return getExistBlog(blogId).getUserId();
    }

    /**
     * 网关没传 X-User-Id，说明请求不是从网关进来的
     */
    private void checkLogin(Integer loginUserId) {
        if (loginUserId == null) {
            throw new BlogException("未登录");
        }
    }

    /**
     * 校验博客存在且当前登录用户是作者
     */
    private void checkAuthor(Integer blogId, Integer loginUserId) {
        BlogInfo blogInfo = getExistBlog(blogId);
        if (!blogInfo.getUserId().equals(loginUserId)) {
            log.warn("用户 {} 试图操作他人博客 {}", loginUserId, blogId);
            throw new BlogException("无权操作该博客");
        }
    }

    private BlogInfo getExistBlog(Integer blogId) {
        BlogInfo blogInfo = blogInfoMapper.selectOne(new LambdaQueryWrapper<BlogInfo>()
                .eq(BlogInfo::getDeleteFlag, 0)
                .eq(BlogInfo::getId, blogId));
        if (blogInfo == null) {
            throw new BlogException("博客不存在");
        }
        return blogInfo;
    }

    private BlogInfoResponse toResponse(BlogInfo blogInfo) {
        BlogInfoResponse response = new BlogInfoResponse();
        BeanUtils.copyProperties(blogInfo, response);
        return response;
    }
}
