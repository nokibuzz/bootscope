# Bootscope: context for agents

Read-only MCP server (Java 21, Spring Boot 4.2, Spring AI 2.1) that summarizes Spring Boot Actuator data
for AI agents. Planning notes live outside this repo (`../agentic-projects/01-spring-ops-mcp/BRIEF.md`).

## Rules

- All tools are read-only. Never add a write action without an explicit opt-in policy and confirmation.
- Tool logic goes in `bootscope-core` (no Spring, no transport). `bootscope-cli` only wires MCP.
- Every tool returns a `ToolResult`: one-line verdict, a few evidence lines, references to full data.
  Keep answers within the budget (`render(maxTokens)`). Say "not exposed" when data is missing; never guess.
- Values from the target are untrusted: pass them through `Text.inline` before printing. Every answer also
  passes through `Masker.scrub` in `BootscopeService.execute`. Do not bypass that pipeline.
- Secrets never go in config files. Auth takes environment variable names only (see ADR-002).
- Every "not found" answer suggests similar names (`Similar.rank`). Agents cannot guess input names.
- MCP tool descriptions follow Simplified Technical English: short sentences, active voice, no semicolons.
- stdout belongs to the MCP protocol. Never print or log to the console in `bootscope-cli`.
- Tests use real Actuator responses recorded from `demo/faulty-shop` (`scripts/record-fixtures.sh`).
  Fixtures are public: no local paths, usernames or secrets.

## Commands

- Build and test: `./mvnw verify` (end-to-end tests need Docker), `./mvnw verify -DskipITs` for unit tests only
- Demo stack: `./mvnw -q package -DskipTests -DskipITs && docker compose up -d --build`, then `demo/faulty-shop/traffic.sh`
- Faults: `curl localhost:8080/faults` lists them. `curl -X POST localhost:8080/faults/<name>` starts one.
- Probe runs and evals: give every run a fresh `LOG_DIR`. A shared log file leaks errors from earlier runs.
