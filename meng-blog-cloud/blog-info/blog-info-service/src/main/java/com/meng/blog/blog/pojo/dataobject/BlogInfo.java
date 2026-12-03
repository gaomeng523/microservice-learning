package com.meng.blog.blog.pojo.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 博客表实体（库：meng_blog_blog）
 */
@Data
@TableName("blog_info")
public class BlogInfo {

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    private String title;

    private String content;

    /** 作者 id，只存 id，用户信息在用户服务里 */
    private Integer userId;

    /** 逻辑删除标记：0 未删除，1 已删除 */
    private Integer deleteFlag;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
