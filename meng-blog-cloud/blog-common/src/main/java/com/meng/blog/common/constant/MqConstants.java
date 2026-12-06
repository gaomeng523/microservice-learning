package com.meng.blog.common.constant;

/**
 * RabbitMQ 交换机、队列与路由键常量
 * <p>
 * 生产方（blog-info-service）与消费方（user-info-service）共用同一份拓扑约定，避免手写字符串拼错。
 */
public class MqConstants {

    private MqConstants() {
    }

    /** 博客业务直连交换机 */
    public static final String BLOG_DIRECT_EXCHANGE = "blog.direct.exchange";

    /** 用户发博数同步队列 */
    public static final String BLOG_USER_COUNT_QUEUE = "blog.user.count.queue";

    /** 发博数变更路由键 */
    public static final String BLOG_COUNT_ROUTING_KEY = "blog.count.change";

    /** 死信交换机（DLX） */
    public static final String BLOG_DLX_EXCHANGE = "blog.dlx.exchange";

    /** 用户发博数同步死信队列（DLQ）：消费重试仍失败的消息转入此处等待补偿 */
    public static final String BLOG_USER_COUNT_DLQ = "blog.user.count.dlq";

    /** 死信路由键 */
    public static final String BLOG_COUNT_DLQ_ROUTING_KEY = "blog.count.dlq";
}
