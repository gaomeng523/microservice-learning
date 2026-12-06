package com.meng.blog.user.pojo.response;

import lombok.Data;

/**
 * 用户信息返回实体（不含密码）
 */
@Data
public class UserInfoResponse {

    private Integer id;

    private String userName;

    private String githubUrl;

    private String email;

    /** 用户累计有效博客数量 */
    private Integer blogCount;
}
