#!/usr/bin/env python3
from __future__ import annotations

import argparse
import sys
from pathlib import Path

HOOKS_DIR = Path(__file__).resolve().parent
if str(HOOKS_DIR) not in sys.path:
    sys.path.insert(0, str(HOOKS_DIR))

from checks import ALL_RULE_NAMES, ALL_RULES
from checks.code_rules import (
    CODE_RULE_DICT,
    EXCLUDE_PREFIXES as CODE_EXCLUDE_PREFIXES,
    check_code_files,
    is_general_code_path,
)
from checks.dir_rules import DIR_RULE_NAMES, check_directory_layout
from checks.tokens_rules import (
    EXCLUDE_PREFIXES as TOKEN_EXCLUDE_PREFIXES,
    TARGET_SUFFIXES as TOKEN_SUFFIXES,
    check_token_limits,
    format_splitting_recipes,
    is_excluded_prefix as is_token_excluded_prefix,
)
from core.git import (
    collect_repo_tree_state,
    get_all_tracked_files,
    get_repo_root,
    get_staged_content,
    get_staged_contents,
    get_staged_line_candidates,
    get_staged_size,
    get_untracked_files,
    get_worktree_line_candidates,
    git_exec,
)
from core.models import CheckResult, Finding
from core.reporter import print_findings, print_rules_catalog, print_stat


def _is_token_path(path: str) -> bool:
    normalized = path.replace("\\", "/")
    return normalized.endswith(TOKEN_SUFFIXES) and not is_token_excluded_prefix(normalized)


def resolve_active_rules(
    category_filters: list[str] | None,
    rule_filters: list[str] | None,
) -> set[str]:
    active_rules = set(ALL_RULE_NAMES)

    if category_filters:
        cats = {c.strip().lower() for cf in category_filters for c in cf.split(",") if c.strip()}
        active_rules = {
            r.name for r in ALL_RULES if r.category.value.lower() in cats
        }

    if rule_filters:
        specific = {rf.strip() for item in rule_filters for rf in item.split(",") if rf.strip()}
        active_rules = active_rules & specific

    return active_rules


