package com.meng.blog.user.config;

import com.meng.blog.common.constant.MqConstants;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 队列、交换机与死信队列（DLX/DLQ）声明
 * <p>
 * 全部开启持久化（durable = true），保证 RabbitMQ 重启后元数据与持久化消息不丢失。
 */
@Configuration
@ConditionalOnProperty(prefix = "blog.mq", name = "enabled", havingValue = "true")
public class RabbitMqConfig {

    @Bean
    public DirectExchange blogDirectExchange() {
        return new DirectExchange(MqConstants.BLOG_DIRECT_EXCHANGE, true, false);
    }

    /**
     * 业务队列绑定死信交换机：当消费者 basicNack(..., requeue = false) 拒绝消息时，
     * 消息不会静默丢弃，而是自动路由进死信队列等待排查或补偿。
     */
    @Bean
    public Queue blogUserCountQueue() {
        return QueueBuilder.durable(MqConstants.BLOG_USER_COUNT_QUEUE)
                .deadLetterExchange(MqConstants.BLOG_DLX_EXCHANGE)
                .deadLetterRoutingKey(MqConstants.BLOG_COUNT_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Binding blogUserCountBinding(Queue blogUserCountQueue, DirectExchange blogDirectExchange) {
        return BindingBuilder.bind(blogUserCountQueue)
                .to(blogDirectExchange)
                .with(MqConstants.BLOG_COUNT_ROUTING_KEY);
    }

    @Bean
    public DirectExchange blogDlxExchange() {
        return new DirectExchange(MqConstants.BLOG_DLX_EXCHANGE, true, false);
    }

    @Bean
    public Queue blogUserCountDlq() {
        return QueueBuilder.durable(MqConstants.BLOG_USER_COUNT_DLQ).build();
    }

    @Bean
    public Binding blogUserCountDlqBinding(Queue blogUserCountDlq, DirectExchange blogDlxExchange) {
        return BindingBuilder.bind(blogUserCountDlq)
                .to(blogDlxExchange)
                .with(MqConstants.BLOG_COUNT_DLQ_ROUTING_KEY);
    }
}
