# ADR-001: Ship the standalone CLI first, the embedded starter later

- Status: accepted
- Date: 2026-12-06

## Context

Bootscope can reach a Spring Boot app's runtime state in two ways:

1. **Standalone (CLI).** A separate process that reads the app's Actuator endpoints over HTTP.
2. **Embedded (starter).** A Spring Boot starter inside the app that exposes an MCP endpoint and reads
   JVM and Spring state in-process (MXBeans, Flyway beans, Kafka AdminClient, Hikari internals).

Embedded mode can see more (heap histogram, exact consumer lag, pool internals) and needs no
Actuator exposure. But it requires a code change, a dependency upgrade and a redeploy of every app
that wants it. It also puts a new network endpoint inside production services, which raises the bar
for a security review.

The project's adoption goal is "useful in minutes, with no code change". Most Spring Boot apps
already expose `health`, `metrics` and often `threaddump` through Actuator.

## Decision

v0.1 ships **only the standalone CLI** (`bootscope-cli`), speaking MCP over stdio. All tool logic
lives in `bootscope-core`, which has no transport and no Spring dependency, so the starter in v0.2
can reuse it unchanged.

## Consequences

- Adoption is one command (`claude mcp add bootscope -- java -jar bootscope.jar --target <url>`),
  with no change to the target app.
- Bootscope can only see what Actuator exposes. Tools must say clearly when an endpoint or metric is
  missing ("not exposed by this app") instead of guessing.
- Some signals are weaker over HTTP: Kafka lag needs Micrometer Kafka metrics to be bound, and there
  is no heap histogram. These move to the v0.2 starter.
- Bootscope's own requests are visible to the target (observer effect). Example found in week 1:
  parallel metric reads showed up as busy Tomcat threads. In-flight metrics are now read first, one at
  a time.
- Actuator endpoints such as `threaddump` and `env` are sensitive. The README must tell users to
  expose them only on a management port or network they trust. Auth headers (from environment
  variables only) arrive in week 2 together with the safety model (ADR-002).

## Alternatives considered

- **Starter first.** Richer data, but slow adoption and a harder security story. Deferred to v0.2.
- **JMX instead of HTTP.** Works without Actuator web exposure, but remote JMX is often disabled and
  awkward to secure. May be added later as an optional source.
- **Wrap `curl` in a generic HTTP MCP tool.** Fast to build, but returns raw JSON, which is exactly
  the token and secret problem Bootscope exists to fix.
