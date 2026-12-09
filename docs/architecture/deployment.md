# AgentOps deployment architecture

[Project README](../../README.md) · [System design](system-design.md) · [Database design](database-design.md) · [Agent orchestration](agent-orchestration.md)

The repository defines a Compose-based local environment and a GitHub Actions workflow that can publish a backend image. There is no workflow step or manifest that deploys a running production application. Use the [README quickstart](../../README.md#getting-started) for account creation and startup commands.

## Local topology

```mermaid
flowchart LR
    subgraph host["Developer machine"]
        browser["Browser"]
        vite["Vite on host<br/>localhost:5173"]
        mcp["Local MCP client"]
        sql["Local database operator"]

        subgraph compose["Compose default network"]
            api["backend:8080<br/>Spring Boot"]
            db[("database:5432<br/>PostgreSQL 18 and pgvector")]
            prom["prometheus:9090<br/>Observability profile"]
            grafana["grafana:3000<br/>Observability profile"]
        end
    end

    chat["External OpenAI-compatible chat API"]
    gemini["External Gemini embedding API"]

    browser -->|SPA and API requests| vite
    vite -->|Host port 8080| api
    mcp -->|Host port 8080 when enabled| api
    sql -->|Host port 5433| db
    browser -->|Host port 3000 when enabled| grafana
    api -->|JDBC on container port 5432| db
    prom -->|HTTP Basic scrape on port 8080| api
    grafana -->|Prometheus API on port 9090| prom
    api -->|Chat completions| chat
    api -->|Embeddings when enabled| gemini
```

[`compose.yaml`](../../compose.yaml) names the project `agentops` and uses Compose's implicit default network (`agentops_default` with the default project name). Services address one another by service name. Host mappings bind to `127.0.0.1`; the backend listens on `0.0.0.0:8080` **inside** its container so other services on the network can reach it.

| Service | Host access (defaults) | Persistence and mounts |
| --- | --- | --- |
| `backend` | `127.0.0.1:8080` (`BACKEND_PORT`); `/mcp` uses the same port when enabled | No named application volume; records live in PostgreSQL. |
| `database` | `127.0.0.1:5433` (`POSTGRES_PORT`) maps to container `5432` | `postgres_data` at `/var/lib/postgresql`. |
| `prometheus` | No published host port; queries from Grafana use `prometheus:9090` | `prometheus_data` at `/prometheus`; read-only scrape config and password file. |
| `grafana` | `127.0.0.1:3000` (`GRAFANA_PORT`) | `grafana_data` at `/var/lib/grafana`; read-only dashboard and provisioning mounts; password file. |

The base stack runs `backend` and `database`. The `observability` profile adds Prometheus and Grafana. Enabling MCP or knowledge changes backend behavior; neither adds another local service. Named volumes persist independently of their containers.

The [backend Dockerfile](../../Dockerfile) uses a Java 25 JDK build stage and a Java 25 JRE runtime stage that runs as an unprivileged `agentops` user. The build packages with tests skipped; CI runs tests against PostgreSQL before validating the image. The [database Dockerfile](../../docker/pgvector/Dockerfile) compiles pgvector 0.8.2 from a checksum-verified source archive for PostgreSQL 18 Alpine. Installing the extension files in the image is separate from enabling `vector` in the selected database; the knowledge migration does that.

### React connectivity and host Java

[`frontend/vite.config.ts`](../../frontend/vite.config.ts) proxies `/api`, `/agent`, `/orders`, `/tickets`, and `/health` to `AGENTOPS_DEV_BACKEND_URL`, defaulting to `http://localhost:8080`. The order and ticket proxy routes pass HTML navigation back to the SPA. The [frontend HTTP client](../../frontend/src/lib/http.ts) includes cookies, obtains CSRF tokens for writes, and coalesces session refresh within the running client. If using a separate browser-facing API origin, set `VITE_API_BASE_URL` at frontend build time and allow the exact origin in `CORS_ALLOWED_ORIGINS`. With `SameSite=Strict` auth cookies, distinct origins still need to be same-site for the browser cookie flow.

The Vite server runs separately on the developer machine. `npm run build` creates static frontend files; Compose does not serve that build and CI does not publish it. A host-run Java process uses `SERVER_ADDRESS=127.0.0.1` by default and can connect to local PostgreSQL directly, or to the database container through its published port. See the [frontend guide](../../frontend/README.md) for development and build settings.

## Local monitoring and health

[`application.yml`](../../src/main/resources/application.yml) exposes only Actuator health and Prometheus. [`prometheus.yml`](../../docker/observability/prometheus.yml) scrapes `backend:8080/actuator/prometheus` every 15 seconds using the dedicated monitor account. Retention is capped by the configured seven-day time and 1 GB size limits. Grafana provisions a [Prometheus datasource](../../docker/observability/grafana/provisioning/datasources/prometheus.yml) and four [dashboards](../../docker/observability/grafana/dashboards/): Application and JVM, AI Provider, RAG and Retrieval, and Tools and Human Approval. Grafana requires its own login. See the [observability guide](../observability.md) for meters, profile startup and dashboard interpretation.

| Signal | What it covers |
| --- | --- |
| Database Compose health check | `pg_isready` reports database connection readiness. The backend waits for this health check at startup; it does not verify application tables or the vector extension. |
| `GET /health` | Public application liveness response (`UP`); no database or AI dependency check. |
| `GET /actuator/health` | Aggregate health including database connectivity, without component details; requires the dedicated monitoring credential. No custom live chat or embedding provider probe is wired into it. |
| Prometheus scrape and dashboards | Runtime measurements after scraping, including provider failures and MCP tool outcomes. Low traffic may not yield useful rates or quantiles. A successful HTTP MCP response can still carry a tool error. |

The backend has no Compose health check; Prometheus and Grafana use startup dependencies rather than readiness gates. Local metrics do not provide alert delivery, long-term storage, distributed tracing or an availability guarantee.

## Configuration and secrets

| Configuration | Source and handling |
| --- | --- |
| Local runtime | Copy [`.env.example`](../../.env.example) to the ignored `.env`. Compose interpolates the environment and passes configured values into containers. A standalone Spring Boot process can import the root `.env` as properties. |
| Database and JWT | `DB_PASSWORD` and `JWT_SECRET` are required by Compose. `JWT_SECRET` is a Base64-encoded key of at least 32 random bytes. `AUTH_COOKIE_SECURE` and `CORS_ALLOWED_ORIGINS` are backend settings; local HTTP defaults leave the Secure cookie flag off. |
| AI providers | `DEEPSEEK_API_KEY`, `DEEPSEEK_BASE_URL` and `DEEPSEEK_MODEL` configure the compatible chat endpoint; the names are retained for compatibility. The template points to OpenRouter. Without a chat key the business API remains available and chat returns 503. `KNOWLEDGE_ENABLED` requires separate `KNOWLEDGE_EMBEDDING_API_KEY` and the knowledge schema. Keep provider keys in the backend, outside frontend build settings. |
| Monitoring | `OBSERVABILITY_PASSWORD` configures the backend and is mounted as a Compose secret file for Prometheus. `GRAFANA_ADMIN_PASSWORD` is mounted separately and initializes the local Grafana store. Password rotation after Grafana initialization is managed in Grafana. |
| Repository automation | CI uses an ephemeral test database and scripted AI. GitHub repository secrets supply `SONAR_TOKEN` and, for publishing, `DOCKERHUB_USERNAME` and `DOCKERHUB_PASSWORD`. `SONAR_HOST_URL` and `DOCKERHUB_REPOSITORY` are repository variables. Opt-in live evaluation uses separate local keys and does not run on CI. |

This configuration uses local HTTP and environment injection. Compose secrets are file mounts sourced from local environment variables, not a managed secret store; local Docker administrators have access to container configuration. See [Database design](database-design.md#schema-initialization-and-upgrades) for schema setup.

## CI and image publishing

```mermaid
flowchart LR
    trigger["Push or pull request to main<br/>or manual dispatch"]
    backend["Maven verify<br/>PostgreSQL 18 and offline AI evaluation"]
    frontend["Node.js 24<br/>Frontend test, lint and build"]
    quality["Test, evaluation and coverage artifacts<br/>Optional SonarQube gate"]
    validation["Validate Compose and monitoring<br/>Build database and backend images"]
    gate{"Successful CI on a push to main?"}
    publish["Publish backend image to Docker Hub<br/>latest and sha-commit tags"]
    stop["Finish without publishing"]

    trigger --> backend --> frontend --> quality --> validation --> gate
    gate -->|Yes, with repository credentials| publish
    gate -->|No| stop
```

The [GitHub Actions workflow](../../.github/workflows/ci-cd.yml) runs the Java 25 Maven Wrapper with offline evaluation enabled. The job starts a pgvector-enabled PostgreSQL 18 service and uses a disposable `create-drop` schema. It uploads offline Markdown/JSON reports, JaCoCo and Surefire artifacts; it also builds the frontend on Node 24. SonarQube is conditional on a configured host and a non-PR `main` run, and waits for the quality gate.

Image validation checks both Compose profiles, the enabled MCP loopback mapping, Prometheus configuration via `promtool`, and dashboard JSON, then builds the database and backend images. The separate publish job runs only after a successful `main` push. It requires repository Docker Hub credentials (missing credentials fail that job) and pushes `latest` and `sha-<commit>` for the backend only. It does not start a runtime, migrate a deployed database, or publish the frontend or database image.

## Operational limits

The diagrams describe the shipped local topology. The repository does not define a production ingress or TLS configuration, managed identity or secret storage, automated backups or restore, a managed database bootstrap, a rollout and rollback strategy, or high-availability infrastructure. Those are open design decisions rather than properties of the published image.
