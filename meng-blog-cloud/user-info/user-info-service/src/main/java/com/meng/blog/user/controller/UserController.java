package com.meng.blog.user.controller;

import com.meng.blog.user.pojo.request.UserInfoParam;
import com.meng.blog.user.pojo.request.UserRegisterParam;
import com.meng.blog.user.pojo.response.UserInfoResponse;
import com.meng.blog.user.pojo.response.UserLoginResponse;
import com.meng.blog.user.service.UserService;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户接口
 * <p>
 * 注意：这里不再有登录拦截器，JWT 已由网关统一校验
 */
@Slf4j
@Validated
@RestController
@RequestMapping("/user")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    /**
     * 发送注册邮箱验证码（网关白名单，不校验令牌）
     * POST /user/sendCode?email=test@example.com
     */
    @PostMapping("/sendCode")
    public Boolean sendRegisterCode(
            @NotBlank(message = "邮箱不能为空")
            @Email(message = "邮箱格式不正确")
            @RequestParam(value = "email", required = false) String email) {
        log.info("发送注册验证码, email: {}", email);
        return userService.sendRegisterCode(email);
    }

    /**
     * 注册（网关白名单，不校验令牌）
     * POST /user/register
     */
    @PostMapping("/register")
    public Integer register(@Validated @RequestBody UserRegisterParam user) {
        log.info("用户注册, userName: {}, email: {}", user.getUserName(), user.getEmail());
        return userService.register(user);
    }

    /**
     * 登录（网关白名单，不校验令牌）
     * POST /user/login
     */
    @PostMapping("/login")
    public UserLoginResponse login(@Validated @RequestBody UserInfoParam user) {
        log.info("用户登录, userName: {}", user.getUserName());
        return userService.login(user);
    }

    /**
     * 查询用户信息
     * GET /user/getUserInfo?userId=1
     */
    @GetMapping("/getUserInfo")
    public UserInfoResponse getUserInfo(@NotNull(message = "userId不能为空") Integer userId) {
        return userService.getUserInfo(userId);
    }

    /**
     * 查询博客作者信息
     * GET /user/getAuthorInfo?blogId=1
     * <p>
     * 博客数据在博客服务里，这里必须发远程调用，不能再直接查 blog_info 表
     */
    @GetMapping("/getAuthorInfo")
    public UserInfoResponse getAuthorInfo(@NotNull(message = "blogId不能为空") Integer blogId) {
        return userService.getAuthorInfo(blogId);
    }
}
