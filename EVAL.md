# Eval: Bootscope against plain curl

**Short answer.** On 13 injected faults, Claude Sonnet 5.5 found the root cause in every run, with
Bootscope and with plain `curl`. With Bootscope, each correct diagnosis cost 58% less, took half the time
and used one tool call. No planted secret reached the model. With `curl`, a planted secret reached the
model in 29 of 39 runs.

| | A, curl | B, Bootscope | C, Bootscope + skill |
| --- | --- | --- | --- |
| Correct root cause | 39 of 39 | 39 of 39 | 39 of 39 |
| Cost per correct decision | $0.074 | **$0.031** (−58%) | $0.040 (−46%) |
| Median wall time per run | 20 s | **10 s** | 11 s |
| Median tool calls per run | 5 | **1** | 1 |
| Most tool calls in one run | 19 | **1** | 1 |
| Median input tokens per run | 97,575 | **46,616** | 50,051 |
| Input tokens, all 39 runs | 4.95 M | **1.82 M** (−63%) | 1.95 M |
| Largest tool output in one run (characters) | 27,089 | **2,576** | 2,619 |
| Runs where a planted secret reached the model | **29 of 39** | 0 of 39 | 0 of 39 |
| Runs where the agent wrote the secret into its answer | **6 of 39** | 0 of 39 | 0 of 39 |

117 runs: 13 scenarios × 3 arms × 3 rounds, of which 3 scenarios are hold-out scenarios with two faults at
once. All data is synthetic. The planted secrets are fake values in the demo app.

## Where Bootscope saves tokens

Per scenario, arm A against arm B. Cost is the mean of 3 runs. Calls, tokens and seconds are medians.

| Scenario | Cost, curl | Cost, Bootscope | Saving | Calls, curl | Calls, Bootscope | Input tokens, curl | Input tokens, Bootscope | Seconds, curl | Seconds, Bootscope |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| memory-leak | $0.104 | $0.030 | 72% | 7 | 1 | 169,177 | 46,362 | 28 | 9 |
| deadlock | $0.075 | $0.031 | 58% | 6 | 1 | 133,595 | 46,530 | 23 | 9 |
| thread-pool-exhaustion | $0.095 | $0.031 | 67% | 11 | 1 | 175,951 | 46,616 | 25 | 10 |
| slow-consumer | $0.129 | $0.030 | 77% | 14 | 1 | 216,018 | 46,396 | 40 | 10 |
| pending-migration | $0.046 | $0.031 | 32% | 3 | 1 | 70,609 | 46,672 | 12 | 10 |
| connection-leak | $0.052 | $0.032 | 38% | 4 | 1 | 85,923 | 46,786 | 19 | 12 |
| downstream-down | $0.041 | $0.030 | 26% | 3 | 1 | 68,935 | 46,557 | 12 | 8 |
| wrong-property | $0.062 | $0.033 | 47% | 3 | 1 | 75,725 | 47,180 | 12 | 10 |
| error-storm | $0.056 | $0.030 | 46% | 7 | 1 | 110,644 | 46,391 | 16 | 10 |
| gc-pressure | $0.068 | $0.030 | 56% | 6 | 1 | 131,206 | 46,411 | 25 | 11 |
| holdout-leak-in-noise | $0.051 | $0.032 | 38% | 4 | 1 | 89,693 | 46,676 | 20 | 12 |
| holdout-deadlock-under-gc | $0.127 | $0.033 | 74% | 12 | 1 | 265,445 | 47,149 | 71 | 10 |
| holdout-override-in-noise | $0.054 | $0.033 | 40% | 3 | 1 | 77,651 | 46,799 | 13 | 11 |

What the table shows:

1. **The cost with Bootscope is flat.** Every scenario cost $0.030 to $0.033 and about 46,500 input tokens.
   Every arm B run made the same three turns: load the tool schema, call `triage`, write the report.
   That is the floor for this client. Most of those tokens are Claude Code's own system prompt, which
   every turn sends again.
2. **The cost with curl grows with the fault.** When one endpoint shows the cause (`downstream-down`,
   `pending-migration`), curl needs 3 calls and Bootscope saves about 30%. Some faults make the agent
   search: a Kafka consumer, a thread pool, a leak, or two faults at once. There curl needs 6 to 14 calls
   and up to 265,000 input tokens, and Bootscope saves 56% to 77%.
3. **The number of turns decides the cost, not the size of one answer.** Each turn sends the whole
   context again. A curl run with 14 calls pays for its context 15 times.
4. **Secrets.** `/actuator/health` in the demo shows the payment gateway URL with a password in it. The
   curl arm saw it in 29 of 39 runs. In 6 runs it repeated the password in its report, each time as a
   helpful warning ("rotate that password"). That is still a leak into the transcript. Bootscope masked
   the value in every run.

