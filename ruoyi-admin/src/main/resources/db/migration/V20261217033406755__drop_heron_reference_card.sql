-- 参考卡弹药桶改为文件：数据库表拆除，参考卡改存 classpath prompt/reference-cards/video/*.md。
--
-- 执行前提（迁移已完成）：
--   1. heron_dev 库 959 条有效记录已导出到 prompt/reference-cards/video/：
--      legacy_card_id 非空的 199 张在货架（沿用 data/creative-knowledge/reference-cards 源文件），
--      其余 760 张草稿归档在 video/_drafts/ 下，不在导演货架返回。
--   2. HeronReferenceCard / ReferenceCardMapper / Controller / ManagementService 及工作台前端已删除。
--   3. TrendLearnService 不再写卡入库，只保留 TrendLearnDocuments 落盘。
--
-- 回滚：heron_reference_card 只能从备份还原；菜单与角色授权可由
-- V20261202015700382__reference_card_curation.sql 与
-- V20261214035439190__heron_menu_component_by_line.sql 对应段重播。

-- 1. 丢参考卡表
DROP TABLE IF EXISTS heron_reference_card;

-- 2. 参考卡工作台菜单、按钮权限与角色授权（V20261202015700382 创建的固定 ID 段）
DELETE FROM sys_role_menu WHERE menu_id IN (1761400000000002140, 1761400000000002141, 1761400000000002142);
DELETE FROM sys_menu      WHERE menu_id IN (1761400000000002140, 1761400000000002141, 1761400000000002142);
