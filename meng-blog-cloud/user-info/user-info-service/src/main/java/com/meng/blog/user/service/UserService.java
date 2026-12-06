package com.meng.blog.user.service;

import com.meng.blog.user.pojo.request.UserInfoParam;
import com.meng.blog.user.pojo.request.UserRegisterParam;
import com.meng.blog.user.pojo.response.UserInfoResponse;
import com.meng.blog.user.pojo.response.UserLoginResponse;

/**
 * 用户业务接口
 */
public interface UserService {

    /**
     * 发送注册邮箱验证码（60秒防刷冷却，验证码5分钟有效）
     */
    Boolean sendRegisterCode(String email);

    /**
     * 注册：校验验证码、用户名与邮箱唯一性，密码加盐加密后落库，返回新用户 id
     */
    Integer register(UserRegisterParam user);

    /**
     * 登录：校验密码并签发 JWT
     */
    UserLoginResponse login(UserInfoParam user);

    /**
     * 按 id 查询用户信息
     */
    UserInfoResponse getUserInfo(Integer userId);

    /**
     * 查询某篇博客的作者信息（写操作在博客服务）
     */
    UserInfoResponse getAuthorInfo(Integer blogId);
}