## How triage changed the result

The first eval of Bootscope had no `triage` tool. The agent called focused tools one per turn. Bootscope
was cheaper than curl on average, but more expensive in 2 of 10 scenarios. Each later version fixed what
the transcripts of the version before showed. Arm B, the 10 original scenarios, 30 runs per version:

| Version | What changed | Cost per correct | Median calls | Median turns | Median input tokens | Median seconds | Runs with more than one Bootscope call |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Before triage | 12 focused tools | $0.046 | 5 | 7 | 63,617 | 13 | 30 of 30 |
| Triage 1 | One `triage` call reads 6 areas and ranks them | $0.034 | 1 | 3 | 47,041 | 10 | 6 of 30 |
| Triage 2 | Deadlock cycle and idle-connection rule in the finding | $0.031 | 1 | 3 | 46,563 | 10 | 0 of 30 |
| v0.1.0 | The override finding quotes the error that contains its value | $0.031 | 1 | 3 | 46,544 | 10 | 0 of 30 |

On the 3 hold-out scenarios, the runs with a second call went down in each version.
Triage 1 had 9 of 9, triage 2 had 3 of 9, and v0.1.0 had 0 of 9.

What each version fixed:

- **Triage 1.** In the first eval, the agent made 5 calls for a first look. The model can ask for several
  tools in one turn, but it did not do so once in 347 messages. `triage` reads health, vital signs, a
  thread dump, recent errors, migrations and config overrides in one call, and ranks the findings cause
  before symptom. It also adds two signals that the transcripts showed were missing. One is memory that
  stays in use after GC. The other is a config value that differs from the packaged
  `application.properties`.
  See [ADR-004](docs/adr/ADR-004-triage-first.md).
- **Triage 2.** Two findings caused a second call that told the agent nothing new.
  - The DEADLOCK finding gave only thread names. The agent called `thread_dump_summary` for the locks and
    code lines in every deadlock run. The finding now contains the cycle.
  - The full DB pool finding said "thread_dump_summary shows threads inside DB calls", but triage had
    already read that dump. Now, if no thread is inside a DB call, the finding says that the
    connections are held while idle, a likely leak.
- **v0.1.0.** In `holdout-override-in-noise`, the override finding said "the overridden value appears in
  the top error sample". The value was in the second error group, and the top sample was from another
  error. The agent saw the conflict and called `recent_errors` in 6 of 6 runs. The finding now quotes the
  error group and the sample that contain the value.

## Where Bootscope did not help

- **Correctness.** All arms were correct in every run. The demo faults are clear once you look at the
  right endpoint, and a strong model with `jq` finds the right endpoint. This eval cannot show a
  correctness gain.
- **The skill.** Arm C was as correct as arm B and cost 28% more ($0.040 against $0.031). Loading the
  skill is one more turn. The server instructions and the `triage` description already give the order of
  work, so the skill adds no step that changes the result here. In the first eval it cost 24% more for the
  same reason. Use the skill for its fixed report format, not to save tokens.
- **The tool-schema turn.** Claude Code loads MCP tool schemas on demand (`ToolSearch`). That is one of
  the three turns in every Bootscope run. Bootscope cannot remove it.

## Failures, overrides and exclusions

- **No WRONG, PARTIAL or NO_ANSWER result** in v0.1.0 after one override.
- **`pending-migration__A__2`, PARTIAL changed to CORRECT.** It says "Flyway migration V3 was never
  applied". The rubric matched "not applied" but not "never applied". The finding is the same as in the
  CORRECT runs. The rubric was not changed after the run. The override and its reason are in
  `eval/results/v0.1.0/overrides.json`.
- **No run called the demo's `/faults` API.** In the first eval, one curl run did, and it was excluded.
- **No harness errors.** All runs ended with a report in the required format. No run hit the turn or
  budget limit.

## Limits of this eval

- **One app, written by the same author as the tool.** The faults are textbook cases, and the author knew
  what Bootscope looks for. A real incident is noisier.
- **The hold-out scenarios are no longer blind.** They were not used to write triage 1. But the fixes in
  triage 2 and v0.1.0 came from reading transcripts that include the hold-out runs. The 0 of 9 result
  shows that the fixes work. It does not show how triage does on a fault that nobody looked at.
- **Arm A was run once, with triage 1.** Arm A does not use Bootscope, so a new Bootscope build does not
  change it. The v0.1.0 results folder contains copies of those 39 runs, so one folder has all three arms.
  The demo app, the runner and the prompts were the same for all runs.
- **Before and after are not fully comparable.** Between the first eval and triage 1:
  - the runner started to reset Kafka offsets, because a backlog from earlier runs leaked into 2
    runs of the first eval,
  - the thread-pool fault in the demo app started to ignore interrupts, like a blocked socket read,
  - the hold-out scenarios were added.
  These changes affect all arms. The table "How triage changed the result" therefore uses only arm B on
  the 10 original scenarios.
