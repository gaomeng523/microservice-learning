-- ============================================================
-- 用户服务独立库：meng_blog_user
-- 密码格式：盐值(32位) + MD5(盐值+明文)，共 64 位
-- 种子用户明文密码都是 123456
-- ============================================================

CREATE DATABASE IF NOT EXISTS meng_blog_user DEFAULT CHARACTER SET utf8mb4;
USE meng_blog_user;

DROP TABLE IF EXISTS user_info;
CREATE TABLE user_info
(
    `id`          INT          NOT NULL AUTO_INCREMENT,
    `user_name`   VARCHAR(128) NOT NULL,
    `password`    VARCHAR(128) NOT NULL,
    `github_url`  VARCHAR(128) NULL,
    `email`       VARCHAR(128) NULL,
    `blog_count`  INT          NOT NULL DEFAULT 0,
    `delete_flag` TINYINT(4)   NULL DEFAULT 0,
    `create_time` DATETIME              DEFAULT now(),
    `update_time` DATETIME              DEFAULT now() ON UPDATE now(),
    PRIMARY KEY (id),
    UNIQUE INDEX user_name_UNIQUE (user_name ASC),
    UNIQUE INDEX email_UNIQUE (email ASC)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '用户表';

INSERT INTO user_info (user_name, password, github_url, email, blog_count)
VALUES ('zhangsan', 'a9e0080199ce4bdc9ce892212ba25a62dbd31bc95e8688f18d3f8f62b8f1386a', 'https://gitee.com/meng', 'zhangsan@example.com', 1),
       ('lisi', '1b144eb7ac7a4a21bf8e3fa167f3b91df7eb86f5f2cb22f885266c15c83e8f77', 'https://gitee.com/meng', 'lisi@example.com', 1);
