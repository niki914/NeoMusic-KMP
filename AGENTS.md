# NeoMusic

## 产品定位

NeoMusic 致力于成为拥有最佳 Apple 平台原生体验的音乐播放器，深度整合网易云音乐与本地音乐。

追求高品质音频与可靠播放，让用户轻松发现音乐、管理资料库。以 Apple Music 为重要的设计与交互参照，同时探索更好的体验。

## 产品决策

以用户价值和产品体验为判断依据。主动研究、借鉴优秀的同类产品。即使其他产品已经具备某项能力，也可以在相同方向上追求更好的实现。无需为了差异化而回避有价值的功能。

区分长期产品愿景与本次迭代范围。根据实际收益、实现成本和回归风险决定具体需求的优先级。

## 开发与协作

日常开发与修复基于 `kmp` 分支及其特性分支；`main` 仅镜像上游 `Fab1e2000/NeoMusic`。

影响用户数据、架构或重要依赖的选择先讨论。用户体验确认后才本地提交，推送与发布须单独授权。

## KMP 边界与双仓协作（NeoMusic + FrontAM）

- **架构边界**：网易云协议、业务状态、持久化与歌词解析统一在 Kotlin 模块实现；iOS 侧仅通过 `NeoMusic/Core/Netease/` 与 `NeoMusic/Core/Lyrics/` 的薄 Swift 适配层桥接，保持上游 UI、导航与音频引擎原貌。改动 Kotlin 后须跑对应 KMP 单元测试并运行 `bash scripts/build-apple-xcframework.sh` 更新 `NeoMusicCore.xcframework`，再跑 iOS 验证。
- **修改 FrontAM 的本地验证**：在相邻 `../FrontAM` 开发修复后，用 `NeoMusic-Development.xcworkspace` 联调本地改动；确认后再用独立工程 `NeoMusic.xcodeproj` 或 `bash scripts/verify.sh locked` 复验远程锁定版本。
- **双 fork 仓同步顺序（FrontAM → NeoMusic）**：`FrontAM`（`niki914/FrontAM`）与 `NeoMusic`（`niki914/NeoMusic-KMP`）均保持 `origin` 指向本机 fork、`upstream` 指向原作者仓。
  1. 在 `../FrontAM` 提交修复并打新版本 tag，经授权后推送分支与 tag 至 `origin`。
  2. 在 `NeoMusic`（`kmp` 分支）更新 `project.yml`、`NeoMusic.xcodeproj/project.pbxproj` 与 `Package.resolved` 中的 `FrontAM` 版本。
  3. 用独立工程跑 `bash scripts/verify.sh locked`（或 `./build-ipa.sh`）复验锁定依赖，确认无误后本地提交。向任一 `upstream` 提 PR 均须单独授权。
- **跨仓库接口约定**：新增或修改跨仓接口时让缺失配套改动尽早暴露，避免用静默默认值掩盖版本错位。
- **上游同步**：同步 `upstream/main` 提交、跨小版本升级 `FrontAM` 或解决 `Core/Netease/`、`Core/Lyrics/` 合并冲突时，读取并执行 `.agents/skills/upstream-sync/SKILL.md`。

## 本地验证与发版

- 日常改动构建受影响的目标并跑定向测试；纯文档改动检查内容、命令与链接即可。
- `NeoMusicCore.xcframework` 的模拟器切片仅含 `ios-arm64-simulator`。用 `generic/platform=iOS Simulator` 构建时必须加 `ARCHS=arm64 ONLY_ACTIVE_ARCH=NO`（或指定具体 arm64 模拟器 `-destination`），否则 `x86_64` 会退回 ObjC `.pcm` 并爆出大量 SKIE 假报错。
- 涉及资料库、搜索、设置或播放器交互时跑 `bash scripts/verify.sh ui`；涉及侧边栏、导航、设置或跨设备布局时加跑 `bash scripts/verify.sh ipad`。
- 修复 Bug 时优先补回归测试；新增页面/弹窗或改公共导航组件时检查入口、操作、返回与状态恢复覆盖。
- 真机体验与模拟器结果分开报告。模拟器**平时只保留并使用 1 台常用模拟器**；不得擅自新建模拟器，若因并行或 iPad 专项需额外机型，须先征得用户许可，任务完成后立即删除。
- 正式发布按 [发版检查清单](docs/release-checklist.md) 逐项执行；独立工程必须用锁定依赖复验，不得将未执行项写为通过。

## 打包

所有打包与测试走根目录 `python3 package.py <命令>`。如果是安装到 vphone，需要使用 vphone 参数，否则无法正常登录。