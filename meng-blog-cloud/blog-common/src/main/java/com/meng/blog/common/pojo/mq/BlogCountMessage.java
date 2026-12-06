package com.meng.blog.common.pojo.mq;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 博客数量变更消息体（跨服务最终一致性契约）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BlogCountMessage {

    /** 全局唯一消息 ID（UUID），供消费端做幂等去重 */
    private String messageId;

    /** 触发变更的博客 ID */
    private Integer blogId;

    /** 归属作者用户 ID */
    private Integer userId;

    /** 变更量：+1 发布新博客，-1 删除博客 */
    private Integer delta;
}
