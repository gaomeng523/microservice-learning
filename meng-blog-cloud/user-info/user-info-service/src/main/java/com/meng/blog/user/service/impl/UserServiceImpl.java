package com.meng.blog.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.meng.blog.blog.feign.BlogInfoClient;
import com.meng.blog.common.constant.AuthConstants;
import com.meng.blog.common.exception.BlogException;
import com.meng.blog.common.pojo.response.Result;
import com.meng.blog.common.pojo.response.ResultCodeEnum;
import com.meng.blog.common.util.JWTUtils;
import com.meng.blog.common.util.RedisUtil;
import com.meng.blog.common.util.SecurityUtil;
import com.meng.blog.common.util.TransactionUtil;
import com.meng.blog.user.mapper.UserInfoMapper;
import com.meng.blog.user.pojo.dataobject.UserInfo;
import com.meng.blog.user.pojo.request.UserInfoParam;
import com.meng.blog.user.pojo.request.UserRegisterParam;
import com.meng.blog.user.pojo.response.UserInfoResponse;
import com.meng.blog.user.pojo.response.UserLoginResponse;
import com.meng.blog.user.service.UserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 用户业务实现
 */
@Slf4j
@Service
public class UserServiceImpl implements UserService {

    /** 注册邮箱验证码 Redis key 前缀 */
    private static final String REGISTER_CODE_PREFIX = "user:register:code:";

    /** 注册验证码发送冷却锁 Redis key 前缀 */
    private static final String REGISTER_LIMIT_PREFIX = "user:register:limit:";

    /** 验证码有效期：5 分钟 */
    private static final Duration REGISTER_CODE_TTL = Duration.ofMinutes(5);

    /** 同一邮箱发送冷却时间：60 秒 */
    private static final Duration REGISTER_LIMIT_TTL = Duration.ofSeconds(60);

    private final UserInfoMapper userInfoMapper;
    private final JWTUtils jwtUtils;
    private final BlogInfoClient blogInfoClient;
    private final RedisUtil redisUtil;

    public UserServiceImpl(UserInfoMapper userInfoMapper,
                           JWTUtils jwtUtils,
                           BlogInfoClient blogInfoClient,
                           RedisUtil redisUtil) {
        this.userInfoMapper = userInfoMapper;
        this.jwtUtils = jwtUtils;
        this.blogInfoClient = blogInfoClient;
        this.redisUtil = redisUtil;
    }

    @Override
    public Boolean sendRegisterCode(String email) {
        String normalizedEmail = email.trim().toLowerCase();
        if (selectUserInfoByEmail(normalizedEmail) != null) {
            throw new BlogException("该邮箱已被注册");
        }

        // 用 SETNX 做 60 秒冷却防刷：key 未过期前拒绝重复发送
        String limitKey = REGISTER_LIMIT_PREFIX + normalizedEmail;
        if (!redisUtil.setIfAbsent(limitKey, "1", REGISTER_LIMIT_TTL)) {
            throw new BlogException("验证码发送过于频繁，请60秒后再试");
        }

        String code = String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));
        redisUtil.set(REGISTER_CODE_PREFIX + normalizedEmail, code, REGISTER_CODE_TTL);

        // 本地学习环境直接打印验证码；上生产时在此处调用 JavaMailSender 发送真实邮件即可
        log.info("【注册验证码】邮箱: {}, 验证码: {}（5分钟内有效）", normalizedEmail, code);
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Integer register(UserRegisterParam user) {
        String userName = user.getUserName().trim();
        String email = user.getEmail().trim().toLowerCase();

        // 1. 先走 Redis 核对邮箱验证码（内存操作开销最小，挡在查库之前）
        String codeKey = REGISTER_CODE_PREFIX + email;
        String cachedCode = redisUtil.get(codeKey, String.class);
        if (cachedCode == null) {
            throw new BlogException("验证码已过期或未发送");
        }
        if (!cachedCode.equals(user.getCode())) {
            throw new BlogException("验证码不正确");
        }

        // 2. 用户名与邮箱唯一性前置检查
        if (selectUserInfoByName(userName) != null) {
            throw new BlogException("用户名已存在");
        }
        if (selectUserInfoByEmail(email) != null) {
            throw new BlogException("该邮箱已被注册");
        }

        // 3. 密码加盐加密落库，捕获唯一索引冲突兜底并发重名或逻辑删除同名记录
        UserInfo userInfo = new UserInfo();
        userInfo.setUserName(userName);
        userInfo.setPassword(SecurityUtil.encrypt(user.getPassword()));
        userInfo.setEmail(email);
        userInfo.setBlogCount(0);
        userInfo.setDeleteFlag((byte) 0);
        try {
            userInfoMapper.insert(userInfo);
        } catch (DuplicateKeyException e) {
            log.warn("注册唯一索引冲突, userName: {}, email: {}", userName, email);
            throw new BlogException("用户名或邮箱已被占用");
        }

        // 4. 严格等数据库事务 commit 成功后再清理验证码，且捕获 Redis 异常避免因清理失败误报注册失败
        TransactionUtil.afterCommit(() -> {
            try {
                redisUtil.delete(codeKey);
                redisUtil.delete(REGISTER_LIMIT_PREFIX + email);
            } catch (Exception e) {
                log.warn("注册成功后清理验证码缓存失败（等待5分钟TTL自然过期即可）, email: {}", email, e);
            }
        });

        log.info("用户注册成功, userName: {}, email: {}, userId: {}", userName, email, userInfo.getId());
        return userInfo.getId();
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

    private UserInfo selectUserInfoByEmail(String email) {
        return userInfoMapper.selectOne(new LambdaQueryWrapper<UserInfo>()
                .eq(UserInfo::getEmail, email)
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
