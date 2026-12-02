-- 旧货架的工具 ID 与来源稳定键分开；仅显式导入旧货架才赋值，普通 raw 卡不可见。
ALTER TABLE heron_reference_card
    ADD COLUMN legacy_card_id VARCHAR(242) COLLATE utf8mb4_0900_bin NULL COMMENT '旧文件货架的相对路径 ID',
    ADD UNIQUE KEY uk_reference_card_legacy_id (legacy_card_id);
