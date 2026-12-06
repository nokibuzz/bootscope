# Bootscope

**A read-only MCP server that gives AI coding agents safe, summarized insight into running Spring Boot apps.**

> Status: **week 1 walking skeleton** (pre-release). Four tools work end to end over stdio against any app
> that exposes Actuator. Not yet released; no eval numbers yet. See [Roadmap](#roadmap).

When a Spring Boot service misbehaves, an agent either guesses from source code or `curl`s Actuator and
pastes a 400 KB thread dump into its context. Bootscope reads Actuator for the agent and returns a short
verdict plus evidence, and saves the full data to a local file the agent can open if it needs it.

```
Verdict: DEADLOCK: 2 threads in 1 cycle(s), e.g. "order-reservation" <-> "price-sync".
States (29 threads): BLOCKED 7, RUNNABLE 7, TIMED_WAITING 4, WAITING 11
Deadlock 1:
  "order-reservation" BLOCKED waiting for ...InventoryService$PriceLock@62c86621 held by "price-sync" at ...InventoryService.reserve(InventoryService.java:31)
  "price-sync" BLOCKED waiting for ...InventoryService$StockLock@3a647b3 held by "order-reservation" at ...InventoryService.reprice(InventoryService.java:41)
Contention: 5 threads waiting for ...InventoryService$StockLock@3a647b3 held by "order-reservation"
Full data: ~/.bootscope/dumps/default-threaddump-20261206T004401.908Z.json
(summarized from 111696 bytes of Actuator output)
```

*(Real output against the bundled `faulty-shop` demo, shortened. The whole answer is about 330 tokens.)*

## Quick start

Requirements: Java 21.

```bash
./mvnw -q package -DskipTests

# 1. Start the demo app (port 8080) and some traffic
java -jar demo/faulty-shop/target/faulty-shop-0.1.0-SNAPSHOT.jar &
demo/faulty-shop/traffic.sh http://localhost:8080 30 &

# 2. Add Bootscope to Claude Code
claude mcp add bootscope -- java -jar "$PWD/bootscope-cli/target/bootscope.jar" --target http://localhost:8080/actuator

# 3. Break something, then ask your agent why the shop is slow
curl -X POST localhost:8080/faults/thread-pool-exhaustion   # or: /faults/deadlock (restart to undo)
```

Several apps: repeat `--target name=url`, for example `--target orders=http://localhost:8081/actuator`.

## Tools (v0.1 so far)

| Tool | Reads | Returns |
| --- | --- | --- |
| `list_targets` | `/actuator` | Each target, reachable or not, and which endpoints it exposes |
| `health` | `/actuator/health` | Overall status, components that are not UP with details (secret-looking keys masked) |
| `metrics_snapshot` | `/actuator/metrics/*` | Heap, GC, CPU, thread states, HTTP latency and 5xx rate, in-flight requests, executors, Hikari, Kafka lag; each marked `ok` or `SUSPICIOUS`; lists what the app does not expose |
| `thread_dump_summary` | `/actuator/threaddump` | States, deadlock cycles, saturated pools (cause before symptom), lock contention, repeated stacks; full dump saved locally |

All tools are read-only and carry MCP `readOnlyHint`. Every answer is fenced in `<bootscope-data>` and
labeled as data from the target, because log lines and thread names can carry prompt injection. Each answer
fits a token budget (default 800).

## Safety notes

- Bootscope only sends `GET` requests. It has no write actions yet; the one planned action
  (`set_log_level` with TTL) will need explicit opt-in and confirmation.
- `threaddump` and `env` are sensitive Actuator endpoints. Expose them only on a management port or network
  you trust.
- Full thread dumps are saved under `~/.bootscope/dumps` with owner-only permissions.
- Logs go to `~/.bootscope/bootscope.log`, never to stdout (stdout carries the MCP protocol).

## Architecture

```
bootscope-core     tool logic: Actuator client, summarizers, output budget, masking (no transport, no Spring)
bootscope-cli      Spring Boot + Spring AI MCP server over stdio; thin @McpTool wrappers around core
demo/faulty-shop   demo service with switchable faults, used for the demo and the eval
```

Decisions: [ADR-001 standalone first](docs/adr/ADR-001-standalone-first.md).

Built with Spring Boot 4.2, Spring AI 2.1 (MCP Java SDK 2.2), Java 21.

## Development

```bash
./mvnw verify                                  # unit tests run on real recorded Actuator responses
scripts/record-fixtures.sh <scenario>          # re-record fixtures from a running faulty-shop
```

## Roadmap

- **Week 1 (now):** walking skeleton, 4 tools, faults 2 (deadlock) and 3 (thread-pool exhaustion), ADR-001.
- **Week 2:** all v0.1 tools, YAML config, auth from environment variables, full masking, audit log,
  Testcontainers tests, faults 1 and 4–10, ADR-002 (safety model).
- **Week 3:** `spring-diagnose` skill, paired eval (`EVAL.md`), release v0.1.0 (jar, jbang), ADR-003.

## License

[Apache-2.0](LICENSE)
