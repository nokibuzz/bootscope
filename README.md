# Bootscope

**A read-only MCP server that gives AI coding agents safe, summarized insight into running Spring Boot apps.**

> Status: **pre-release (week 2 of 3).** All 12 v0.1 tools work over stdio against any app that exposes
> Actuator. There is no release and no eval yet. See [Roadmap](#roadmap).

When a Spring Boot service misbehaves, an agent has two bad options. It guesses from the source code, or
it runs `curl` against Actuator and pastes a 400 KB thread dump into its context. Bootscope reads Actuator
for the agent. It returns a short verdict with evidence and masks secrets. It saves large data to a local file,
and the agent opens that file only when it needs the detail.

```
Verdict: shop.checkout.timeout-ms = "5" from 'file:/etc/faulty-shop/overrides.properties'. It shadows 1 other source(s).
WINS   file:/etc/faulty-shop/overrides.properties = "5"
shadowed Config resource 'class path resource [application.properties]' ... = "2000"
```

*(Real output from the bundled `faulty-shop` demo with fault 8 on, shortened. Most answers are 70 to 300 tokens.)*

## Quick start

Requirements: Java 21 and Docker.

```bash
./mvnw -q package -DskipTests -DskipITs
docker compose up -d --build                   # faulty-shop + PostgreSQL + Kafka on localhost:8080
demo/faulty-shop/traffic.sh &                  # simulated customer traffic

claude mcp add bootscope -- java -jar "$PWD/bootscope-cli/target/bootscope.jar" --target http://localhost:8080/actuator

curl -X POST localhost:8080/faults/connection-leak   # then ask your agent why the shop is slow
```

For several apps, auth and policy, use a config file: `--config bootscope.yml`
(see [examples/bootscope.yml](examples/bootscope.yml)).

## Tools

| Tool | Reads | Returns |
| --- | --- | --- |
| `list_targets` | `/actuator` | Each target, reachable or not, its auth method (never the secret) and exposed endpoints |
| `health` | `/actuator/health` | Overall status and the components that are not UP, with details |
| `metrics_snapshot` | `/actuator/metrics/*` | Heap, GC rate (sampled over 2 s), CPU, threads, HTTP latency and 5xx rate, in-flight requests, executors, Hikari, Kafka lag per partition and poll gaps. Each line says `ok` or `SUSPICIOUS` |
| `metric` | `/actuator/metrics/{name}` | One metric with its tags for drill-down. Suggests similar names on a typo |
| `thread_dump_summary` | `/actuator/threaddump` | States, deadlock cycles, saturated pools (cause before symptom), lock contention, repeated stacks. Saves the full dump locally |
| `recent_errors` | `/actuator/logfile` (tail only) | ERROR and WARN events grouped by signature, with count, first and last time in UTC, age, sample and root cause |
| `config_property` | `/actuator/env/{name}` | The value, the property source that wins and the sources it shadows. Suggests similar names |
| `loggers` | `/actuator/loggers` | Effective log levels, all explicit ones or for chosen packages |
| `migrations` | `/actuator/flyway`, `/actuator/liquibase` | Applied, pending, failed and above-target migrations |
| `http_mappings` | `/actuator/mappings` | Endpoints that match a path, method or controller filter |
| `scheduled_tasks` | `/actuator/scheduledtasks` | Jobs, triggers, and the result of the last run |
| `app_info` | `/actuator/info`, `/actuator/sbom` | Version, build, git commit, Java runtime, key dependency versions |

## Safety

Full model: [ADR-002](docs/adr/ADR-002-safety-model.md). In short:

- **Read-only.** Bootscope only sends `GET`. There are no action tools in v0.1. Targets with
  `environment: prod` will never allow actions.
- **No secrets in config.** Auth reads environment variables. A literal secret in the config file stops startup.
- **Masking on the server**, before anything reaches the model: secret key names, known token formats,
  URL credentials and high-entropy strings. Each answer says how many values it masked.
- **Fenced output.** Target data is wrapped in `<bootscope-data>` and labeled as data, not instructions.
- **Limits and audit.** Rate limit per tool and target, a token budget per answer, and a JSON-lines audit
  log of every call (never the content).

Actuator endpoints such as `threaddump`, `env` and `logfile` are sensitive. Expose them only on a
management port or a network you trust.

## The demo app: faulty-shop

A Spring Boot shop with PostgreSQL, Flyway and Kafka, plus 10 faults you can switch on. All data is synthetic.

| # | Fault | How to start it |
| --- | --- | --- |
| 1 | Memory leak (unbounded cache) | `POST /faults/memory-leak` |
| 2 | Deadlock between two locks | `POST /faults/deadlock` (restart to undo) |
| 3 | Thread pool exhaustion (hung downstream call) | `POST /faults/thread-pool-exhaustion` |
| 4 | Slow Kafka consumer | `POST /faults/slow-consumer` |
| 5 | Pending Flyway migration | `SHOP_PROFILE=pending-migration docker compose up -d faulty-shop` (fresh database) |
| 6 | Hikari connection leak | `POST /faults/connection-leak` |
| 7 | Downstream health indicator DOWN | `POST /faults/downstream-down` |
| 8 | Wrong property from an unexpected source | `POST /faults/wrong-property` |
| 9 | Error storm | `POST /faults/error-storm` |
| 10 | GC pressure from allocation churn | `POST /faults/gc-pressure` |

`DELETE /faults/{name}` undoes a fault where that is possible.

## Architecture

```
bootscope-core     tool logic: Actuator client, summarizers, masking, policy, audit (no transport, no Spring)
bootscope-cli      Spring Boot + Spring AI MCP server over stdio; thin @McpTool wrappers around core
demo/faulty-shop   demo service with switchable faults, used for the demo, the integration tests and the eval
```

Decisions: [ADR-001 standalone first](docs/adr/ADR-001-standalone-first.md),
[ADR-002 safety model](docs/adr/ADR-002-safety-model.md).

Built with Spring Boot 4.2, Spring AI 2.1 (MCP Java SDK 2.2), Java 21.

## Development

```bash
./mvnw verify                          # unit tests + end-to-end tests (Testcontainers, needs Docker)
./mvnw verify -DskipITs                # unit tests only
scripts/record-fixtures.sh <scenario>  # re-record fixtures from a running faulty-shop
```

Unit tests run on real Actuator responses recorded from faulty-shop. The end-to-end test starts
PostgreSQL and Kafka, switches faults on, and checks what Bootscope reports.

## Roadmap

- **Week 1 (done):** walking skeleton, 4 tools, faults 2 and 3, ADR-001.
- **Week 2 (done):** all 12 v0.1 tools, YAML config, auth from environment variables, masking.
  Also rate limits, audit log, faults 1 and 4–10, Docker Compose, Testcontainers tests and ADR-002.
- **Week 3:** `spring-diagnose` skill, paired eval (`EVAL.md`), release v0.1.0 (jar, jbang), ADR-003.

## License

[Apache-2.0](LICENSE)
