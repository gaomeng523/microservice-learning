package com.meng.blog.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.meng.blog.user.pojo.dataobject.UserInfo;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户表 Mapper
 */
@Mapper
public interface UserInfoMapper extends BaseMapper<UserInfo> {
}