def run_checks(
    root: str,
    active_rules: set[str],
    mode: str,
    scope: list[str],
) -> CheckResult:
    all_findings: list[Finding] = []
    total_ignored = 0
    scanned_count = 0

    need_code = any(r in CODE_RULE_DICT for r in active_rules)
    need_tokens = "file-token-limit" in active_rules
    need_dir = any(r in DIR_RULE_NAMES for r in active_rules)

    if need_code or need_tokens:
        if mode == "all":
            all_code_files = (
                get_all_tracked_files(
                    root,
                    target_suffix=None,
                    exclude_prefixes=CODE_EXCLUDE_PREFIXES,
                    scope=scope,
                    path_filter=is_general_code_path,
                )
                if need_code
                else []
            )
            all_token_files = (
                [p for p in all_code_files if _is_token_path(p)]
                if need_code
                else get_all_tracked_files(
                    root,
                    TOKEN_SUFFIXES,
                    TOKEN_EXCLUDE_PREFIXES,
                    scope,
                    path_filter=_is_token_path,
                )
            )
            scanned_count += len(all_code_files) if need_code else len(all_token_files)

            if need_code:
                files_content: dict[str, str] = {}
                candidates: dict[str, list[int]] = {}
                for p in all_code_files:
                    try:
                        content = Path(root, p).read_text(encoding="utf-8", errors="replace")
                        files_content[p] = content
                        candidates[p] = list(range(1, len(content.splitlines()) + 1))
                    except OSError:
                        continue
                code_res = check_code_files(files_content, candidates, active_rules)
                all_findings.extend(code_res.findings)
                total_ignored += code_res.ignored

            if need_tokens:
                def fs_size(p: str) -> int:
                    try:
                        return Path(root, p).stat().st_size
                    except OSError:
                        return 0

                def fs_content(p: str) -> str:
                    try:
                        with open(Path(root, p), "r", encoding="utf-8", errors="replace") as f:
                            lines = [f.readline() for _ in range(20)]
                            return "".join(lines)
                    except OSError:
                        return ""

                token_res = check_token_limits(all_token_files, fs_size, fs_content, active_rules)
                all_findings.extend(token_res.findings)
                total_ignored += token_res.ignored

        elif mode == "worktree":
            worktree_lines = (
                get_worktree_line_candidates(
                    root,
                    target_suffix=None,
                    exclude_prefixes=CODE_EXCLUDE_PREFIXES,
                    path_filter=is_general_code_path,
                )
                if need_code
                else {}
            )
            worktree_code_files = list(worktree_lines.keys())
            scanned_count += len(worktree_code_files)

            if need_code and worktree_lines:
                files_content = {}
                for p in worktree_code_files:
                    try:
                        files_content[p] = Path(root, p).read_text(encoding="utf-8", errors="replace")
                    except OSError:
                        continue
                code_res = check_code_files(files_content, worktree_lines, active_rules)
                all_findings.extend(code_res.findings)
                total_ignored += code_res.ignored

            if need_tokens:
                res = git_exec(
                    root,
                    "-c", "core.quotePath=false",
                    "diff", "HEAD", "--name-only", "--diff-filter=ACMR",
                    "--", *[f"*{s}" for s in TOKEN_SUFFIXES],
                )
                diff_paths = [
                    p.strip()
                    for p in (res.stdout.splitlines() if res.returncode == 0 and isinstance(res.stdout, str) else [])
                    if p.strip() and _is_token_path(p.strip())
                ]
                untracked_paths = get_untracked_files(
                    root,
                    TOKEN_SUFFIXES,
                    TOKEN_EXCLUDE_PREFIXES,
                    path_filter=_is_token_path,
                )
                candidate_paths = sorted(set(diff_paths) | set(untracked_paths))
                if not need_code:
                    scanned_count += len(candidate_paths)

                def wt_size(p: str) -> int:
                    try:
                        return Path(root, p).stat().st_size
                    except OSError:
                        return 0

                def wt_content(p: str) -> str:
                    try:
                        with open(Path(root, p), "r", encoding="utf-8", errors="replace") as f:
                            lines = [f.readline() for _ in range(20)]
                            return "".join(lines)
                    except OSError:
                        return ""

                token_res = check_token_limits(candidate_paths, wt_size, wt_content, active_rules)
                all_findings.extend(token_res.findings)
                total_ignored += token_res.ignored

        else:
            staged_lines = (
                get_staged_line_candidates(
                    root,
                    target_suffix=None,
                    exclude_prefixes=CODE_EXCLUDE_PREFIXES,
                    path_filter=is_general_code_path,
                )
                if need_code
                else {}
            )
            staged_code_files = list(staged_lines.keys())
            scanned_count += len(staged_code_files)

            if need_code and staged_lines:
                files_content = get_staged_contents(root, staged_code_files)
                code_res = check_code_files(files_content, staged_lines, active_rules)
                all_findings.extend(code_res.findings)
                total_ignored += code_res.ignored

            if need_tokens:
                res = git_exec(
                    root,
                    "-c", "core.quotePath=false",
                    "diff", "--cached", "--name-only", "--diff-filter=ACMR",
                    "--", *[f"*{s}" for s in TOKEN_SUFFIXES],
                )
                candidate_paths = [
                    p.strip()
                    for p in (res.stdout.splitlines() if res.returncode == 0 and isinstance(res.stdout, str) else [])
                    if p.strip() and _is_token_path(p.strip())
                ]
                if not need_code:
                    scanned_count += len(candidate_paths)

                def stg_size(p: str) -> int:
                    return get_staged_size(root, p)

                def stg_content(p: str) -> str:
                    content = get_staged_content(root, p)
                    if content is None:
                        return ""
                    return "\n".join(content.splitlines()[:20])

                token_res = check_token_limits(candidate_paths, stg_size, stg_content, active_rules)
                all_findings.extend(token_res.findings)
                total_ignored += token_res.ignored

    if need_dir:
        all_paths, added_paths = collect_repo_tree_state(root, mode)
        dir_res = check_directory_layout(
            all_paths,
            added_paths=added_paths,
            active_rules=active_rules,
            scope=scope if mode == "all" else None,
        )
        all_findings.extend(dir_res.findings)
        if not (need_code or need_tokens):
            scanned_count += dir_res.scanned_count

    return CheckResult(
        findings=all_findings,
        ignored=total_ignored,
        scanned_count=scanned_count,
    )


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        prog="cli.py",
        description="NeoMusic Kotlin githooks 检查器（仅检查 .kt / .kts）。",
    )
    parser.add_argument(
        "--all", action="store_true",
        help="全量扫描工作区已跟踪 Kotlin 文件（可跟路径参数限定模块）。",
    )
    parser.add_argument(
        "--staged", action="store_true",
        help="仅检查暂存区增量变动（git pre-commit 钩子使用）。",
    )
    parser.add_argument(
        "--worktree", action="store_true",
        help="检查工作区变动（含未暂存、已暂存与未跟踪文件，默认行为）。",
    )
    parser.add_argument(
        "--category", "-c", action="append", dest="categories",
        help="按领域分类过滤规则 (safety, hygiene, architecture，支持逗号分隔)。",
    )
    parser.add_argument(
        "--rule", "-r", action="append", dest="rules",
        help="按具体规则名过滤（支持逗号分隔）。",
    )
    parser.add_argument(
        "--stat", action="store_true",
        help="输出按模块统计的动态列宽大盘表格。",
    )
    parser.add_argument(
        "--list-rules", action="store_true",
        help="列出所有受支持的规则分类目录字典。",
    )
    parser.add_argument("scope", nargs="*", help="限定的模块或路径前缀。")

    args = parser.parse_args(argv)

    if args.list_rules:
        return print_rules_catalog(ALL_RULES)

    root = get_repo_root()
    if not root:
        print("githooks: 不在 git 仓库内", file=sys.stderr)
        return 0

    mode = "all" if args.all else ("staged" if args.staged else "worktree")
    active_rules = resolve_active_rules(args.categories, args.rules)

    result = run_checks(root, active_rules, mode, args.scope)

    if args.stat:
        evaluated = tuple(r for r in ALL_RULE_NAMES if r in active_rules)
        return print_stat(result.findings, result.scanned_count, evaluated)

    exit_code = print_findings(result.findings, result.ignored, notices=result.notices)

    token_violations = [f for f in result.findings if f.rule == "file-token-limit"]
    if token_violations:
        print()
        print(format_splitting_recipes([]))

    return exit_code


if __name__ == "__main__":
    sys.exit(main())
