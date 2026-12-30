# NeoMusic

## 产品定位

NeoMusic 致力于成为拥有最佳 Apple 平台原生体验的音乐播放器，深度整合网易云音乐与本地音乐。

追求高品质音频与可靠播放，让用户轻松发现音乐、管理资料库。以 Apple Music 为重要的设计与交互参照，同时探索更好的体验。

## 产品决策

以用户价值和产品体验为判断依据。主动研究、借鉴优秀的同类产品。即使其他产品已经具备某项能力，也可以在相同方向上追求更好的实现。无需为了差异化而回避有价值的功能。

区分长期产品愿景与本次迭代范围。根据实际收益、实现成本和回归风险决定具体需求的优先级。

## 开发与协作

日常功能与修复在 `develop` 分支开发，待大版本整体验收确认无误后再合并回 `main`。

优先采用 Apple 原生交互。界面按用户提供的 Apple Music 参照验收。

影响用户数据、架构或重要依赖的选择先讨论。用户体验确认后才本地提交，推送与发布须单独授权。

按[本机验证](README.md#本机验证)选择构建和测试方式。涉及界面包时，确认实际构建使用的 FrontAM 来源，避免把相邻仓库的本地效果当作锁定版本的表现。

## FrontAM fork 与本地开发

- FrontAM 依赖指向本机 fork（`niki914/FrontAM`），具体 URL 与版本只以 `project.yml` 和 `Package.resolved` 为准，本文不记录版本号与 commit。
- git remote 不要改指：FrontAM 仓 `origin` 是本机 fork，`upstream` 是原作者仓，用于同步上游提交，定期拉取并合并，禁止改写历史。
- 本机在 fork 上开发修复并打 tag 后，再更新锁定版本；向 upstream 提 PR 须单独授权，不默认执行。
- 日常联调用 `NeoMusic-Development.xcworkspace` 的本地 `../FrontAM`（可能领先于远程锁定版本）；发版用独立工程锁定版本复验（`bash scripts/verify.sh locked`）。
