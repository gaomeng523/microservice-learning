package com.meng.blog.blog.mq;

import com.meng.blog.common.constant.MqConstants;
import com.meng.blog.common.pojo.mq.BlogCountMessage;
import com.meng.blog.common.util.JsonUtil;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 博客发博数变更 MQ 生产者
 * <p>
 * 生产者端防消息丢失保障：
 * 1. ConfirmCallback：确认消息是否成功到达交换机（Exchange）
 * 2. ReturnsCallback：当交换机无法将消息路由到任何队列（Queue）时触发告警
 * 3. 调用时机：由业务层通过 {@code TransactionUtil.afterCommit} 在本地事务提交后调用，杜绝“本地回滚但消息已发出”的幽灵消息
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "blog.mq", name = "enabled", havingValue = "true")
public class BlogCountProducer {

    private final RabbitTemplate rabbitTemplate;

    public BlogCountProducer(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    @PostConstruct
    public void initCallbacks() {
        rabbitTemplate.setConfirmCallback((correlationData, ack, cause) -> {
            String msgId = correlationData != null ? correlationData.getId() : "unknown";
            if (ack) {
                log.debug("MQ 消息已到达交换机, messageId: {}", msgId);
            } else {
                log.error("【MQ 告警】消息未到达交换机! messageId: {}, cause: {}", msgId, cause);
            }
        });

        rabbitTemplate.setReturnsCallback(returned -> log.error(
                "【MQ 告警】消息到达交换机但未能路由到队列! exchange: {}, routingKey: {}, replyText: {}, body: {}",
                returned.getExchange(), returned.getRoutingKey(), returned.getReplyText(),
                new String(returned.getMessage().getBody())));
    }

    public void sendCountChange(Integer blogId, Integer userId, int delta) {
        String messageId = UUID.randomUUID().toString();
        BlogCountMessage message = new BlogCountMessage(messageId, blogId, userId, delta);
        String payload = JsonUtil.toJson(message);
        try {
            rabbitTemplate.convertAndSend(
                    MqConstants.BLOG_DIRECT_EXCHANGE,
                    MqConstants.BLOG_COUNT_ROUTING_KEY,
                    payload,
                    new CorrelationData(messageId)
            );
            log.info("已发送发博数变更 MQ 消息, messageId: {}, blogId: {}, userId: {}, delta: {}",
                    messageId, blogId, userId, delta);
        } catch (Exception e) {
            // 本地事务已提交，发消息异常记录明确补偿日志（生产可写入本地消息表定时重发）
            log.error("【MQ 补偿告警】发送发博数变更消息失败, message: {}", payload, e);
        }
    }
}
