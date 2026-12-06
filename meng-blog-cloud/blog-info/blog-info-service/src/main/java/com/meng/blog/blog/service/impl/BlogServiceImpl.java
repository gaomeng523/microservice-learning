package com.meng.blog.blog.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.meng.blog.blog.mapper.BlogInfoMapper;
import com.meng.blog.blog.mq.BlogCountProducer;
import com.meng.blog.blog.pojo.dataobject.BlogInfo;
import com.meng.blog.blog.pojo.request.AddBlogInfoParam;
import com.meng.blog.blog.pojo.request.UpBlogParam;
import com.meng.blog.blog.pojo.response.BlogInfoResponse;
import com.meng.blog.blog.service.BlogService;
import com.meng.blog.common.exception.BlogException;
import com.meng.blog.common.util.RedisUtil;
import com.meng.blog.common.util.TransactionUtil;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * 博客业务实现
 * <p>
 * 详情接口完整覆盖缓存三大问题：
 * 1. 防穿透：不存在的 id 缓存短 TTL 空对象（2 分钟）
 * 2. 防雪崩：正常 30 分钟 TTL 叠加 0~300 秒随机抖动
 * 3. 防击穿：缓存未命中时通过 Redisson {@link RLock}（WatchDog 自动续期）+ Double-Check 保证单线程回源重建
 */
@Slf4j
@Service
public class BlogServiceImpl implements BlogService {

    /** 详情缓存 key 前缀 */
    private static final String DETAIL_KEY_PREFIX = "blog:detail:";

    /** 详情缓存重建分布式锁前缀 */
    private static final String DETAIL_LOCK_PREFIX = "lock:blog:detail:";

    /** 抢锁最大等待时长（秒）：不传 leaseTime 以启用 Redisson WatchDog 看门狗自动续期 */
    private static final long LOCK_WAIT_SECONDS = 5L;

    /** 正常数据的缓存时长 */
    private static final Duration DETAIL_TTL = Duration.ofMinutes(30);

    /** 空值的缓存时长要短，避免数据被补录后长时间读不到 */
    private static final Duration EMPTY_TTL = Duration.ofMinutes(2);

    private final BlogInfoMapper blogInfoMapper;
    /** 当 blog.cache.enabled=false 时，RedisUtil / RedissonClient 不会注册，此处为 null，自动降级为直查数据库 */
    private final RedisUtil redisUtil;
    private final RedissonClient redissonClient;
    /** 当 blog.mq.enabled=false 时为 null，不启用 MQ 异步通知 */
    private final BlogCountProducer blogCountProducer;

    public BlogServiceImpl(BlogInfoMapper blogInfoMapper,
                           ObjectProvider<RedisUtil> redisUtilProvider,
                           ObjectProvider<RedissonClient> redissonClientProvider,
                           ObjectProvider<BlogCountProducer> blogCountProducerProvider) {
        this.blogInfoMapper = blogInfoMapper;
        this.redisUtil = redisUtilProvider.getIfAvailable();
        this.redissonClient = redissonClientProvider.getIfAvailable();
        this.blogCountProducer = blogCountProducerProvider.getIfAvailable();
        if (this.redisUtil == null) {
            log.info("博客详情缓存未启用（RedisUtil 未注册），已降级为直连数据库查询");
        }
    }

    @Override
    public List<BlogInfoResponse> getList() {
        List<BlogInfo> blogInfos = blogInfoMapper.selectList(new LambdaQueryWrapper<BlogInfo>()
                .eq(BlogInfo::getDeleteFlag, 0)
                .orderByDesc(BlogInfo::getId));

        return blogInfos.stream()
                .map(this::toResponse)
                .toList();
    }

