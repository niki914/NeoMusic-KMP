# NeoMusic Kotlin githooks

仅针对 **Kotlin（`.kt` / `.kts`）** 的提交前代码质量与架构检查体系（零外部依赖，仅使用 Python 3 标准库）。不检查 Swift、Xcode、XML 资源或脚本文件。

## 启用

```sh
git config core.hooksPath .githooks
```

## 扫描范围与排除项

- **code_rules**：仅 `.kt` 与 `.kts`（`inline-fqn` 仅 `.kt`；`safety` 规则仅 `.kt`）。
- **tokens_rules / dir_rules**：仅 `.kt`（支持 KMP 源集 `*/src/<sourceSet>/(kotlin|java)/*`）。
- **排除目录**：`build/`、`.gradle/`、`.tmp/`、`.idea/`、`NeoMusic/`、`NeoMusicTests/`、`NeoMusicWidget/`、`Packages/`（及嵌套的 `/build/`、`/.gradle/`、`/.tmp/`、`/.idea/`）。

## 规则明细（11 条）

| 分类 (`--category`) | 规则 ID | 级别 | 说明 |
| :--- | :--- | :--- | :--- |
| **`safety`** | `monitor-lock` | **阻断** | `.kt` 禁止 `synchronized(` / `@Synchronized` |
| | `uncancellable-run-catching` | **阻断** | `.kt` 禁止标准库 `runCatching` / `mapCatching` |
| | `bare-catch` | 警告 | `.kt` 提示避免裸 `catch (e: Throwable)` / `catch (e: Exception)` |
| | `log-api` | **阻断** | `.kt` 禁止 `android.util.Log` / `println(` / `print(` / `System.out` |
| **`hygiene`** | `no-comment` | **阻断** | `.kt`/`.kts` 默认禁止注释与 KDoc；允许 `// WHY:` 及 `githooks:ignore`、`githooks:ignore-file`、`ktlint`、`noinspection` |
| | `legacy-comment` | 警告 | `.kt`/`.kts` 标记叙述旧状态的注释（`不再`、`改为`、`previously`、`fixed` 等，含 `// WHY:` 内） |
| | `inline-fqn` | 警告 | `.kt` 标记未 `import` 的内联全限定名（`com`/`org`/`android`/`androidx`/`java`/`javax`/`kotlin`/`kotlinx`）；跳过 `.kts` |
| **`architecture`** | `file-token-limit` | **阻断** | `.kt` 单文件上限 5,000 Tokens（20,000 Bytes），跳过生成文件并支持 `// githooks:ignore-file file-token-limit` |
| | `dir-file-count` | 警告 | 单目录 `.kt` 文件数上限 12 个 |
| | `dir-nesting-depth` | 警告 | 源码目录相对 `com/niki914/neomusic` 嵌套上限 4 层 |
| | `module-file-count` | 警告 | 单模块源集 `.kt` 文件数上限 80 个 |

## 放行标记

```kotlin
// 行级放行（本行或上一行）
synchronized(lock) { swap() } // githooks:ignore monitor-lock 原因

// 文件级放行
// githooks:ignore-file file-token-limit
```

多规则用逗号分隔（如 `monitor-lock,log-api`），`all` 放行全部规则。

## 常用命令

```sh
python3 .githooks/cli.py --staged                  # 仅检查暂存区（pre-commit 调用）
python3 .githooks/cli.py --worktree                # 检查工作区变动与未跟踪文件（默认）
python3 .githooks/cli.py --all [scope...]          # 全量扫描已跟踪文件（可限定模块前缀）
python3 .githooks/cli.py --category safety         # 按分类过滤（safety, hygiene, architecture）
python3 .githooks/cli.py --rule monitor-lock       # 按规则名过滤
python3 .githooks/cli.py --all --stat              # 按模块输出统计表
python3 .githooks/cli.py --list-rules              # 列出所有规则
```

## 单元测试

```sh
python3 -m unittest discover -s .githooks/tests -p "test_*.py"
```
