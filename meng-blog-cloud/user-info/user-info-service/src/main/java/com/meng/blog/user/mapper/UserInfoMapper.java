package com.meng.blog.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.meng.blog.user.pojo.dataobject.UserInfo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 用户表 Mapper
 */
@Mapper
public interface UserInfoMapper extends BaseMapper<UserInfo> {

    /**
     * 数据库级原子增减发博数量（避免先查再改的并发丢失更新，GREATEST 防止减成负数）
     */
    @Update("UPDATE user_info SET blog_count = GREATEST(0, IFNULL(blog_count, 0) + #{delta}) " +
            "WHERE id = #{userId} AND delete_flag = 0")
    int updateBlogCount(@Param("userId") Integer userId, @Param("delta") int delta);
}
