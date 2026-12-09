# Bootscope

**A read-only MCP server that lets an AI agent diagnose a running Spring Boot application through Actuator.**

[![CI](https://github.com/nokibuzz/bootscope/actions/workflows/ci.yml/badge.svg)](https://github.com/nokibuzz/bootscope/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-blue)
![License](https://img.shields.io/badge/license-Apache--2.0-green)
[![nokibuzz/bootscope MCP server](https://glama.ai/mcp/servers/nokibuzz/bootscope/badges/score.svg)](https://glama.ai/mcp/servers/nokibuzz/bootscope)

When a Spring Boot service misbehaves, a coding agent has two bad options. It guesses from the source
code, or it runs `curl` against Actuator and puts a 400 KB thread dump into its context. Bootscope reads
Actuator for the agent. It returns a short verdict with evidence, masks secrets and never changes the
application.

```text
$ bootscope --target http://localhost:8080/actuator --call triage

Verdict: 3 finding(s). Most likely cause first: [config] Runtime override: shop.checkout.timeout-ms = "5"
from 'file:/etc/faulty-shop/overrides.properties', packaged value "2000" in application.properties.
The overridden value appears in this error: 41x WARN CheckoutService: Checkout <x> timed out after <x> ms
waiting for payment authorization | sample: …
Findings, cause before symptom:
1. [config] Runtime override: shop.checkout.timeout-ms = "5" ... | sample: Checkout 95e4dfe0 timed out
   after 5 ms waiting for payment authorization
2. [errors] 0 ERROR and 41 WARN events in the last 15 min, 1 distinct signature(s). Most frequent: 41x
   CheckoutService: Checkout <x> timed out after <x> ms waiting for payment authorization.
3. [metrics] HTTP server: 154 requests since start, avg 13 ms, recent max 181 ms, 5xx 27% -> SUSPICIOUS:
   5xx rate above 5%
Looks normal: health UP, all 7 components are UP; heap, live data after gc, gc (last 2 s), process cpu,
threads, in-flight, executors, db pool (hikari), kafka consumer polling; threads: no deadlock, no saturated
pool; migrations: all 3 flyway migrations are applied.
To confirm or get detail: config_property shop.checkout.timeout-ms; recent_errors (all groups, longer window).
(summarized from 171906 bytes of Actuator output)
```

*(Real output from the bundled `faulty-shop` demo with fault 8 on, shortened. One call, about 3.5 s with
JVM start, about 500 tokens instead of 170 KB of raw Actuator output. Under heavier traffic the raw
output grows to about 400 KB.)*

![Bootscope finds a runtime config override in the faulty-shop demo](docs/demo/bootscope.gif)

## Who it is for

- **Developers who use Claude Code, Cursor, Codex or another MCP client.** The agent can look at the
  running app, not only at the code.
- **On-call engineers** who want a fast first diagnosis from Actuator data with evidence that a human can check.
- **Teams that cannot let an agent run shell commands** against their services. Bootscope gives the
  agent a narrow, read-only, audited door instead.

Bootscope does not replace your monitoring. It reads what Actuator shows at the moment of the question.
It has no history and no alerting.

## What it does

| Question | Tool | What the agent gets |
| --- | --- | --- |
| What is wrong? (start here) | `triage` | One call: health, vital signs, threads, recent errors, migrations and config overrides, read in parallel. Findings ranked cause before symptom, what looks normal, what could not be checked, and which tool confirms the top finding |
| Which apps can I see? | `list_targets` | Each target, reachable or not, its auth method (never the secret) and exposed endpoints |
| Is the app healthy? | `health` | Overall status and the components that are not UP, with details |
| What looks wrong right now? | `metrics_snapshot` | Heap, live data after GC, GC rate (sampled over 2 s), CPU, threads, HTTP latency and 5xx rate, in-flight requests, executors, Hikari, Kafka lag per partition and poll gaps. Each line says `ok` or `SUSPICIOUS` |
| What does this metric say? | `metric` | One metric with its tags. Suggests similar names on a typo |
| Why are requests stuck? | `thread_dump_summary` | Thread states, deadlock cycles, saturated pools (cause before symptom), lock contention, repeated stacks. Saves the full dump to a local file |
| What fails? | `recent_errors` | ERROR and WARN events grouped by signature, with count, first and last time, sample and root cause |
| Where does this value come from? | `config_property` | The value, the property source that wins and the sources it shadows |
| What logs at which level? | `loggers` | Effective log levels for chosen packages |
| Is the schema up to date? | `migrations` | Applied, pending, failed and above-target Flyway or Liquibase migrations |
| Which endpoint handles this path? | `http_mappings` | Endpoints that match a path, method or controller filter |
| Do the background jobs run? | `scheduled_tasks` | Jobs, triggers and the result of the last run |
| What is deployed? | `app_info` | Version, build, git commit, Java runtime, key dependency versions from the SBOM |

All tools are read-only. Each answer has the same shape: one verdict line, evidence lines, and
references to the full data.

**Why one `triage` call matters.** In an agent loop, every tool call is one more turn, and every turn sends
the whole context again. In the eval, a turn cost 8,000 to 12,000 input tokens. An agent that needs six
calls for a first look pays for that context six times. `triage` does the first look in one call. In the
eval, the agent needed no other Bootscope call in 39 of 39 runs. See [ADR-004](docs/adr/ADR-004-triage-first.md).

**What triage connects for you.** These rules need data from two places, which an agent with `curl`
must collect and compare by hand:

- A config value that differs from the packaged `application.properties`, from an external file, an
  environment variable or a command-line argument. If that value also appears in an error, it
  becomes the top finding, with the error quoted.
- Memory that stays in use after GC, which separates a leak from normal garbage.
- A deadlock, with the cycle: which thread holds which lock, at which code line.
- A saturated pool that does the slow work, ranked above the pools that only wait for it.
- A full DB pool while no thread works in a DB call: connections held while idle, a likely leak.
- `db` DOWN in health, marked as a symptom when the DB pool is full.

## How it works

```mermaid
flowchart LR
    A[AI agent<br/>Claude Code, Cursor, Codex] -- MCP over stdio --> B
    subgraph B[Bootscope, local process]
        T[13 read-only tools<br/>triage first] --> P[Policy<br/>rate limit, disabled tools]
        P --> C[Actuator client<br/>GET only, auth from env vars]
        C --> S[Summarizers<br/>verdict + evidence]
        S --> M[Masker<br/>keys, formats, entropy]
        M --> R[Budget + fence<br/>800 tokens, bootscope-data]
        P -.-> L[(Audit log<br/>no content)]
        S -.-> D[(Full thread dump<br/>on local disk)]
    end
    C -- HTTP GET --> X[Spring Boot app<br/>/actuator/*]
```

1. The agent calls a tool, usually `triage` first.
2. Bootscope checks the policy: is the tool enabled, is the rate limit reached.
3. It sends `GET` requests to Actuator with the credentials from your environment variables.
4. A summarizer turns the raw answer into a verdict and evidence. Large raw data goes to a local file.
5. The masker removes secrets. The answer is cut to the token budget and fenced as data.
6. The audit log records the call: tool, target, arguments, outcome and size, never the content.

Design decisions: [ADR-001 standalone first](docs/adr/ADR-001-standalone-first.md),
[ADR-002 safety model](docs/adr/ADR-002-safety-model.md),
[ADR-003 tool output budget](docs/adr/ADR-003-tool-output-budget.md),
[ADR-004 triage first](docs/adr/ADR-004-triage-first.md).

## Quick start

Requirements: Java 21. Docker only for the demo.

### 1. Get Bootscope

Download `bootscope.jar` from the [latest release](https://github.com/nokibuzz/bootscope/releases/latest),
or run it with [JBang](https://www.jbang.dev/):

```bash
jbang bootscope@nokibuzz/bootscope --target http://localhost:8080/actuator
```

Or build it: `./mvnw -q package -DskipTests -DskipITs` (the jar is `bootscope-cli/target/bootscope.jar`).

Or use the container image, which the [MCP Registry](https://registry.modelcontextprotocol.io) lists as
`io.github.nokibuzz/bootscope`. Inside a container, `localhost` is the container itself, so use
`host.docker.internal` for an app on your machine:

```bash
docker run -i --rm ghcr.io/nokibuzz/bootscope:0.1.0 --target http://host.docker.internal:8080/actuator
```

### 2. Connect your agent

Claude Code:

```bash
claude mcp add bootscope -- java -jar /path/to/bootscope.jar --target http://localhost:8080/actuator
```

Any MCP client that reads a JSON config (Cursor, Claude Desktop and others):

```json
{
  "mcpServers": {
    "bootscope": {
      "command": "java",
      "args": ["-jar", "/path/to/bootscope.jar", "--config", "/path/to/bootscope.yml"]
    }
  }
}
```

`--target` takes a URL or `name=URL` and can repeat. Use `--config` for several apps, auth and policy.

### 3. Ask

> The orders service is slow since the last deploy. Find out why.

### Use it without an agent

`--call` runs one tool, prints the answer and exits. The same masking, budget and audit apply.
Use it on call, in a script, or to see exactly what an agent sees:

```bash
java -jar bootscope.jar --target http://localhost:8080/actuator --call triage
java -jar bootscope.jar --target http://localhost:8080/actuator --call config_property shop.checkout.timeout-ms
```

### Try it on the demo app

The repository has `faulty-shop`, a Spring Boot shop with PostgreSQL, Flyway and Kafka and 10 faults that
you can switch on. All data in it is synthetic.

```bash
docker compose up -d --build                        # faulty-shop + PostgreSQL + Kafka on localhost:8080
demo/faulty-shop/traffic.sh &                       # simulated customer traffic
curl -X POST localhost:8080/faults/connection-leak  # switch on a fault, then ask your agent
```

| Fault | Switch it on |
| --- | --- |
| Memory leak (unbounded cache) | `POST /faults/memory-leak` |
| Deadlock between two locks | `POST /faults/deadlock` (restart to undo) |
| Thread pool exhaustion (hung downstream call) | `POST /faults/thread-pool-exhaustion` |
| Slow Kafka consumer | `POST /faults/slow-consumer` |
| Pending Flyway migration | `SHOP_PROFILE=pending-migration docker compose up -d faulty-shop` (fresh database) |
| Hikari connection leak | `POST /faults/connection-leak` |
| Downstream health indicator DOWN | `POST /faults/downstream-down` |
| Wrong property from an unexpected source | `POST /faults/wrong-property` |
| Error storm | `POST /faults/error-storm` |
| GC pressure from allocation churn | `POST /faults/gc-pressure` |

`DELETE /faults/{name}` undoes a fault where that is possible.

## Prepare your own app

Bootscope reads only what Actuator exposes. Add `spring-boot-starter-actuator` and expose the endpoints
that you want the agent to see. Put them on a separate management port that only trusted networks reach:

```properties
management.server.port=8081
management.endpoints.web.exposure.include=health,metrics,threaddump,logfile,env,loggers,flyway,mappings,scheduledtasks,info,sbom
management.endpoint.health.show-details=always
management.endpoint.env.show-values=when-authorized   # Bootscope's user needs the role, or config_property sees ******
logging.file.name=logs/app.log          # recent_errors needs the logfile endpoint
```

A tool whose endpoint is not exposed answers that it cannot see the data. It does not guess.
`threaddump`, `env` and `logfile` contain sensitive data. Bootscope masks secrets in its answers,
but Actuator itself must still be protected.

## The spring-diagnose skill

`plugin/` is a Claude Code plugin with one skill, `spring-diagnose`. It tells the agent:

- to start with `triage`, and to answer at once when the top finding names the component and the mechanism,
- which focused tool confirms which kind of finding,
- how to write the report (suspected cause, evidence, confidence, next check).

```bash
claude --plugin-dir /path/to/bootscope/plugin
```

The skill is optional. The tools work without it, and the server instructions give the same order of work.
In the [eval](EVAL.md), the skill was as correct as the tools alone and cost 28% more, because loading
it is one more turn. Use it if you want the fixed report format.

## Configuration

A config file is optional. Without one, `--target` is enough. Full example:
[examples/bootscope.yml](examples/bootscope.yml).

```yaml
targets:
  orders:
    actuator: http://localhost:8081/actuator
    environment: dev
    auth: { type: bearer, token-env: ORDERS_ACTUATOR_TOKEN }
policy:
  max-response-tokens: 800
```

| Key | Default | Meaning |
| --- | --- | --- |
| `targets.<name>.actuator` | (required) | Base URL of the Actuator endpoints |
| `targets.<name>.environment` | none | Free label. `prod` or `production` keeps actions off for that target in every version |
| `targets.<name>.auth.type` | `none` | `none`, `bearer`, `basic` or `header` |
| `targets.<name>.auth.token-env` | | Environment variable with the bearer token |
| `targets.<name>.auth.username-env`, `password-env` | | Environment variables for basic auth |
| `targets.<name>.auth.header`, `value-env` | | Header name, and the environment variable with its value |
| `policy.actions` | `disabled` | `disabled` or `confirm`. This version has no action tools |
| `policy.mask` | | Extra key patterns (regular expressions) to mask, added to the built-in ones |
| `policy.max-response-tokens` | `800` | Token budget per tool answer, 100 to 20,000 |
| `policy.rate-limit-per-minute` | `30` | Calls per tool and target |
| `tools.disabled` | | Tools that agents cannot call |
| `audit.enabled` | `true` | Write the audit log |
| `audit.file` | `~/.bootscope/audit.jsonl` | Audit log path |
| `dump-dir` | `~/.bootscope/dumps` | Where full thread dumps go |

The config file never holds a secret. An `auth` block takes only environment variable names. Any other
key in it, for example `token:`, stops startup with an error that does not repeat the value.

## Safety

Full model: [ADR-002](docs/adr/ADR-002-safety-model.md).

- **Read-only.** The HTTP client can only send `GET`. There are no action tools.
- **No secrets in config.** Credentials come from environment variables. `list_targets` shows how a
  target authenticates, never the value. It warns when credentials would go over plain HTTP to a remote host.
- **Masking on the server**, before anything reaches the model: secret key names, known token formats,
  URL credentials and high-entropy strings. Each answer says how many values it masked.
- **Fenced output.** Target data is wrapped in `<bootscope-data>` and labeled as data, not instructions.
- **Limits and audit.** A rate limit per tool and target, a token budget per answer, and a JSON-lines
  audit log of every call without the content.

## Eval

Does Bootscope help, compared with an agent that runs `curl` against Actuator? [EVAL.md](EVAL.md) has the
method, the numbers and every failure. The story of how the eval changed the design is in
[Turns, not tokens: how an eval cut my MCP server to one call](https://dev.to/petar_nojner_944433a/turns-not-tokens-how-an-eval-cut-my-mcp-server-to-one-call-3i1j).

On 13 injected faults, 3 of them with two faults at once, 3 runs each, with Claude Sonnet 5.5:

| | curl against Actuator | Bootscope | Bootscope + skill |
| --- | --- | --- | --- |
| Correct root cause | 39 of 39 | 39 of 39 | 39 of 39 |
| Cost per correct decision | $0.074 | **$0.031** | $0.040 |
| Median wall time per run | 20 s | **10 s** | 11 s |
| Median tool calls per run | 5 | **1** | 1 |
| Input tokens, all 39 runs | 4.95 M | **1.82 M** | 1.95 M |
| Planted secret reached the model | **29 of 39 runs** | 0 | 0 |

- **Correctness.** All arms were correct. The demo faults are clear for a strong model, so this eval
  cannot show a correctness gain.
- **Cost.** Bootscope cost $0.030 to $0.033 per diagnosis in every scenario. With curl the cost grows
  with the search: from $0.041 when one health call shows the cause to $0.129 for a stalled Kafka consumer.
- **How it got there.** Before `triage`, the agent made 5 calls per diagnosis and Bootscope cost $0.046.
  Each version fixed what the transcripts of the version before showed. EVAL.md has the table.

## Limits

- stdio transport only. One Bootscope process runs per agent session.
- No action tools. A `set_log_level` tool with human confirmation is planned.
- Tested against Spring Boot 4.2 applications. Older Actuator versions may return shapes that some
  summaries do not read.
- The summaries decide what the agent sees. A summarizer bug can hide evidence that a raw read would show.
  The tests use recorded Actuator answers to reduce this risk.

## Project layout and development

```text
bootscope-core     tool logic: Actuator client, summarizers, masking, policy, audit (no Spring, no transport)
bootscope-cli      Spring Boot + Spring AI MCP server over stdio, thin @McpTool wrappers around core
demo/faulty-shop   demo service with switchable faults, for the demo, the end-to-end tests and the eval
plugin/            Claude Code plugin with the spring-diagnose skill
eval/              paired eval harness, scenarios and grader
```

```bash
./mvnw verify                          # unit tests + end-to-end tests (Testcontainers, needs Docker)
./mvnw verify -DskipITs                # unit tests only
scripts/record-fixtures.sh <scenario>  # record Actuator answers from a running faulty-shop as test fixtures
```

Built with Java 21, Spring Boot 4.2 and Spring AI 2.1 (MCP Java SDK 2.2).

## License

[Apache-2.0](LICENSE)
