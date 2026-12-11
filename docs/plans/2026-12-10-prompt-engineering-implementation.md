# Prompt Engineering Implementation Plan

> **For Claude:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** 在不放松事实或发布闸的前提下，改进视频和文章的生产 Prompt，并把契约与真实成稿质量分开评测。

**Architecture:** 记录每个资源/内联 Prompt 在运行时的实际组装和校验位置。只在所属阶段修复互相冲突的艺术指导、丢失的冻结上下文及可复现的输出问题；复用现有 Java 测试、质量闸、任务产物和用量账本。

**Tech Stack:** Java 21、Maven/JUnit、现有 Markdown 与 AgentScope。无新增运行时服务、依赖、迁移或模型调用。

---

1. **锁定基线**：以 `9c728957a` 后端和 `9b8d5cadd` 前端为基线。在 `docs/prompt-engineering/prompt-inventory.md` 记录 38 份资源、内联 system、用户输入、工具、校验和未接线文件。对两条链的现有 JUnit 关键类先跑离线基线。
2. **视频**：在 `CreativeDirector` / `CreativeDirectorTest` 锁定局部返工的节拍与边界资料、声明式镜头可用的母题；在 `TreatmentDirector` / `TreatmentDirectorTest` 钉住消息角色和镜头数。改 `shot-director.md`、`CreativeScenes` 的本轮目标及 `QualityReviewer` 的局部审稿行为，保留技术闸和已有返工预算。
3. **文章与共用链**：以 `ArticleAutoContent` / V3 对齐过的事实、编辑、配图职责为基线。先定位真实组装与 Java 校验不一致，再定向改动；不重做最近已清楚的风格与结构。共用策划、取证与返工按实际挂载点处理；未接线文件不删除。
4. **验证**：在 `src/test/resources` 固定对比素材，在已有测试附近检查实际消息边界、解析、证据和后续消费；保留坏输出。记录同配置 A/B 的语义评分、缺口归因与调用预算。Maven 只跑审过的确定性用例；真实评估不使用真实站点账号或生产库。
5. **复核**：核对改动、对照阈值与代码，记录动机、版本、测试和未测项到 `docs/prompt-engineering/`。不提交、不推送。
