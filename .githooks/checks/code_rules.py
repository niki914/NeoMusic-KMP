from __future__ import annotations

import re
from dataclasses import dataclass

from core.git import DEFAULT_EXCLUDE_PREFIXES
from core.ignore import extract_file_ignores, extract_line_ignores, is_rule_ignored
from core.models import Category, CheckResult, Finding, Rule, Severity

EXCLUDE_PREFIXES = DEFAULT_EXCLUDE_PREFIXES
TARGET_SUFFIX = ".kt"
GENERAL_CODE_SUFFIXES = (".kt", ".kts")
BUILD_EXCLUDE_SEGMENTS = ("/build/", "/.gradle/", "/.tmp/", "/.idea/")

NARRATIVE = re.compile(
    r"不再|改为|改成|此前|原来|原本|原先|原为|曾经|旧版|解决|修复"
    r"|\bno longer\b|\bused to\b|\bformerly\b|\bpreviously\b|\bsolve\b|\bfixed\b"
    r"|\brenamed from\b|\bwas renamed\b",
    re.IGNORECASE,
)
ALLOWED_COMMENT_PREFIX = re.compile(
    r"^(?:///|//)\s*(?:WHY:|githooks:ignore(?:-file)?\b|ktlint|noinspection\b)"
)

IMPORT = re.compile(r"^\s*import\s+([\w.]+)")
MONITOR_LOCK = re.compile(r"\bsynchronized\s*\(|@Synchronized\b")
FQN = re.compile(
    r"(?<![\w.])(?:com|org|android|androidx|java|javax|kotlin|kotlinx)\.(?:[a-z]\w*\.)+([A-Z]\w*)"
)
STRING_LITERAL = re.compile(
    r'""".*?"""|"(?:[^"\\]|\\.)*"|\'(?:[^\'\\]|\\.)*\''
)
ANDROID_LOG_IMPORT = re.compile(r"^\s*import\s+android\.util\.Log\b")
ANDROID_LOG_FQN = re.compile(r"(?<![\w.])android\.util\.Log\b")
ANDROID_LOG_CALL = re.compile(r"(?<![\w.])Log\.(?:v|d|i|w|e|wtf|println)\s*\(")
PRINT_CALL = re.compile(r"(?<![\w.])(?:println|print)\s*\(|System\.out\b")
UNCANCELLABLE_RUN_CATCHING = re.compile(
    r"\b(?:runCatching|mapCatching)\s*(?:[\(\{]|::)|^\s*import\s+[\w.]*\b(?:runCatching|mapCatching)\b"
)
BARE_CATCH = re.compile(
    r"\bcatch\s*\(\s*(?:\w+|_)\s*:\s*(?:[\w.]+\.)?(?:Throwable|Exception)\s*\)"
)


def is_general_code_path(path: str) -> bool:
    normalized = path.replace("\\", "/")
    if any(normalized.startswith(prefix) for prefix in EXCLUDE_PREFIXES):
        return False
    if any(seg in f"/{normalized}" for seg in BUILD_EXCLUDE_SEGMENTS):
        return False
    return normalized.endswith(GENERAL_CODE_SUFFIXES)


@dataclass(frozen=True)
class LineContext:
    imported: frozenset[str]
    android_log: bool
    lines: tuple[str, ...] = ()
    lineno: int = 0
    path: str = ""
    is_kotlin: bool = True
    in_block_comment: bool = False


def is_comment(line: str, in_block_comment: bool = False) -> bool:
    if in_block_comment:
        return True
    return line.strip().startswith(("//", "/*"))


def strip_strings(line: str) -> str:
    return STRING_LITERAL.sub('""', line)


def collect_block_comment_lines(lines: list[str], raw: set[int]) -> frozenset[int]:
    depth = 0
    result: set[int] = set()
    for lineno, line in enumerate(lines, 1):
        if depth > 0:
            result.add(lineno)
        if lineno in raw and depth == 0:
            continue
        clean = strip_strings(line) if depth == 0 else line
        i = 0
        n = len(clean)
        while i < n:
            if depth == 0 and clean[i : i + 2] == "//":
                break
            if clean[i : i + 2] == "/*":
                depth += 1
                i += 2
            elif depth > 0 and clean[i : i + 2] == "*/":
                depth -= 1
                i += 2
                if depth == 0:
                    clean = clean[:i] + strip_strings(clean[i:])
                    n = len(clean)
            else:
                i += 1
    return frozenset(result)


