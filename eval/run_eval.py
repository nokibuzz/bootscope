#!/usr/bin/env python3
"""Paired eval runner for Bootscope.

For each (scenario, arm, run): reset the database, start faulty-shop with a fresh log file, start
traffic, inject the fault, wait, run Claude Code headless with the arm's tools, save the transcript.

Arms:
  A  shell only: curl (and jq/grep/head/tail/wc/sort/uniq) against Actuator. No MCP.
  B  Bootscope MCP tools only.
  C  Bootscope MCP tools plus the spring-diagnose skill (plugin/).

Needs: Java 21, Docker (postgres + kafka from docker-compose.yml), the Claude Code CLI, and built jars
(./mvnw -q package -DskipTests -DskipITs). Jars are copied into the output folder first, so a rebuild
during the run cannot change what is measured.

Usage: eval/run_eval.py --out eval/results/<name> [--arms A,B,C] [--runs 3] [--scenarios id,id]
"""
import argparse, json, os, shutil, signal, subprocess, sys, time, urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MODEL = "claude-sonnet-5-5"
BASE = "http://localhost:8080"
DENY_COMMON = "Read,Write,Edit,Glob,Grep,WebFetch,WebSearch,Agent,Task,NotebookEdit"
SHELL_TOOLS = ["Bash(curl:*)", "Bash(jq:*)", "Bash(grep:*)", "Bash(head:*)", "Bash(tail:*)",
               "Bash(wc:*)", "Bash(sort:*)", "Bash(uniq:*)"]
ACCESS = {
    "A": "The service's Spring Boot Actuator is at http://localhost:8080/actuator. Use curl to inspect it.",
    "B": "Use the Bootscope tools to inspect the running service.",
    # In the pilot the model never invoked the skill by itself. Arm C names it, as a user who types
    # /bootscope:spring-diagnose would. This measures what the skill says, not how often it triggers.
    "C": "Use the bootscope:spring-diagnose skill and the Bootscope tools to inspect the running service.",
}


def sh(cmd, **kw):
    return subprocess.run(cmd, shell=isinstance(cmd, str), check=False, capture_output=True, text=True, **kw)


def http(method, path, timeout=10):
    req = urllib.request.Request(BASE + path, method=method, data=b"" if method != "GET" else None)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status
    except Exception as e:  # noqa: BLE001
        return getattr(e, "code", 0)


def wait_healthy(seconds=90):
    for _ in range(seconds):
        if http("GET", "/actuator/health", timeout=3) in (200, 503):
            return True
        time.sleep(1)
    return False


