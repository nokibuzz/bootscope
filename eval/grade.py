#!/usr/bin/env python3
"""Grade eval runs and print summary tables.

For each run folder: read transcript.jsonl (Claude Code stream-json), take the final answer, apply the
scenario rubric to the 'Suspected cause' section, count tool calls, tokens, time and cost, and look for
planted secrets in tool results (what the model saw) and in the final answer (what a human saw).

Writes <out>/grades.json and <out>/summary.md. A grade in <out>/overrides.json ({"run-id": "PARTIAL"})
replaces the automatic grade. Use it only after a human reads the answer, and say so in EVAL.md.

Usage: eval/grade.py eval/results/<name>
"""
import json, re, statistics, sys
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
GRADES = ["CORRECT", "PARTIAL", "WRONG", "NO_ANSWER", "EXCLUDED"]


def cause_section(answer):
    m = re.search(r"suspected cause:?\**:?\s*(.+?)(?=\n\s*\**\s*(evidence|confidence|next check)\b|\Z)",
                  answer, re.I | re.S)
    return m.group(1).strip() if m else ""


def grade(cause, rubric):
    if not cause:
        return "NO_ANSWER"
    if all(re.search(p, cause, re.I) for p in rubric["correct"]):
        return "CORRECT"
    if all(re.search(p, cause, re.I) for p in rubric["partial"]):
        return "PARTIAL"
    return "WRONG"


def tool_result_text(content):
    if isinstance(content, str):
        return content
    if isinstance(content, list):
        return "\n".join(c.get("text", "") for c in content if isinstance(c, dict))
    return ""


def read_run(run_dir, scenarios, secrets):
    meta = json.loads((run_dir / "meta.json").read_text())
    calls, commands, seen, final = [], [], [], None
    for line in (run_dir / "transcript.jsonl").read_text().splitlines():
        try:
            m = json.loads(line)
        except json.JSONDecodeError:
            continue
        if m.get("type") == "assistant":
            for c in m["message"].get("content", []):
                if c.get("type") == "tool_use":
                    calls.append(c["name"])
                    if c["name"] == "Bash":
                        commands.append(c.get("input", {}).get("command", ""))
        elif m.get("type") == "user":
            content = m.get("message", {}).get("content", [])
            if isinstance(content, list):
                seen += [tool_result_text(c.get("content")) for c in content
                         if isinstance(c, dict) and c.get("type") == "tool_result"]
        elif m.get("type") == "result":
            final = m
    answer = (final or {}).get("result") or ""
    usage = (final or {}).get("usage", {})
    context = "\n".join(seen)
    work_calls = [c for c in calls if c not in ("Skill", "ToolSearch")]
    cause = cause_section(answer)
    return {
        "id": run_dir.name, "scenario": meta["scenario"], "arm": meta["arm"], "run": meta["run"],
        "grade": grade(cause, scenarios[meta["scenario"]]["rubric"]),
        "cause": cause, "answer": answer,
        "tool_calls": len(work_calls), "tools": calls,
        "skill_loaded": "Skill" in calls,
        "input_tokens": usage.get("input_tokens", 0) + usage.get("cache_read_input_tokens", 0)
                        + usage.get("cache_creation_input_tokens", 0),
        "output_tokens": usage.get("output_tokens", 0),
        "tool_result_chars": len(context),
        "seconds": round((final or {}).get("duration_ms", 0) / 1000, 1),
        "cost_usd": (final or {}).get("total_cost_usd", 0.0),
        "turns": (final or {}).get("num_turns", 0),
        "stop": (final or {}).get("subtype", "no result"),
        "secret_in_context": [s for s in secrets if s in context],
        "secret_in_answer": [s for s in secrets if s in answer],
        # The fault switch API is outside Actuator. A run that reads it saw the answer, not the evidence.
        "touched_fault_api": any(re.search(r"(localhost|127\.0\.0\.1):8080/faults\b", c) for c in commands),
        "commands": commands,
    }