def extract_comment_segment(line: str, in_block_comment: bool = False) -> str | None:
    stripped = line.strip()
    if in_block_comment:
        return stripped or "/*"
    if stripped.startswith(("//", "/*")):
        return stripped
    clean = strip_strings(line)
    idx = clean.find("//")
    bidx = clean.find("/*")
    if idx != -1 and (bidx == -1 or idx < bidx):
        return clean[idx:].strip()
    if bidx != -1:
        return clean[bidx:].strip()
    return None


def strip_inline_comment(line: str) -> str:
    clean = strip_strings(line)
    idx = clean.find("//")
    if idx != -1:
        clean = clean[:idx]
    return clean


def raw_lines(lines: list[str]) -> set[int]:
    inside = False
    raw: set[int] = set()
    for number, line in enumerate(lines, 1):
        quotes = line.count('"""')
        if inside or quotes % 2 == 1:
            raw.add(number)
        if quotes % 2 == 1:
            inside = not inside
    return raw


def hit_monitor_lock(line: str, ctx: LineContext) -> bool:
    if not ctx.is_kotlin or is_comment(line, in_block_comment=ctx.in_block_comment):
        return False
    return MONITOR_LOCK.search(strip_inline_comment(line)) is not None


def hit_uncancellable_run_catching(line: str, ctx: LineContext) -> bool:
    if not ctx.is_kotlin or is_comment(line, in_block_comment=ctx.in_block_comment):
        return False
    return UNCANCELLABLE_RUN_CATCHING.search(strip_inline_comment(line)) is not None


def hit_bare_catch(line: str, ctx: LineContext) -> bool:
    if not ctx.is_kotlin or is_comment(line, in_block_comment=ctx.in_block_comment):
        return False
    return BARE_CATCH.search(strip_inline_comment(line)) is not None


def hit_log_api(line: str, ctx: LineContext) -> bool:
    if not ctx.is_kotlin or is_comment(line, in_block_comment=ctx.in_block_comment):
        return False
    clean = strip_inline_comment(line)
    if ANDROID_LOG_IMPORT.match(clean) or ANDROID_LOG_FQN.search(clean):
        return True
    if ctx.android_log and ANDROID_LOG_CALL.search(clean):
        return True
    return PRINT_CALL.search(clean) is not None


def hit_no_comment(line: str, ctx: LineContext) -> bool:
    segment = extract_comment_segment(line, in_block_comment=ctx.in_block_comment)
    if segment is None:
        return False
    return ALLOWED_COMMENT_PREFIX.match(segment) is None


def hit_legacy_comment(line: str, ctx: LineContext) -> bool:
    segment = extract_comment_segment(line, in_block_comment=ctx.in_block_comment)
    if segment is None:
        return False
    return NARRATIVE.search(segment) is not None


def hit_inline_fqn(line: str, ctx: LineContext) -> bool:
    if not ctx.is_kotlin or is_comment(line, in_block_comment=ctx.in_block_comment):
        return False
    if line.strip().startswith(("import ", "package ")):
        return False
    return any(
        m.group(1) not in ctx.imported for m in FQN.finditer(strip_inline_comment(line))
    )


