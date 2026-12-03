package com.meng.blog.blog.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.meng.blog.blog.pojo.dataobject.BlogInfo;
import org.apache.ibatis.annotations.Mapper;

/**
 * 博客表 Mapper
 */
@Mapper
public interface BlogInfoMapper extends BaseMapper<BlogInfo> {
}