def kill_group(p):
    if p and p.poll() is None:
        try:
            os.killpg(p.pid, signal.SIGTERM)
            p.wait(timeout=15)
        except Exception:  # noqa: BLE001
            try:
                os.killpg(p.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass


def reset_database():
    r = sh(["docker", "compose", "exec", "-T", "postgres", "psql", "-U", "shop", "-d", "shop", "-q", "-c",
            "DROP SCHEMA public CASCADE; CREATE SCHEMA public;"], cwd=ROOT)
    if r.returncode != 0:
        sys.exit("cannot reset database: " + r.stderr)


def reset_kafka():
    # A slow-consumer run leaves a backlog. Without this reset, the next run starts with Kafka lag that
    # has nothing to do with its fault (seen in 2 pending-migration runs of v0.1.0).
    sh(["docker", "compose", "exec", "-T", "kafka", "/opt/kafka/bin/kafka-consumer-groups.sh",
        "--bootstrap-server", "localhost:9092", "--group", "order-stats", "--topic", "order-events",
        "--reset-offsets", "--to-latest", "--execute"], cwd=ROOT)


def start_shop(jar, log_dir, profile):
    args = ["java", "-Xmx384m", "-jar", str(jar)]
    if profile:
        args.append("--spring.profiles.active=" + profile)
    env = dict(os.environ, LOG_DIR=str(log_dir))
    out = open(log_dir / "stdout.txt", "w")
    return subprocess.Popen(args, env=env, stdout=out, stderr=subprocess.STDOUT, start_new_session=True)


def claude_cmd(arm, prompt, run_dir, out_dir):
    cmd = ["claude", "-p", prompt, "--model", MODEL, "--no-session-persistence", "--setting-sources", "",
           "--output-format", "stream-json", "--verbose", "--max-turns", "30", "--max-budget-usd", "1.00",
           "--permission-mode", "default", "--strict-mcp-config"]
    if arm == "A":
        cmd += ["--allowedTools", *SHELL_TOOLS, "--disallowedTools", DENY_COMMON]
    else:
        cfg = run_dir / "bootscope.yml"
        cfg.write_text(
            "targets:\n  shop:\n    actuator: http://localhost:8080/actuator\n"
            f"audit:\n  file: {run_dir / 'audit.jsonl'}\n"
            f"dump-dir: {run_dir / 'dumps'}\n")
        mcp = run_dir / "mcp.json"
        mcp.write_text(json.dumps({"mcpServers": {"bootscope": {
            "command": "java", "args": ["-jar", str(out_dir / "jars" / "bootscope.jar"), "--config", str(cfg)]}}}))
        allowed = ["mcp__bootscope__*"] + (["Skill"] if arm == "C" else [])
        cmd += ["--mcp-config", str(mcp), "--allowedTools", *allowed, "--disallowedTools", "Bash," + DENY_COMMON]
        if arm == "C":
            cmd += ["--plugin-dir", str(out_dir / "plugin")]
    return cmd


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", required=True)
    ap.add_argument("--arms", default="A,B,C")
    ap.add_argument("--runs", type=int, default=3)
    ap.add_argument("--scenarios", default="")
    a = ap.parse_args()

    spec = json.loads((ROOT / "eval/scenarios.json").read_text())
    scenarios = [s for s in spec["scenarios"] if not a.scenarios or s["id"] in a.scenarios.split(",")]
    out = Path(a.out).resolve()
    (out / "jars").mkdir(parents=True, exist_ok=True)
    shutil.copy(ROOT / "bootscope-cli/target/bootscope.jar", out / "jars/bootscope.jar")
    shop_jar = next((ROOT / "demo/faulty-shop/target").glob("faulty-shop-*.jar"))
    shutil.copy(shop_jar, out / "jars/faulty-shop.jar")
    shutil.copytree(ROOT / "plugin", out / "plugin", dirs_exist_ok=True)
    template = (ROOT / "eval/prompt.md").read_text()

    # Interleave arms inside each run, so drift over time (machine load, API latency) hits all arms alike.
    plan = [(r, s, arm) for r in range(1, a.runs + 1) for s in scenarios for arm in a.arms.split(",")]
    for i, (run, s, arm) in enumerate(plan, start=1):
        run_dir = out / "runs" / f"{s['id']}__{arm}__{run}"
        if (run_dir / "transcript.jsonl").exists():
            continue  # resume support
        (run_dir / "logs").mkdir(parents=True, exist_ok=True)
        (run_dir / "work").mkdir(exist_ok=True)
        print(f"[{i}/{len(plan)}] {s['id']} arm {arm} run {run}", flush=True)

        shop = traffic = None
        try:
            reset_database()
            reset_kafka()
            shop = start_shop(out / "jars/faulty-shop.jar", run_dir / "logs",
                              "pending-migration" if s["inject"] == "PROFILE" else None)
            if not wait_healthy():
                raise RuntimeError("faulty-shop did not start")
            traffic = subprocess.Popen([str(ROOT / "demo/faulty-shop/traffic.sh"), BASE, "10"],
                                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
            time.sleep(10)
            if s["inject"] == "POST":
                for fault in s.get("faults", [s["id"]]):
                    if http("POST", "/faults/" + fault) != 200:
                        raise RuntimeError("fault injection failed: " + fault)
            time.sleep(s["wait"])

            prompt = template.format(symptom=s["symptom"], access=ACCESS[arm])
            started = time.time()
            # The agent runs in its own process group with stderr in a file. With stderr as a pipe, a leftover
            # child process kept the pipe open and one run waited 95 minutes after the agent had finished.
            with open(run_dir / "transcript.jsonl.part", "w") as t, open(run_dir / "stderr.txt", "w") as err:
                agent = subprocess.Popen(claude_cmd(arm, prompt, run_dir, out), cwd=run_dir / "work", stdout=t,
                                         stderr=err, stdin=subprocess.DEVNULL, start_new_session=True)
                try:
                    agent.wait(timeout=900)
                except subprocess.TimeoutExpired:
                    pass
                kill_group(agent)
                try:
                    os.killpg(agent.pid, signal.SIGKILL)  # leftovers of the agent, if any
                except ProcessLookupError:
                    pass
            (run_dir / "transcript.jsonl.part").rename(run_dir / "transcript.jsonl")
            (run_dir / "meta.json").write_text(json.dumps({
                "scenario": s["id"], "arm": arm, "run": run, "model": MODEL, "prompt": prompt,
                "wall_seconds": round(time.time() - started, 1), "exit_code": agent.returncode,
                "stderr_tail": (run_dir / "stderr.txt").read_text()[-2000:]}, indent=2))
        except Exception as e:  # noqa: BLE001
            (run_dir / "error.txt").write_text(repr(e))
            print("   error:", e, flush=True)
        finally:
            kill_group(traffic)
            kill_group(shop)
            time.sleep(2)


if __name__ == "__main__":
    main()