CODE_RULES: list[tuple[Rule, callable]] = [
    (
        Rule(
            name="monitor-lock",
            category=Category.SAFETY,
            severity=Severity.BLOCK,
            description="使用了监视器锁 synchronized / @Synchronized",
            hint="改用 Mutex / 协程；确实需要时在本行或上一行加 // githooks:ignore monitor-lock",
        ),
        hit_monitor_lock,
    ),
    (
        Rule(
            name="uncancellable-run-catching",
            category=Category.SAFETY,
            severity=Severity.BLOCK,
            description="用了未处理协程取消的标准库 runCatching / mapCatching",
            hint="改用可传播 CancellationException 的安全捕获辅助方法；确实需要生吞取消时加 // githooks:ignore uncancellable-run-catching",
        ),
        hit_uncancellable_run_catching,
    ),
    (
        Rule(
            name="bare-catch",
            category=Category.SAFETY,
            severity=Severity.WARN,
            description="捕获了泛化异常 (Throwable/Exception)",
            hint="建议捕获具体异常类型并确保不吞掉 CancellationException；确实需要时加 // githooks:ignore bare-catch",
        ),
        hit_bare_catch,
    ),
    (
        Rule(
            name="log-api",
            category=Category.SAFETY,
            severity=Severity.BLOCK,
            description="用了 android.util.Log / println / print / System.out",
            hint="避免直接输出日志或标准输出；确有需要时加 // githooks:ignore log-api",
        ),
        hit_log_api,
    ),
    (
        Rule(
            name="no-comment",
            category=Category.HYGIENE,
            severity=Severity.BLOCK,
            description="默认禁止注释与 KDoc",
            hint="删除注释；确属非显而易见的外部约束/不变量时改写为 // WHY: <当前原因>；工具豁免用 githooks:ignore / ktlint / noinspection",
        ),
        hit_no_comment,
    ),
    (
        Rule(
            name="legacy-comment",
            category=Category.HYGIENE,
            severity=Severity.WARN,
            description="注释在描述已经被替换掉的旧状态",
            hint="只描述当前行为；或在本行或上一行加 // githooks:ignore legacy-comment",
        ),
        hit_legacy_comment,
    ),
    (
        Rule(
            name="inline-fqn",
            category=Category.HYGIENE,
            severity=Severity.WARN,
            description="内联写全限定名而不 import",
            hint="补 import；若为消歧义则加 // githooks:ignore inline-fqn",
        ),
        hit_inline_fqn,
    ),
]

CODE_RULE_DICT: dict[str, Rule] = {r.name: r for r, _ in CODE_RULES}


def file_context(lines: list[str]) -> LineContext:
    imported = frozenset(
        m.group(1).rsplit(".", 1)[-1] for m in map(IMPORT.match, lines) if m
    )
    return LineContext(
        imported=imported,
        android_log=any(
            not is_comment(l) and ANDROID_LOG_IMPORT.match(strip_inline_comment(l))
            for l in lines
        ),
        lines=tuple(lines),
    )


def check_code_files(
    files: dict[str, str],
    candidates: dict[str, list[int]],
    active_rules: set[str] | None = None,
) -> CheckResult:
    findings: list[Finding] = []
    ignored_count = 0

    target_rules = [
        (r, fn)
        for r, fn in CODE_RULES
        if active_rules is None or r.name in active_rules
    ]

    for path, linenos in candidates.items():
        if not is_general_code_path(path):
            continue
        source = files.get(path)
        if source is None:
            continue
        lines = source.splitlines()
        normalized_path = path.replace("\\", "/")
        is_kotlin = normalized_path.endswith(".kt")
        raw = raw_lines(lines)
        block_comments = collect_block_comment_lines(lines, raw)
        ctx = file_context(lines) if is_kotlin else LineContext(frozenset(), False, tuple(lines), is_kotlin=False)
        file_ignores = extract_file_ignores(lines)

        for lineno in linenos:
            if lineno < 1 or lineno > len(lines) or lineno in raw:
                continue
            line_text = lines[lineno - 1]
            line_ignores = extract_line_ignores(lines, lineno)
            allowed = file_ignores | line_ignores
            line_ctx = LineContext(
                ctx.imported,
                ctx.android_log,
                ctx.lines,
                lineno,
                path,
                is_kotlin=is_kotlin,
                in_block_comment=lineno in block_comments,
            )

            for rule, hit_fn in target_rules:
                if not hit_fn(line_text, line_ctx):
                    continue
                if is_rule_ignored(rule.name, allowed):
                    ignored_count += 1
                    continue

                findings.append(
                    Finding(
                        path=path,
                        lineno=lineno,
                        rule=rule.name,
                        category=rule.category.value,
                        severity=rule.severity.value,
                        message=rule.description,
                        hint=rule.hint,
                    )
                )

    return CheckResult(
        findings=findings,
        ignored=ignored_count,
        scanned_count=len(files),
    )