    @Override
    public BlogInfoResponse getBlogDetail(Integer blogId) {
        if (redisUtil == null) {
            return toResponse(getExistBlog(blogId));
        }

        String key = DETAIL_KEY_PREFIX + blogId;

        // 1. 一重检查（无锁快路径）：99.9% 的常规请求直接命中缓存返回，完全不碰锁
        BlogInfoResponse cached = redisUtil.get(key, BlogInfoResponse.class);
        if (cached != null) {
            return unwrapCachedDetail(cached, blogId, false);
        }

        // 若未装配 RedissonClient，退化为普通回源
        if (redissonClient == null) {
            return loadDetailAndCache(blogId, key);
        }

        // 2. 缓存未命中：加热点 key 互斥锁防击穿
        RLock lock = redissonClient.getLock(DETAIL_LOCK_PREFIX + blogId);
        boolean locked = false;
        try {
            // 只传 waitTime、不传 leaseTime，Redisson 才会启动 WatchDog（默认 30s 租期，每 10s 自动续期）
            locked = lock.tryLock(LOCK_WAIT_SECONDS, TimeUnit.SECONDS);
            if (!locked) {
                throw new BlogException("当前访问人数过多，请稍后重试");
            }

            // 3. 二重检查（Double-Check）：排队等锁期间，前一个线程大概率已经把缓存填好了
            BlogInfoResponse doubleChecked = redisUtil.get(key, BlogInfoResponse.class);
            if (doubleChecked != null) {
                return unwrapCachedDetail(doubleChecked, blogId, true);
            }

            // 4. 真正只有第 1 个抢到锁的线程会走到这里查询 MySQL 并回填 Redis
            return loadDetailAndCache(blogId, key);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BlogException("系统繁忙，请稍后重试");
        } finally {
            // 仅在当前线程成功持锁时才解锁，防止超时未拿到锁却误调 unlock 抛异常
            if (locked && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean addBlog(AddBlogInfoParam param, Integer loginUserId) {
        checkLogin(loginUserId);

        BlogInfo blogInfo = new BlogInfo();
        BeanUtils.copyProperties(param, blogInfo);
        // 作者以网关传下来的用户为准，避免客户端伪造 userId
        blogInfo.setUserId(loginUserId);
        blogInfo.setDeleteFlag(0);
        boolean inserted = blogInfoMapper.insert(blogInfo) == 1;
        if (inserted) {
            // 事务真正 commit 后再发 MQ 累加用户发博数，防止事务回滚却发出“幽灵消息”
            Integer blogId = blogInfo.getId();
            TransactionUtil.afterCommit(() -> notifyBlogCountChange(blogId, loginUserId, 1));
        }
        return inserted;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean update(UpBlogParam param, Integer loginUserId) {
        checkLogin(loginUserId);
        checkAuthor(param.getId(), loginUserId);

        BlogInfo blogInfo = new BlogInfo();
        blogInfo.setId(param.getId());
        blogInfo.setTitle(param.getTitle());
        blogInfo.setContent(param.getContent());
        boolean updated = blogInfoMapper.updateById(blogInfo) >= 1;
        if (updated) {
            // 事务真正 commit 后再删缓存（带重试），避免未提交期间被并发读回填旧数据
            TransactionUtil.afterCommit(() -> evictDetailCacheWithRetry(param.getId()));
        }
        return updated;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean delete(Integer blogId, Integer loginUserId) {
        checkLogin(loginUserId);
        checkAuthor(blogId, loginUserId);

        // 逻辑删除
        BlogInfo blogInfo = new BlogInfo();
        blogInfo.setId(blogId);
        blogInfo.setDeleteFlag(1);
        boolean deleted = blogInfoMapper.updateById(blogInfo) >= 1;
        if (deleted) {
            TransactionUtil.afterCommit(() -> {
                evictDetailCacheWithRetry(blogId);
                notifyBlogCountChange(blogId, loginUserId, -1);
            });
        }
        return deleted;
    }

    @Override
    public Integer getAuthorId(Integer blogId) {
        return getExistBlog(blogId).getUserId();
    }

    /**
     * 网关没传 X-User-Id，说明请求不是从网关进来的
     */
    private void checkLogin(Integer loginUserId) {
        if (loginUserId == null) {
            throw new BlogException("未登录");
        }
    }

    /**
     * 校验博客存在且当前登录用户是作者
     */
    private void checkAuthor(Integer blogId, Integer loginUserId) {
        BlogInfo blogInfo = getExistBlog(blogId);
        if (!blogInfo.getUserId().equals(loginUserId)) {
            log.warn("用户 {} 试图操作他人博客 {}", loginUserId, blogId);
            throw new BlogException("无权操作该博客");
        }
    }

    private BlogInfo getExistBlog(Integer blogId) {
        BlogInfo blogInfo = selectExistBlog(blogId);
        if (blogInfo == null) {
            throw new BlogException("博客不存在");
        }
        return blogInfo;
    }

    /**
     * 查未删除的博客，查不到返回 null（区别于 getExistBlog 的直接抛异常）
     */
    private BlogInfo selectExistBlog(Integer blogId) {
        return blogInfoMapper.selectOne(new LambdaQueryWrapper<BlogInfo>()
                .eq(BlogInfo::getDeleteFlag, 0)
                .eq(BlogInfo::getId, blogId));
    }

    private BlogInfoResponse unwrapCachedDetail(BlogInfoResponse cached, Integer blogId, boolean fromDoubleCheck) {
        // 空对象标记：之前查过、确认库里不存在，直接抛异常不再打库
        if (cached.getId() == null) {
            throw new BlogException("博客不存在");
        }
        if (fromDoubleCheck) {
            log.info("博客详情 Double-Check 命中缓存（避免重复回源）, blogId: {}", blogId);
        } else {
            log.info("博客详情命中缓存, blogId: {}", blogId);
        }
        return cached;
    }

    private BlogInfoResponse loadDetailAndCache(Integer blogId, String key) {
        log.info("缓存未命中，回源查询数据库重建缓存, blogId: {}", blogId);
        BlogInfo blogInfo = selectExistBlog(blogId);
        if (blogInfo == null) {
            // 防穿透：不存在的 id 也缓存一个短 TTL 的空标记
            redisUtil.set(key, new BlogInfoResponse(), EMPTY_TTL);
            throw new BlogException("博客不存在");
        }

        BlogInfoResponse response = toResponse(blogInfo);
        // 防雪崩：过期时间加随机抖动，避免同一批 key 同时失效
        Duration ttl = DETAIL_TTL.plusSeconds(ThreadLocalRandom.current().nextLong(0, 300));
        redisUtil.set(key, response, ttl);
        return response;
    }

    /**
     * 删缓存带一次立即重试：应对偶发网络抖动，且不让缓存异常污染已提交的业务响应
     */
    private void evictDetailCacheWithRetry(Integer blogId) {
        if (redisUtil == null) {
            return;
        }
        String key = DETAIL_KEY_PREFIX + blogId;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                redisUtil.delete(key);
                return;
            } catch (Exception e) {
                log.warn("删除博客详情缓存失败（第 {} 次尝试）, key: {}", attempt, key, e);
            }
        }
        log.error("【缓存一致性告警】重试后仍未能删除缓存，将由 TTL 兜底过期, key: {}", key);
    }

    private void notifyBlogCountChange(Integer blogId, Integer userId, int delta) {
        if (blogCountProducer != null) {
            blogCountProducer.sendCountChange(blogId, userId, delta);
        }
    }

    private BlogInfoResponse toResponse(BlogInfo blogInfo) {
        BlogInfoResponse response = new BlogInfoResponse();
        BeanUtils.copyProperties(blogInfo, response);
        return response;
    }
}
