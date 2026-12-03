-- ============================================================
-- 博客服务独立库：meng_blog_blog
-- user_id 只是用户服务里 user_info.id 的引用，本库查不到用户信息
-- ============================================================

CREATE DATABASE IF NOT EXISTS meng_blog_blog DEFAULT CHARACTER SET utf8mb4;
USE meng_blog_blog;

DROP TABLE IF EXISTS blog_info;
CREATE TABLE blog_info
(
    `id`          INT      NOT NULL AUTO_INCREMENT,
    `title`       VARCHAR(200) NULL,
    `content`     TEXT         NULL,
    `user_id`     INT(11)      NULL,
    `delete_flag` TINYINT(4)   NULL DEFAULT 0,
    `create_time` DATETIME              DEFAULT now(),
    `update_time` DATETIME              DEFAULT now() ON UPDATE now(),
    PRIMARY KEY (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '博客表';

INSERT INTO blog_info (title, content, user_id)
VALUES ('第一篇博客', '我是第一篇博客的正文，支持 Markdown 语法。', 1),
       ('第二篇博客', '我是第二篇博客的正文，支持 Markdown 语法。', 2);
