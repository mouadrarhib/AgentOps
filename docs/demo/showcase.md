# AgentOps visual showcase

[Project README](../../README.md) · [Engineering evidence](../evidence/README.md)

Follow a fictional Northstar Outfitters support workflow from the customer workspace through a confirmed ticket, staff triage, and local monitoring. These 15 committed captures show the local demo at specific moments; dashboard values are not benchmark results.

[Customer workspace](#1-customer-workspace) · [AI assistant and policy answers](#2-ai-assistant-and-policy-answers) · [Approval and ticket execution](#3-approval-and-ticket-execution) · [Administration and staff](#4-administration-and-staff) · [Grafana dashboards](#5-grafana-dashboards)

## 1. Customer workspace

### Sign in

The sign-in page opens the workspace for the account's role.

![AgentOps sign-in page with email and password fields](../assets/screenshots/login.png)

### Overview

The customer sees recent orders and tickets and can open the assistant from the same workspace.

![Customer overview with recent orders, recent tickets, and a shortcut to the AI assistant](../assets/screenshots/customer-dashboard.png)

### Orders

The order history shows references, statuses, and creation dates for the signed-in customer's orders.

![Customer order history with order references and status badges](../assets/screenshots/customer-orders.png)

### Support tickets

Customers can filter their ticket history by status, category, and priority, or open a new ticket from the workspace.

![Customer ticket list with status, category, and priority filters and a New ticket button](../assets/screenshots/customer-tickets.png)

## 2. AI assistant and policy answers

### Account lookup

The customer asks for recent orders and their delivery status. The assistant summarizes records returned by a backend-authorized read; the conversation sidebar lets the customer reopen earlier chats.

![Assistant reply listing the customer's recent order references and statuses](../assets/screenshots/ai-tool-calling.png)

### Grounded answer with an expanded citation

The refund question asks about the period **after issuance**. The answer cites the returns and exchanges policy for the five-to-ten-business-day bank posting window. The expanded source shows version 2, passage 3, and the supporting quote.

![Refund-processing answer with citation 1 expanded to show policy metadata and a supporting quote](../assets/screenshots/rag-citations.png)

### Abstention when evidence is insufficient

A combined return-window and refund-timing question gets a short abstention with no citation. In the current policy flow, if a required topic yields no usable passages, the assistant does not synthesize a partial policy answer.

![Assistant response saying it could not verify an answer to the combined policy question](../assets/screenshots/rag-abstention.png)

See the [knowledge guide](../knowledge-base.md#ingestion-and-retrieval) for routing, retrieval, and citation checks, and the [live Northstar observations](../evidence/ai-evaluation.md#northstar-demo-policy-routing-and-segmentation) for a measured retrieval miss.

## 3. Approval and ticket execution

### Review the proposed change

The ticket draft opens a pending **Create ticket** card with its target order and delivery category. The conversation owner can confirm or reject it; preparing the draft leaves ticket state unchanged.

![Pending Create ticket card with an order, delivery category, and Confirm and Reject buttons](../assets/screenshots/human-approval.png)

### Confirm and see the recorded result

After confirmation, the backend rechecks permissions and commits the ticket and the approval outcome together. The card shows **Executed · Ticket #16**. The same ticket appears in the staff queue below. Repeating the same approval decision returns the stored result.

![Create ticket card after confirmation showing the executed state and resulting ticket](../assets/screenshots/ticket-created.png)

See [ticket proposal and human approval](../architecture/agent-orchestration.md#5-ticket-proposal-and-human-approval) for the execution and retry boundaries.

## 4. Administration and staff

### Administrator knowledge management

The administrator can upload, replace, or delete PDF and Markdown policies. The library shows document versions and passage counts, including the sectioned returns policy at version 2 and the delivery FAQ at version 1.

![Administrator knowledge base with versioned sample policies, Replace and Delete actions, and an upload form](../assets/screenshots/admin-knowledge-base.png)

### Staff ticket management

Staff can triage tickets across customers, use the common filters or expand **Advanced filters**, and open ticket details to update status, priority, or assignment as authorized. The capture shows the queue from an administrator account, which has the staff ticket capabilities.

![Staff ticket queue with status and priority badges and a collapsed Advanced filters control](../assets/screenshots/staff-ticket-management.png)

## 5. Grafana dashboards

The local [observability profile](../observability.md) provisions four dashboards backed by Prometheus. The panels show activity in the captured demo time windows.

### Application

Prometheus target health, HTTP request activity and latency, JVM behavior, and database pool signals.

![Grafana Application dashboard with target health, HTTP, JVM, and connection pool panels](../assets/screenshots/grafana-application.png)

### AI provider

Provider request outcomes and duration, with token totals where the provider reports usage.

![Grafana AI Provider dashboard with chat and embedding activity and reported token totals](../assets/screenshots/grafana-ai-provider.png)

### Retrieval and generation

Matched and empty searches, generated and abstained answers, and query embedding and vector-search timing.

![Grafana RAG dashboard showing retrieval and answer outcomes alongside embedding and search timings](../assets/screenshots/grafana-rag.png)

### Tools and approvals

Tool activity and duration, plus proposal and approval outcomes from the demo workflow.

![Grafana Tools dashboard with tool activity panels and proposed and approved counts](../assets/screenshots/grafana-tools.png)

## Scope and follow-up

The captures illustrate individual UI states; permissions, replay behavior, and deterministic AI outcomes are documented in the [engineering evidence](../evidence/README.md). Free provider routing and retrieval thresholds can change which policy questions produce a cited answer. MCP screenshots and video recording are deferred; see the [MCP guide](../mcp.md) for the implemented interface.
