package com.meng.blog.blog.pojo.response;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 博客列表 / 博客详情返回实体
 */
@Data
public class BlogInfoResponse {

    private Integer id;

    private String title;

    private String content;

    /** 作者 id，前端用它和当前登录用户比对，决定是否显示编辑/删除按钮 */
    private Integer userId;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime updateTime;
}
