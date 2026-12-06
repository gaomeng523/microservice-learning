package com.meng.blog.user.mq;

import com.meng.blog.common.constant.MqConstants;
import com.meng.blog.common.pojo.mq.BlogCountMessage;
import com.meng.blog.common.util.JsonUtil;
import com.meng.blog.common.util.RedisUtil;
import com.meng.blog.user.mapper.UserInfoMapper;
import com.rabbitmq.client.Channel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;

/**
 * 用户发博数异步消费者
 * <p>
 * 完整覆盖消费端三大工程要点：
 * 1. 手动 ACK（manual）：只有数据库真正更新完才 basicAck，进程半途崩溃时消息自动重回队列
 * 2. 幂等消费（Redis 三态标记 PROCESSING / DONE）：应对网络重传导致的重复投递，保证绝不多加/多减
 * 3. 有限重试 + 死信兜底（DLQ）：首次异常重回队列重试 1 次；再次失败则 requeue=false 转入死信队列，防止毒消息死循环打爆数据库
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "blog.mq", name = "enabled", havingValue = "true")
public class BlogCountConsumer {

    private static final String IDEMPOTENT_KEY_PREFIX = "mq:idempotent:blog_count:";
    private static final String STATUS_PROCESSING = "PROCESSING";
    private static final String STATUS_DONE = "DONE";

    private final UserInfoMapper userInfoMapper;
    private final RedisUtil redisUtil;

    public BlogCountConsumer(UserInfoMapper userInfoMapper, RedisUtil redisUtil) {
        this.userInfoMapper = userInfoMapper;
        this.redisUtil = redisUtil;
    }

    @RabbitListener(queues = MqConstants.BLOG_USER_COUNT_QUEUE)
    public void onBlogCountChange(String payload, Message amqpMessage, Channel channel) throws IOException {
        long deliveryTag = amqpMessage.getMessageProperties().getDeliveryTag();
        BlogCountMessage msg = JsonUtil.parseObject(payload, BlogCountMessage.class);

        // 格式非法的“毒消息”：重试也永远不可能成功，直接拒绝进死信队列
        if (msg == null || msg.getMessageId() == null || msg.getUserId() == null || msg.getDelta() == null) {
            log.error("收到格式非法的发博数消息，直接路由至死信队列: {}", payload);
            channel.basicNack(deliveryTag, false, false);
            return;
        }

        String idempotentKey = IDEMPOTENT_KEY_PREFIX + msg.getMessageId();
        String currentStatus = redisUtil.get(idempotentKey, String.class);
        if (STATUS_DONE.equals(currentStatus)) {
            log.info("检测到重复投递的 MQ 消息，幂等跳过, messageId: {}", msg.getMessageId());
            channel.basicAck(deliveryTag, false);
            return;
        }

        // 抢占处理权（防止多实例并发消费同一条消息）
        if (!redisUtil.setIfAbsent(idempotentKey, STATUS_PROCESSING, Duration.ofMinutes(5))) {
            log.warn("消息正在被其他实例处理中，稍后重投, messageId: {}", msg.getMessageId());
            channel.basicNack(deliveryTag, false, true);
            return;
        }

        try {
            userInfoMapper.updateBlogCount(msg.getUserId(), msg.getDelta());
            // 消费成功：标记保留 24 小时防重复，随后手动 ACK
            redisUtil.set(idempotentKey, STATUS_DONE, Duration.ofHours(24));
            channel.basicAck(deliveryTag, false);
            log.info("成功同步用户发博数, messageId: {}, userId: {}, delta: {}",
                    msg.getMessageId(), msg.getUserId(), msg.getDelta());
        } catch (Exception e) {
            // 执行失败必须清掉 PROCESSING 标记，否则重试时会被误拦
            redisUtil.delete(idempotentKey);
            boolean redelivered = Boolean.TRUE.equals(amqpMessage.getMessageProperties().getRedelivered());
            if (!redelivered) {
                log.warn("消费发博数消息首次异常，重回队列重试一次, messageId: {}", msg.getMessageId(), e);
                channel.basicNack(deliveryTag, false, true);
            } else {
                log.error("消费发博数消息重试仍失败，转入死信队列等待补偿, messageId: {}", msg.getMessageId(), e);
                channel.basicNack(deliveryTag, false, false);
            }
        }
    }

    /**
     * 死信队列监听：打印明确告警日志（生产可落表或推送企业微信/钉钉告警）
     */
    @RabbitListener(queues = MqConstants.BLOG_USER_COUNT_DLQ)
    public void onDeadLetter(String payload, Message amqpMessage, Channel channel) throws IOException {
        long deliveryTag = amqpMessage.getMessageProperties().getDeliveryTag();
        log.error("【死信队列告警】发博数同步消息最终失败，请核查补偿! payload: {}", payload);
        channel.basicAck(deliveryTag, false);
    }
}
