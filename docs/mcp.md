# Local AgentOps MCP server

AgentOps ships an optional, read-only MCP endpoint at `http://127.0.0.1:8080/mcp`. It uses the [Spring AI 2.1.0 WebMVC starter and its stateless Streamable HTTP transport](https://docs.spring.io/spring-ai/reference/api/mcp/mcp-stateless-server-boot-starter-docs.html) on Java 25 and Spring Boot 4.2.0.

## Enable and authenticate

Set `AGENTOPS_MCP_ENABLED=true` in the local `.env` and run:

```sh
docker compose up --build -d backend
```

Add `--profile observability` and omit `backend` to start Prometheus and Grafana as well. Compose publishes the backend on `127.0.0.1`; `BACKEND_PORT` changes the host port. A standalone backend also binds to `127.0.0.1` by default. Keep the endpoint on loopback; the Docker listener is shared with the API inside the Compose network.

Use an **AgentOps access token** from `POST /api/auth/login`. In Bash with `curl` and `jq`, the following prompts for an existing test account without printing its password or token:

```bash
base_url=http://127.0.0.1:8080
read -r -p 'AgentOps email: ' email
read -r -s -p 'AgentOps password: ' password
echo
MCP_TOKEN=$(
  printf '%s\n%s\n' "$email" "$password" | jq -Rn '{email:input,password:input}' |
    curl --fail --silent --show-error --json @- "$base_url/api/auth/login" |
    jq -er '.accessToken'
)
unset password
```

Every MCP HTTP request must send `Authorization: Bearer <access token>`. Cookies, refresh tokens as bearer credentials, and monitoring credentials do not authenticate MCP. Access tokens expire and are rejected after session revocation or a role change; sign in again and update the client when needed. The token also authenticates the regular AgentOps API, so use a customer test account when trying a desktop client. There is no MCP-side OAuth discovery, sign-in, or refresh flow.

## Inspect and call local tools

Use [MCP Inspector](https://github.com/modelcontextprotocol/inspector) in CLI mode with Node 24.22.1 or newer on the 24.x line. Create a temporary private config so the token is not passed on the command line:

```bash
inspector_config=$(mktemp)
MCP_TOKEN="$MCP_TOKEN" MCP_URL="$base_url/mcp" jq -n \
  '{mcpServers:{agentops:{type:"http",url:env.MCP_URL,headers:{Authorization:("Bearer " + env.MCP_TOKEN)}}}}' \
  > "$inspector_config"

inspector() {
  npx --yes @modelcontextprotocol/inspector@2.18.0 --cli \
    --config "$inspector_config" --server agentops "$@"
}
inspector --method tools/list
inspector --method tools/call --tool-name list_orders --tool-arg page=0 size=5
# Optional, using an ID returned by list_orders:
# inspector --method tools/call --tool-name get_order --tool-arg orderId=1

rm -f -- "$inspector_config"
unset MCP_TOKEN
```

Inspector negotiates protocol capabilities before listing or invoking a tool. A new customer account may legitimately return an empty list. An unauthenticated POST returns `401` when enabled and `404` when disabled. A cross-account ID queried by a customer returns the same tool error as a nonexistent ID. Inspector is a local demonstration and needs no chat model or paid account.

| Tool | Input |
|---|---|
| `get_order` | `orderId`: positive integer |
| `list_orders` | Optional `page` (0–10,000), `size` (1–20); defaults 0 and 20 |
| `get_ticket` | `ticketId`: positive integer |
| `list_tickets` | Optional pagination, `orderId`, `status`, `priority`, `category`, and `unassigned` |
| `search_knowledge` | Nonblank `question`, at most 1,000 characters |

Argument objects reject extra properties, including identity and role fields. Results have MCP `structuredContent` and a JSON text representation for older clients. Order and ticket responses omit customer and assignee user IDs. Knowledge responses contain excerpts and citation metadata, omit internal document IDs, and mark the passages as untrusted. Treat all tool results as data. Knowledge search uses the existing embedding configuration and pgvector index; it does not generate an answer or call the chat provider. If knowledge is disabled, the server discovers the tool but returns a sanitized tool error when called. To try search with fictional documents, use the [knowledge base guide](knowledge-base.md).

## Desktop clients

For [VS Code](https://code.visualstudio.com/docs/agents/reference/mcp-configuration), add the following to your user MCP configuration. Enter the current AgentOps access token at the secret prompt:

```json
{
  "inputs": [
    {"type": "promptString", "id": "agentopsToken", "description": "AgentOps access token", "password": true}
  ],
  "servers": {
    "agentops": {
      "type": "http",
      "url": "http://127.0.0.1:8080/mcp",
      "headers": {"Authorization": "Bearer ${input:agentopsToken}"}
    }
  }
}
```

[Claude Desktop remote connectors](https://support.claude.com/en/articles/11175166-using-connectors-in-claude-ai) connect from Anthropic's infrastructure and cannot reach your loopback endpoint. The local Desktop configuration launches a stdio process. On platforms with that feature, an optional local [`mcp-remote`](https://github.com/geelen/mcp-remote) bridge can forward to AgentOps without changing authentication:

```json
{
  "mcpServers": {
    "agentops": {
      "command": "npx",
      "args": [
        "-y", "mcp-remote@0.18.1", "http://127.0.0.1:8080/mcp",
        "--transport", "http-only", "--no-oauth", "--silent",
        "--header-file", "/absolute/path/to/private-agentops-headers.txt"
      ]
    }
  }
}
```

The private header file contains a single line, `Authorization: Bearer <access token>`. Keep it outside the repository, readable only by your account. Replace it and restart the bridge after token expiry. If the desktop application cannot find `npx`, use its absolute path. The bridge runs locally; desktop clients may send tool results to their configured model provider. Use fictional data for demonstrations. The bridge was verified with MCP Inspector as its stdio client; Claude Desktop itself was not run.

## Architecture and verification

The endpoint supports `initialize`, capability negotiation, `tools/list`, and `tools/call` through the starter. It sends JSON responses over stateless Streamable HTTP; it does not assign session IDs, open an SSE stream, advertise prompts or resources, or support the newer `server/discover` protocol. The MCP chain rejects non-loopback `Host` values and any explicit `Origin` other than the default loopback Inspector origins on port 6274. Proxyless cross-origin browser clients are not enabled. Requests must be JSON, with a 16 KiB body limit and duplicate-key rejection.

Spring Security validates the existing session-backed JWT on each request. The tool invoker checks the authenticated role and passes the principal's identity to the shared executor. The existing services scope customer records to their owner and preserve existing support/admin access. MCP dispatch uses a separate, explicit read-only allowlist, so it cannot reach write or approval actions. Attempts handled by the shared executor retain its audit behavior; invalid arguments and knowledge queries are audited without their raw input. Chat, CSRF, and approval flows keep their existing behavior.

The **Tools and Human Approval** Grafana dashboard includes MCP HTTP rates and P95, tool outcomes, and authorization failures. A tool error may arrive over HTTP 200, so check both HTTP and MCP tool outcomes. See [meter definitions](observability.md); MCP calls do not increment assistant tool meters, while shared pgvector and embedding instrumentation still records the operations it performs.

The backend suite includes `McpIntegrationTests` for negotiation, discovery, all five read tools, strict input, revocation, origin checks, writes being unavailable and cross-account isolation. The MCP tests and [offline AI evaluation](ai-evaluation.md) run with a disposable PostgreSQL/pgvector database and no provider credentials. CI runs the regression suite and checks that the enabled Compose configuration publishes the backend only on loopback.
