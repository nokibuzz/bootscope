# ADR-004: One triage call before focused tools

- Status: accepted
- Date: 2026-12-07

## Context

The first paired eval showed that Bootscope answers were small (see [EVAL.md](../../EVAL.md), "How triage
changed the result"). But the agent still made 5 to 11 tool calls per diagnosis. An agent with `curl` made 2 to 4, because one
shell command can read several endpoints. In an agent loop, each tool call is one more turn, and each turn
sends the whole context again. In those runs, one turn cost 8,000 to 12,000 input tokens. The number of
turns, not the size of a tool answer, decided the cost.

Two faults showed the same problem from another side:

- `memory-leak`: the agent called `metric` 5 times to see if heap use stays high.
- `wrong-property`: the agent called `config_property` 3 times and guessed property names.

In both cases, the data that answers the question was already in Actuator, but no single tool read it.

## Decision

**Add a `triage` tool and make it the first call.** In one call, it reads health, the vital signs,
a thread dump, the last 15 minutes of the log, migrations and the config sources. The reads run in parallel.
The in-flight request metrics are read first and alone, so Bootscope's own requests do not count as load.

**Rank with fixed rules, not a model.** A cause ranks above a symptom. For example, a deadlock, a component
DOWN and a migration that is not applied rank above a full pool. A full pool ranks above HTTP errors. Some
rules need two areas:

- A config override whose value appears in an error sample becomes the top finding, with that error quoted.
- `db` DOWN in health, together with a full DB pool, is marked as a symptom of the pool.
- BLOCKED threads in the metrics, with a thread dump that shows no deadlock and no full pool, rank low.
- A flood of log events (100 or more in the window) ranks above a few events.

Each rule says why it moved a finding, in the text of the finding. The agent can check the reasoning.

**Say what looks normal and what could not be read.** A list of normal areas lets the agent rule out
causes without more calls. An area that could not be read is listed as "could not check", never as normal.
If no area can be read, the verdict says that this says nothing about the health of the app.

**Add two signals that the eval showed were missing:**

- Live data after GC (`jvm.gc.live.data.size` against `jvm.gc.max.data.size`). Heap use swings with
  garbage. Memory that stays in use after a collection shows a leak in one reading.
- Config overrides: values that win over a different value in the packaged `application.properties`,
  with Spring's relaxed binding (`SHOP_CHECKOUT_TIMEOUTMS` matches `shop.checkout.timeout-ms`).

**Change the guidance.** The server instructions and the `spring-diagnose` skill now say: start with
`triage`. If the top finding names the component and the mechanism, answer without more calls. Otherwise
call one focused tool, at most two.

**Put the answer to the usual follow-up into the finding.** A first version of triage still caused
follow-up calls that told the agent nothing new (see EVAL.md, "How triage changed the result"):

- A DEADLOCK finding gave only the thread names. The agent called `thread_dump_summary` for the locks and
  code lines in every deadlock run. The finding now carries the cycle: locks, holders and code lines.
- A full DB pool finding said "thread_dump_summary shows threads inside DB calls". But triage reads that
  dump in the same call. Now, if the dump shows no thread in a DB call, the finding says so. It calls
  the connections held while idle, a likely leak. It names Hikari leak detection as the next check.
- The metrics line "run thread_dump_summary" for BLOCKED threads is removed inside triage, because triage
  already read the dump. With a deadlock, the BLOCKED threads are marked as its symptom.

## Consequences

- In the eval, arm B made one Bootscope call in 39 of 39 runs. The cost per correct decision went from
  $0.046 before triage to $0.031, and the median input tokens per run from 63,617 to 46,544.
- One triage call reads 200 to 850 KB of Actuator output and returns about 250 to 650 tokens.
- A triage call takes about 2.5 s, because the GC rate needs two samples 2 s apart.
- The rules are written for common Spring Boot failures. A failure that no rule knows still shows up as a
  SUSPICIOUS line or an error group, but its rank can be wrong. The focused tools stay for that case.
- The rules were tuned on the 10 demo faults. The eval adds 3 hold-out scenarios that were not used for
  the first version. The later fixes came from transcripts that include the hold-out runs, so these
  scenarios are no longer blind (see EVAL.md, "Limits of this eval").

## Alternatives considered

- **Fewer, larger tools.** Merge `health` and `metrics_snapshot`. It saves one turn and keeps the problem.
- **A model inside Bootscope that writes the diagnosis.** It costs money per call and moves the reasoning
  out of the agent's sight. Bootscope stays Tier 0: rules only.
- **Rely on parallel tool calls in the client.** The model can request several tools in one turn, but in
  the first eval it did not do so once.
