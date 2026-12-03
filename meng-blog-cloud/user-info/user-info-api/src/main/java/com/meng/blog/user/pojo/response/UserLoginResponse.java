package com.meng.blog.user.pojo.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 登录返回实体
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class UserLoginResponse {

    private Integer userId;

    /** JWT 令牌，前端存到 localStorage，后续放在请求头 user_token 里 */
    private String token;
}
