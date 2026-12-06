package com.meng.blog.user.pojo.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户表实体（库：meng_blog_user）
 */
@Data
@TableName("user_info")
public class UserInfo {

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    private String userName;

    /** 盐值 + MD5(盐值+明文)，长度 64 */
    private String password;

    private String githubUrl;

    private String email;

    /** 发博总数（由博客服务通过 RabbitMQ 异步维护最终一致性） */
    private Integer blogCount;

    /** 逻辑删除标记：0 未删除，1 已删除 */
    private Byte deleteFlag;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
