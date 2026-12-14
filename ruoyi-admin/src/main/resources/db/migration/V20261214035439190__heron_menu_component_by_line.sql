-- P4 前端视图按业务线重组：video / intake / shared，同步 sys_menu.component。
-- 只搬目录不改视图实现，menu_id、path、权限、可见性全部不动；路径未变的菜单不写。
-- 核对：新路径均对应 src/views/heron/<新路径>.vue，见 2026-12-11-two-line-architecture.md §6。

-- 视频线：news/work、project、production、review、referenceCard、editorial、decision → video/
UPDATE sys_menu SET component = 'heron/video/work/index' WHERE component = 'heron/news/work/index';
UPDATE sys_menu SET component = 'heron/video/work/studio' WHERE component = 'heron/news/work/studio';
UPDATE sys_menu SET component = 'heron/video/project/index' WHERE component = 'heron/project/index';
UPDATE sys_menu SET component = 'heron/video/project/studio' WHERE component = 'heron/project/studio';
UPDATE sys_menu SET component = 'heron/video/production/index' WHERE component = 'heron/production/index';
UPDATE sys_menu SET component = 'heron/video/review/index' WHERE component = 'heron/review/index';
UPDATE sys_menu SET component = 'heron/video/referenceCard/index' WHERE component = 'heron/referenceCard/index';
UPDATE sys_menu SET component = 'heron/video/editorial/index' WHERE component = 'heron/editorial/index';
UPDATE sys_menu SET component = 'heron/video/decision/index' WHERE component = 'heron/decision/index';

-- 选题入闸：news/source、news/topic、topic/radar、research → intake/
UPDATE sys_menu SET component = 'heron/intake/source/index' WHERE component = 'heron/news/source/index';
UPDATE sys_menu SET component = 'heron/intake/topic/index' WHERE component = 'heron/news/topic/index';
UPDATE sys_menu SET component = 'heron/intake/topic/detail' WHERE component = 'heron/news/topic/detail';
UPDATE sys_menu SET component = 'heron/intake/radar/index' WHERE component = 'heron/topic/radar/index';
UPDATE sys_menu SET component = 'heron/intake/research/index' WHERE component = 'heron/research/index';

-- 未动的菜单（article、asset、publish、analytics 以及 asset/template、proto）本批不改；
-- asset/template/index 与 proto/index 在库里有菜单但仓库内无对应视图，留给后续确认，不在此删除。
