# ADR-003: Tool output budget

- Status: accepted
- Date: 2026-12-07

## Context

Actuator answers are large. In the recorded faulty-shop fixtures:

| Endpoint | Raw size | About tokens (4 chars each) |
| --- | --- | --- |
| `/actuator/threaddump`, healthy app | 108 KB | 27,000 |
| `/actuator/threaddump`, pool exhaustion | 359 KB | 90,000 |
| `/actuator/sbom/application` | 181 KB | 45,000 |
| `/actuator/logfile`, after 3 minutes | 98 KB | 25,000 |
| `/actuator/loggers` | 55 KB | 14,000 |

An agent that reads these endpoints raw spends its context on data it does not need. Context is the
agent's working memory. Each extra token costs money on every later turn, and a full context makes the
agent forget earlier evidence. A large answer also gives target-controlled text more room to act as a
prompt injection.

A hard cut of the raw text is not a solution. The first 2 KB of a thread dump are usually idle JVM threads,
so the evidence that matters is often near the end.

## Decision

**Every tool answer has a token budget.** The default is 800 tokens per answer. `policy.max-response-tokens`
changes it. Bootscope estimates tokens as characters divided by 4. The estimate is rough on purpose:
it costs nothing to compute and it errs on the safe side for English and JSON.

**Summarize first, then cut.** Each tool turns the raw data into a fixed shape:

1. One verdict line. It states the finding, or says that nothing is wrong.
2. Evidence lines, most important first. Each line has a value and a label `ok` or `SUSPICIOUS`
   where that applies.
3. References to the full data. For example, the path of the saved thread dump.

`ToolResult.render` keeps the verdict and the references always. It removes evidence lines from the end
until the answer fits, and it says how many lines it removed. The agent knows that data is hidden, not missing.

**Large raw data goes to disk, not to the model.** `thread_dump_summary` writes the full dump to
`dump-dir` and returns the path. `recent_errors` reads only the last 512 KiB of the log file with an HTTP
`Range` request. It returns groups of errors, not lines.

**Each answer says how big its source was** (`summarized from N bytes of Actuator output`). The agent and
the human can see what the summary replaced.

## Consequences

- Evidence lines never push an answer above the budget. The verdict and the references always stay, so
  only a very long verdict can go above it.
- In the first paired eval (90 runs before triage, [EVAL.md](../../EVAL.md)), the largest tool output in one Bootscope run
  was 4,508 characters. With raw `curl` it was 40,066. Cost per correct decision dropped from $0.070
  to $0.046. The gain was largest for thread dumps.
- The summary decides what the agent sees. A bug in a summarizer hides evidence that a raw read would show.
  The tests run every summarizer on recorded Actuator answers for this reason.
- An agent that needs a detail that is not in the summary must ask a focused tool (`metric`, `config_property`)
  or open the reference file. In a sandbox without file access, the reference file is not available.
- The 4-characters-per-token estimate is wrong for some text, for example long hex strings. The budget is
  a guard against floods, not an exact limit.

## Alternatives considered

- **Raw pass-through with truncation.** Simple, but it cuts the evidence that is often at the end.
- **Pagination (`page=2`).** It moves the cost to more tool calls and does not help the agent find the
  important part.
- **Budget per session instead of per answer.** Harder to explain, and one large answer could still
  fill the context.
