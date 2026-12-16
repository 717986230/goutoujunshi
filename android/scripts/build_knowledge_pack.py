#!/usr/bin/env python3
"""Compile SKILL.md and references into a compact JSON knowledge pack for Android."""

from __future__ import annotations

import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUTPUT_PATH = ROOT / "android" / "app" / "src" / "main" / "assets" / "knowledge_pack.json"

SCENARIO_SOURCES = {
    "reply": {
        "label": "怎么回",
        "description": "一句可直接发送的回复、发送时机与后续分支",
        "files": [
            "references/practical/实战话术编排器：从一句回复到后续分支.md",
            "references/practical/巧妙接话技巧：让沟通更流畅的实用指南.md",
        ],
    },
    "flirt": {
        "label": "轻松调情",
        "description": "松弛感、现场取材、轻松幽默与推进张力",
        "files": [
            "references/practical/场景感、松弛感与社交校准：从接话到关系推进.md",
            "references/practical/自然流、内在状态与结构化互动：伦理能力转译.md",
        ],
    },
    "date": {
        "label": "约见面",
        "description": "主动表达、具体低压力邀约与第一次见面安排",
        "files": [
            "references/practical/主动表达、第一次见面与自然接触.md",
            "references/practical/实战话术编排器：从一句回复到后续分支.md",
        ],
    },
    "conflict": {
        "label": "冲突/拒绝",
        "description": "理性冲突修复、化解尴尬与体面护边界",
        "files": [
            "references/knowledge/07-沟通冲突与修复.md",
            "references/practical/高情商拒绝他人：体面护边界的实用指南.md",
        ],
    },
    "imbalance": {
        "label": "冷淡/止损",
        "description": "投入失衡评估、降级投入与体面退出决策",
        "files": [
            "references/practical/关系投入失衡：互惠判断、降级投入与退出决策.md",
            "references/knowledge/09-在线约会与数字关系.md",
        ],
    },
    "emotion": {
        "label": "情绪落地",
        "description": "安抚内耗、拆解事实与推测、依恋与情绪调节",
        "files": [
            "references/knowledge/03-依恋理论与情绪调节.md",
            "references/practical/为他人提供情绪价值：温暖且有效的回应指南.md",
        ],
    },
}


def strip_frontmatter(text: str) -> str:
    return re.sub(r"^---\n.*?\n---\n", "", text, count=1, flags=re.DOTALL).strip()


def compact_markdown(text: str, max_chars: int) -> str:
    """Keep headings and high-signal bullets/paragraphs within a tight mobile budget."""
    lines: list[str] = []
    for raw in text.splitlines():
        line = raw.strip()
        if not line:
            continue
        if line.startswith("<!--") or line.startswith("---"):
            continue
        lines.append(line)
    joined = "\n".join(lines)
    if len(joined) <= max_chars:
        return joined
    clipped = joined[:max_chars]
    last_nl = clipped.rfind("\n")
    if last_nl > max_chars * 0.7:
        clipped = clipped[:last_nl]
    return clipped.strip() + "\n...(已按移动端上下文预算精简)"


def extract_core_skill() -> str:
    skill_path = ROOT / "SKILL.md"
    raw = strip_frontmatter(skill_path.read_text(encoding="utf-8"))
    # Keep core principles, evidence boundaries, analysis workflow, and safety boundaries.
    sections_to_drop = {"## 按需加载"}
    kept: list[str] = []
    dropping = False
    for line in raw.splitlines():
        if line.startswith("## "):
            dropping = line.strip() in sections_to_drop
        if not dropping:
            kept.append(line)
    return compact_markdown("\n".join(kept), max_chars=2600)


def build_pack() -> dict:
    scenarios = {}
    for key, meta in SCENARIO_SOURCES.items():
        snippets = []
        for rel_path in meta["files"]:
            full_path = ROOT / rel_path
            if not full_path.exists():
                continue
            text = strip_frontmatter(full_path.read_text(encoding="utf-8"))
            snippets.append(f"【参考：{full_path.stem}】\n{compact_markdown(text, max_chars=950)}")
        scenarios[key] = {
            "id": key,
            "label": meta["label"],
            "description": meta["description"],
            "guidance": "\n\n".join(snippets),
        }

    return {
        "version": 1,
        "name": "goutoujunshi-mobile-pack",
        "core_prompt": extract_core_skill(),
        "scenarios": scenarios,
    }


def main() -> int:
    pack = build_pack()
    OUTPUT_PATH.parent.mkdir(parents=True, exist_ok=True)
    OUTPUT_PATH.write_text(
        json.dumps(pack, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    print(f"Wrote {OUTPUT_PATH.relative_to(ROOT)} ({OUTPUT_PATH.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
