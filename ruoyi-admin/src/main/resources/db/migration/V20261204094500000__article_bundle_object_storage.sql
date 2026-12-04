-- 冻结包的版权凭据随 ZIP 一并进入对象存储；库内副本仍是读取源，对象存储用于审计与取证。
ALTER TABLE heron_article_sandbox_bundle
    ADD COLUMN oss_key varchar(255) CHARACTER SET ascii COLLATE ascii_bin NULL
        COMMENT '对象存储键；空表示未配置 OSS 或上传失败，仅库内保存' AFTER bundle_sha256,
    ADD COLUMN oss_config varchar(64) CHARACTER SET ascii COLLATE ascii_bin NULL
        COMMENT '上传时使用的 sys_oss_config.config_key' AFTER oss_key;

-- 回滚口径：先确认库内副本完整，再停机删除对象存储中的同名键，最后移除两列。
