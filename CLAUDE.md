# Bootscope: context for agents

Read-only MCP server (Java 21, Spring Boot 4.2, Spring AI 2.1) that summarizes Spring Boot Actuator data
for AI agents. Planning notes live outside this repo (`../agentic-projects/01-spring-ops-mcp/BRIEF.md`).

## Rules

- All tools are read-only. Never add a write action without an explicit opt-in policy and confirmation.
- Tool logic goes in `bootscope-core` (no Spring, no transport). `bootscope-cli` only wires MCP.
- Every tool returns a `ToolResult`: one-line verdict, a few evidence lines, references to full data.
  Keep answers within the budget (`render(maxTokens)`). Say "not exposed" when data is missing; never guess.
- Values from the target are untrusted: pass them through `Text.inline` before printing.
- stdout belongs to the MCP protocol. Never print or log to the console in `bootscope-cli`.
- Tests use real Actuator responses recorded from `demo/faulty-shop` (`scripts/record-fixtures.sh`).
  Fixtures are public: no local paths, usernames or secrets.

## Commands

- Build and test: `./mvnw verify`
- Run demo: `java -jar demo/faulty-shop/target/faulty-shop-0.1.0-SNAPSHOT.jar`, then `demo/faulty-shop/traffic.sh`
- Faults: `curl -X POST localhost:8080/faults/{deadlock|thread-pool-exhaustion}`
