package com.meng.blog.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.meng.blog.blog.feign.BlogInfoClient;
import com.meng.blog.common.constant.AuthConstants;
import com.meng.blog.common.exception.BlogException;
import com.meng.blog.common.pojo.response.Result;
import com.meng.blog.common.pojo.response.ResultCodeEnum;
import com.meng.blog.common.util.JWTUtils;
import com.meng.blog.common.util.SecurityUtil;
import com.meng.blog.user.mapper.UserInfoMapper;
import com.meng.blog.user.pojo.dataobject.UserInfo;
import com.meng.blog.user.pojo.request.UserInfoParam;
import com.meng.blog.user.pojo.request.UserRegisterParam;
import com.meng.blog.user.pojo.response.UserInfoResponse;
import com.meng.blog.user.pojo.response.UserLoginResponse;
import com.meng.blog.user.service.UserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/**
 * 用户业务实现
 */
@Slf4j
@Service
public class UserServiceImpl implements UserService {

    private final UserInfoMapper userInfoMapper;
    private final JWTUtils jwtUtils;
    private final BlogInfoClient blogInfoClient;

    public UserServiceImpl(UserInfoMapper userInfoMapper, JWTUtils jwtUtils, BlogInfoClient blogInfoClient) {
        this.userInfoMapper = userInfoMapper;
        this.jwtUtils = jwtUtils;
        this.blogInfoClient = blogInfoClient;
    }

    @Override
    public void register(UserRegisterParam user) {
        if (selectUserInfoByName(user.getUserName()) != null) {
            throw new BlogException("用户名已存在");
        }

        UserInfo userInfo = new UserInfo();
        userInfo.setUserName(user.getUserName());
        // 明文不落库，存「盐值 + MD5(盐值+明文)」
        userInfo.setPassword(SecurityUtil.encrypt(user.getPassword()));
        userInfo.setEmail(user.getEmail());
        userInfo.setDeleteFlag((byte) 0);
        userInfoMapper.insert(userInfo);

        log.info("用户注册成功, userName: {}, email: {}, userId: {}", user.getUserName(), user.getEmail(), userInfo.getId());
    }

    @Override
    public UserLoginResponse login(UserInfoParam user) {
        UserInfo userInfo = selectUserInfoByName(user.getUserName());
        if (userInfo == null) {
            throw new BlogException("用户不存在");
        }
        if (!SecurityUtil.verify(user.getPassword(), userInfo.getPassword())) {
            throw new BlogException("用户密码不正确");
        }

        Map<String, Object> claims = new HashMap<>();
        claims.put(AuthConstants.CLAIM_USER_ID, userInfo.getId());
        claims.put(AuthConstants.CLAIM_USER_NAME, userInfo.getUserName());
        String token = jwtUtils.genJwt(claims);

        log.info("用户登录成功, userId: {}, userName: {}", userInfo.getId(), userInfo.getUserName());
        return new UserLoginResponse(userInfo.getId(), token);
    }

    @Override
    public UserInfoResponse getUserInfo(Integer userId) {
        UserInfo userInfo = selectUserInfoById(userId);
        if (userInfo == null) {
            throw new BlogException("用户不存在");
        }
        return toResponse(userInfo);
    }

    @Override
    public UserInfoResponse getAuthorInfo(Integer blogId) {
        // 博客数据属于博客服务，这里通过 Feign 按服务名调用，不再直接查 blog_info
        Result<Integer> authorIdResult = blogInfoClient.getAuthorId(blogId);
        if (authorIdResult == null || authorIdResult.getCode() != ResultCodeEnum.SUCCESS.getCode()
                || authorIdResult.getData() == null) {
            String errMsg = authorIdResult == null ? null : authorIdResult.getErrMsg();
            throw new BlogException(errMsg == null ? "博客不存在" : errMsg);
        }

        UserInfo author = selectUserInfoById(authorIdResult.getData());
        if (author == null) {
            throw new BlogException("作者不存在");
        }
        return toResponse(author);
    }

    private UserInfo selectUserInfoByName(String userName) {
        return userInfoMapper.selectOne(new LambdaQueryWrapper<UserInfo>()
                .eq(UserInfo::getUserName, userName)
                .eq(UserInfo::getDeleteFlag, 0));
    }

    private UserInfo selectUserInfoById(Integer userId) {
        return userInfoMapper.selectOne(new LambdaQueryWrapper<UserInfo>()
                .eq(UserInfo::getId, userId)
                .eq(UserInfo::getDeleteFlag, 0));
    }

    private UserInfoResponse toResponse(UserInfo userInfo) {
        UserInfoResponse response = new UserInfoResponse();
        BeanUtils.copyProperties(userInfo, response);
        return response;
    }
}