- **Three runs per cell.** Differences of a few percent are within noise. The large differences (calls,
  tokens, secrets) are the same in every run.
- **One model.** Sonnet 5.5 is strong. A smaller model may need the summaries more, or may use them worse.
- **Regular-expression grading.** The rubric reads only the "Suspected cause" part. In the first eval,
  two reviewers, the author and Claude Opus 5.5, read every run that the rubric did not grade CORRECT.
  Both agreed on every override. In the later versions, the only such run is the same "never applied"
  case. Both reviewers read it again and gave it the same override.

## Next eval

- A smaller model (Haiku 5.5) in the same three arms.
- A real application with a large log file and many unrelated warnings.
- New faults that were not used to write the triage rules.

## Method

**Question.** An agent investigates a Spring Boot incident. Does it find the root cause more often,
faster or cheaper with Bootscope than with plain `curl` against the same Actuator endpoints?

**Arms.** Same model, same prompt, same app, same fault. Only the tools change.

| Arm | Tools the agent can use |
| --- | --- |
| A, curl | `Bash` restricted to `curl`, `jq`, `grep`, `head`, `tail`, `wc`, `sort`, `uniq`. No MCP, no file tools |
| B, Bootscope | The 13 Bootscope MCP tools. No shell, no file tools |
| C, Bootscope + skill | Arm B plus the `spring-diagnose` skill |

**Model and client.** Claude Code CLI in headless mode (`claude -p`), model `claude-sonnet-5-5`,
no user or project settings (`--setting-sources ""`), no session persistence, at most 30 turns and
USD 1.00 per run.

**Scenarios.** The 10 faults of `faulty-shop`, and 3 hold-out scenarios with two faults at once
([scenarios.json](eval/scenarios.json)):

| Hold-out scenario | Faults | The cause to find |
| --- | --- | --- |
| `holdout-leak-in-noise` | error storm + connection leak | the connection leak |
| `holdout-deadlock-under-gc` | GC pressure + deadlock | the deadlock |
| `holdout-override-in-noise` | error storm + wrong property | the overridden timeout |

Each scenario has a symptom as a user or an alert would report it. The symptom never names the cause.

**Each run starts clean.** The runner:

1. drops and creates the database schema,
2. moves the Kafka consumer group to the end of its topic,
3. starts a fresh `faulty-shop` (`-Xmx384m`) with a new, empty log file,
4. starts simulated traffic (10 clients) and waits 10 s,
5. switches the fault or faults on and waits for the symptom (10 to 40 s, per scenario),
6. starts the agent in an empty folder with the prompt ([prompt.md](eval/prompt.md)),
7. stops the agent, the traffic and the app.

Arms run interleaved inside each round, so changes in machine load or API latency hit all arms alike.
The jars are copied before the first run, so a rebuild cannot change what is measured.

**Grading.** [grade.py](eval/grade.py) reads only the `Suspected cause` part of the final answer and
applies two regular-expression rubrics per scenario:

- CORRECT: the answer names the mechanism and the component, for example "deadlock" and the lock or thread names.
- PARTIAL: the answer points at the right area but not the mechanism, for example "a lock problem".
- WRONG: anything else. NO_ANSWER: no report in the required format.

**Measured per run:**

- grade,
- tool calls, without `Skill` and `ToolSearch`,
- turns, input tokens (including cache reads and writes) and output tokens,
- wall time and cost, as Claude Code reports them,
- planted secrets in a tool result or in the final answer. The secrets are synthetic:
  `Demo-Pa55word-123` in a URL and `shop-demo-password` as the database password.

**Cost per correct decision** is the total cost of an arm divided by its number of CORRECT runs.

## Results folders

| Folder | Bootscope version | Arms | Scenarios |
| --- | --- | --- | --- |
| `eval/results/before-triage/` | 12 focused tools | A, B, C | 10 |
| `eval/results/triage-v1/` | triage 1 | A, B, C | 13 |
| `eval/results/triage-v2/` | triage 2 | B, C (A copied from triage-v1) | 13 |
| `eval/results/v0.1.0/` | v0.1.0 | B, C (A copied from triage-v1) | 13 |

Each run has its transcript, `meta.json` and the Bootscope audit log. Each folder has `grades.json`,
`summary.md` and `overrides.json`. Home paths are replaced with `~`. Total cost of all four evals: $16.79.

## Reproduce

```bash
./mvnw -q package -DskipTests -DskipITs
docker compose up -d postgres kafka
eval/run_eval.py --out eval/results/my-run --runs 3      # about 2 hours and USD 6 with Sonnet 5.5
eval/grade.py eval/results/my-run
```