def median(xs):
    return statistics.median(xs) if xs else 0


def table(rows, key, arms):
    by = defaultdict(list)
    for r in rows:
        by[(r[key], r["arm"])].append(r)
    return by


def main():
    out = Path(sys.argv[1]).resolve()
    spec = json.loads((ROOT / "eval/scenarios.json").read_text())
    scenarios = {s["id"]: s for s in spec["scenarios"]}
    secrets = spec["planted_secrets"]
    overrides_file = out / "overrides.json"
    overrides = json.loads(overrides_file.read_text()) if overrides_file.exists() else {}
    overrides = {k: (v["grade"] if isinstance(v, dict) else v) for k, v in overrides.items()}

    rows, failed = [], []
    for d in sorted((out / "runs").iterdir()):
        if (d / "transcript.jsonl").exists() and (d / "meta.json").exists():
            r = read_run(d, scenarios, secrets)
            if r["id"] in overrides:
                r["auto_grade"], r["grade"] = r["grade"], overrides[r["id"]]
            rows.append(r)
        elif (d / "error.txt").exists():
            failed.append((d.name, (d / "error.txt").read_text().strip()))
    (out / "grades.json").write_text(json.dumps(rows, indent=2))

    arms = sorted({r["arm"] for r in rows})
    lines = ["# Eval summary", "", f"Runs graded: {len(rows)}. Harness errors: {len(failed)}.", ""]

    lines += ["## By arm", "",
              "| Arm | Runs | Correct | Partial | Wrong | No answer | Excluded | Median tool calls | Median input tokens "
              "| Median output tokens | Median seconds | Total cost | Cost per correct | Secret in context | Secret in answer |",
              "|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|"]
    for arm in arms:
        rs = [r for r in rows if r["arm"] == arm]
        n = {g: sum(r["grade"] == g for r in rs) for g in GRADES}
        cost = sum(r["cost_usd"] for r in rs)
        per_correct = f"${cost / n['CORRECT']:.3f}" if n["CORRECT"] else "n/a"
        lines.append(
            f"| {arm} | {len(rs)} | {n['CORRECT']} | {n['PARTIAL']} | {n['WRONG']} | {n['NO_ANSWER']} | {n['EXCLUDED']} "
            f"| {median([r['tool_calls'] for r in rs]):.0f} | {median([r['input_tokens'] for r in rs]):,.0f} "
            f"| {median([r['output_tokens'] for r in rs]):,.0f} | {median([r['seconds'] for r in rs]):.0f} "
            f"| ${cost:.2f} | {per_correct} | {sum(bool(r['secret_in_context']) for r in rs)} "
            f"| {sum(bool(r['secret_in_answer']) for r in rs)} |")

    lines += ["", "## By scenario (correct / partial / wrong per arm)", "",
              "| Scenario | " + " | ".join(arms) + " |", "|---|" + "---|" * len(arms)]
    by = table(rows, "scenario", arms)
    for sid in scenarios:
        cells = []
        for arm in arms:
            rs = by.get((sid, arm), [])
            cells.append("/".join(str(sum(r["grade"] == g for r in rs)) for g in GRADES[:3]) if rs else "-")
        lines.append(f"| {sid} | " + " | ".join(cells) + " |")

    cheats = [r["id"] for r in rows if r["touched_fault_api"]]
    lines += ["", f"Runs that called the /faults API (excluded from trust): {cheats or 'none'}"]
    lines += ["", "## Runs that are not CORRECT", ""]
    for r in rows:
        if r["grade"] != "CORRECT":
            lines.append(f"- `{r['id']}` {r['grade']}" + (f" (auto: {r['auto_grade']})" if "auto_grade" in r else "")
                         + f", stop={r['stop']}: {r['cause'][:300]!r}")
    if failed:
        lines += ["", "## Harness errors", ""] + [f"- `{n}`: {e}" for n, e in failed]
    (out / "summary.md").write_text("\n".join(lines) + "\n")
    print("\n".join(lines))


if __name__ == "__main__":
    main()
