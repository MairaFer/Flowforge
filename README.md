# FlowForge

FlowForge is a low-code workflow automation platform. It includes a visual editor, published workflow versions, distributed execution, webhooks, schedules, and isolated workspaces. See [architecture](ARCHITECTURE.md), [the implementation plan](PROJECT_PLAN.md), and [known issues](KNOWN_ISSUES.md).

## Start locally

For deployment on a domain with HTTPS, see the [deployment guide](DEPLOYMENT.md).

1. Copy `.env.example` to `.env`. Set separate passwords in `FLOWFORGE_DB_PASSWORD` and `FLOWFORGE_RABBIT_PASSWORD`. Generate two different Base64-encoded 32-byte keys with `openssl rand -base64 32` or `node -p "require('node:crypto').randomBytes(32).toString('base64')"`. Set one as `FLOWFORGE_JWT_KEY` and the other as `FLOWFORGE_CREDENTIAL_KEYS` using the format `v1=<key>`.
2. Run `docker compose up --build`. Check API readiness with `curl http://localhost:8080/actuator/health/readiness`.
3. Open [FlowForge](http://localhost:4173), create an account with **Criar uma conta**, and create a workspace. The web server forwards `/api` requests to the API on the same origin.

If the interface shows **Servidor indisponível**, check API readiness at `http://localhost:8080/actuator/health/readiness`. The Vite preview serves the interface and template gallery, and sign-in depends on the API. Once the API is ready, use **Tentar novamente** to check the session.

For API clients, register with `POST /api/v1/auth/register` and a JSON body containing `email`, `displayName`, and `password` (at least 12 characters, at most 72 UTF-8 bytes). Send the returned `accessToken` as `Authorization: Bearer <token>` and create a workspace with `POST /api/v1/workspaces` and `{"name":"Operations","description":"Internal automation"}`.

`POST /api/v1/auth/login` takes an email and password. Refresh and logout are POST requests under `/api/v1/auth` and require the refresh cookie and the header `X-FlowForge-Session: 1`. Clients need HTTPS or localhost support for Secure cookies. List workspaces with `GET /api/v1/workspaces?page=0&size=25`. Read, update, or delete by appending the workspace ID and using GET, PUT, or DELETE.

## Account and sessions

Use the bearer token to read your profile with `GET /api/v1/users/me` and update it with `PUT /api/v1/users/me` and `{"displayName":"New name"}`. List sessions with `GET /api/v1/auth/sessions` and revoke one with `DELETE /api/v1/auth/sessions/{id}`. Send `currentPassword` and `newPassword` as JSON to `POST /api/v1/auth/password`. Changing your password signs you out of all sessions.

## Members and invitations

Use a bearer token with the routes below, under `/api/v1/workspaces/{workspaceId}`.

| Method and path | Operation |
| --- | --- |
| `GET /members` | Lists members using `page` and `size`. |
| `PUT /members/{memberId}` | Updates the role with a body such as `{"role":"EDITOR"}`. |
| `DELETE /members/{memberId}` | Removes a member. |
| `POST /invitations` | Creates an invitation from an `email` and `role`. Returns the invitation ID and acceptance token. |
| `GET /invitations` | Lists pending invitations using `page` and `size`, omitting acceptance tokens. |
| `DELETE /invitations/{invitationId}` | Revokes a pending invitation. |
| `POST /invitations/accept` | Accepts `{"token":"<code>"}` while signed in to the account with the invited email. |

Owners manage admins, editors and viewers. Admins manage editors and viewers. Share the workspace ID and token privately with the intended recipient. The token is returned once and expires in seven days.

## Password recovery

Send `{"email":"user@example.org"}` to `POST /api/v1/auth/password-reset/request`. Accepted responses have the same shape for registered and unregistered addresses. With Compose, open the Mailpit inbox at `http://localhost:8025`. Submit the code and the new password as `{"token":"<code>","newPassword":"<new password>"}` to `POST /api/v1/auth/password-reset/confirm`. Codes expire after 30 minutes. Resetting the password signs the user out of all sessions.

Outside Compose, set `FLOWFORGE_SMTP_HOST`, `FLOWFORGE_SMTP_PORT` and `FLOWFORGE_MAIL_FROM` for the environment. For authenticated SMTP with STARTTLS, also set `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD`, `SPRING_MAIL_PROPERTIES_MAIL_SMTP_AUTH=true`, `SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE=true` and `SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_REQUIRED=true`.

Registration allows 60 requests per IP address in each 15-minute window. Login allows 10 attempts per account and 60 per IP address in the same window. Recovery requests allow 3 per account and 30 per IP address. Confirmation allows 20 attempts per IP address. Excess attempts return HTTP 429.

## Workflows and executions

In the workspace list, use **Editar tags** to assign up to ten tags of 32 characters each. Filter by an exact tag with case-insensitive matching, and sort by most recently updated or by name. The list API accepts `tag` and `sort=NAME`, and `PUT /api/v1/workflows/{id}/tags` accepts `{"tags":["finance"]}`.

Open **Explorar templates** in a workspace to create a draft from one of six examples. The public gallery at `/templates` offers JSON downloads without signing in. The examples use sample data and generate output in the execution report. After publishing, configure the webhook or schedule listed on the template card.

**Exportar JSON** downloads a draft containing `formatVersion: 1`, `name`, `description`, `tags`, and `definition`, including node configuration. **Importar JSON** creates an inactive draft at revision 1 in the selected workspace. The equivalent API endpoints are `GET /api/v1/workflows/{id}/export` and `POST /api/v1/workspaces/{workspaceId}/workflows/import`.

Search by name or description with `q` and filter by `state` in `GET /api/v1/workspaces/{workspaceId}/workflows`. The first publication activates the workflow. Use `PUT /api/v1/workflows/{workflowId}/state` with a `state` of `ACTIVE`, `INACTIVE`, or `ARCHIVED` to manage execution availability. Unarchiving returns the workflow to `INACTIVE`. Use `POST /api/v1/workflows/{workflowId}/duplicate` with a `name` to create an inactive, unpublished copy of the draft.

For frontend development with live reload, keep the API running on `http://localhost:8080` and run `npm --prefix frontend ci` followed by `npm --prefix frontend run dev` using Node.js 22.12 or newer on the 22 release line. Open the localhost address printed by Vite. Its development proxy forwards `/api` to the API and keeps authentication on the same origin.

Sign in or create an account, choose a workspace, and create a workflow. Add nodes from the library, then drag an output to an input. Select a node to configure it. Save, validate, and publish the draft. In the execution panel, select a published trigger, enter a JSON payload, and run it.

The editor autosaves after one second without edits. Use the undo and redo buttons or `Ctrl/⌘+Z` and `Ctrl/⌘+Shift+Z` outside text fields. Open the version panel to preview published graphs and restore a version into the draft. If a save conflicts, download your local copy before reloading the server revision.

Select nodes to copy, paste or duplicate with the library buttons or `Ctrl/⌘+C`, `Ctrl/⌘+V` and `Ctrl/⌘+D`. Copies preserve the connections within the selection. The layout button places nodes in columns by dependency. The API validates the graph after a pause in editing without saving a revision.

Select at least two nodes and group them in the library panel. Use that panel to rename, select members for moving together, or ungroup. Groups are saved with drafts and published versions. Copying every member of a group creates a corresponding group in the copy.

Create a workflow with a bearer token and `POST /api/v1/workspaces/{workspaceId}/workflows`, using `{"name":"Orders"}`. Use the returned `Location` as the base path for the routes below.

| Method and path | Operation |
| --- | --- |
| `PUT /draft` | Saves `expectedRevision`, `name`, optional `description`, and a `definition` with `nodes` and `edges`. |
| `POST /validate` | Validates a definition in the request body or the saved draft if the body is omitted. |
| `POST /publish` | Publishes the revision specified by `{"expectedRevision":2}`. |
| `GET /versions` | Lists published versions. |
| `GET /versions/{version}` | Returns a published version. |
| `POST /versions/{version}/restore` | Copies a version into a new draft revision using `expectedRevision`. |
| `POST /execute` | Runs a published version using `{"version":1,"triggerId":"start","payload":{"body":{"order":42}}}`. |
| `POST /execute/async` | Enqueues the same request, returning HTTP 202 and a `Location` URL for tracking. The editor uses this route. |
| `GET /executions` | Lists executions for the workflow. |
| `GET /executions/{executionId}` | Returns an execution report. |
| `GET /executions/{executionId}/progress` | Returns the latest status per node for the current attempt. |
| `GET /executions/{executionId}/events` | Opens an authenticated SSE stream and sends the current attempt as `progress` events. |
| `GET /executions/{executionId}/timeline` | Lists node events newest first. Pass `nextBefore` as `before` to fetch the next page. |
| `POST /executions/{executionId}/cancel` | Records a cancellation request for an asynchronous execution. |
| `POST /executions/{executionId}/retry` | Queues the same published version, trigger, and payload, returning HTTP 202 with a new execution ID. |

The initial draft revision is 1. Stale draft saves return HTTP 409. See the [sample workflow definition](README.pt-BR.md#workflows-e-execuções) for a manual trigger and a JSON generator. Poll the async response's `Location` until it returns `SUCCESS`, `FAILED` or `CANCELLED`. The worker checks for cancellation before each node. Reports persist inputs and outputs. Use test data without secrets.

The editor uses SSE and falls back to polling while it reconnects. To open the stream with cURL, use `curl -N -H "Authorization: Bearer <token>" -H "Accept: text/event-stream" http://localhost:8080/api/v1/workflows/<workflowId>/executions/<executionId>/events`.

The worker schedules asynchronous runs as individual node tasks. Independent branches can run concurrently. If an expression needs another node's output or a variable it sets, connect the nodes through a path in the graph.

Set the timeout, maximum attempts, and base retry delay in the node inspector. The default is five seconds and one attempt. The fields are stored as `policy.timeoutMs`, `policy.maxAttempts`, and `policy.initialDelayMs`. Executor failures and timeouts are eligible for retry. The attempt limit includes the initial attempt.

Select a run to open its timeline. You can rerun completed, failed, or cancelled executions while their original payload is available, for up to seven days from the request. The new run links back to its source.

### Schedules

Add a schedule trigger, publish the workflow and open **Agendamentos** in the editor. Configure an interval in minutes or a daily, weekly, monthly or custom CRON schedule. Use an IANA time zone such as `America/Sao_Paulo`. CRON expressions have six fields and start with `0` in the seconds field.

Use `/api/v1/workspaces/{workspaceId}/schedules` to list, create, update and delete schedules. The trigger payload exposes `{{trigger.scheduleId}}`, `{{trigger.scheduledAt}}` and `{{trigger.timeZone}}`.

### Webhooks

Add a webhook trigger, publish the workflow and open **Webhooks**. Choose POST, PUT, or PATCH and an HTTP 200, 202, or 204 response. The token is shown at creation and rotation. Store it in the calling system.

```bash
curl -X POST "http://localhost:8080/api/v1/webhook-inbox/$FLOWFORGE_WEBHOOK_ID" \
  -H "Content-Type: application/json" \
  -H "X-FlowForge-Webhook-Token: $FLOWFORGE_WEBHOOK_TOKEN" \
  --data-binary '{"order":42}'
```

When signing is required, also send `X-FlowForge-Timestamp` in Unix seconds and `X-FlowForge-Signature` as `sha256=<hex digest>`. Compute HMAC-SHA256 with the token as the key. The message is the timestamp, a period, and the exact body bytes. The timestamp window is five minutes. An endpoint accepts up to 60 calls per minute and a JSON object up to 64 KiB. The trigger exposes the request body in `{{trigger.body}}`.

### Credentials

Workspace owners and admins can create, rename, replace, and delete API keys, bearer tokens, basic authentication, SMTP, PostgreSQL, and webhook secrets. The management API is under `/api/v1/workspaces/{workspaceId}/credentials`.

To rotate a vault key, add the new key to the comma-separated ring, for example `v1=<old>,v2=<new>`, and set `FLOWFORGE_CREDENTIAL_ACTIVE_KEY` to `v2`. Restart the API and move each credential to the active key. Keep the former key configured until all credentials that use it have been re-encrypted. Integration nodes do not yet consume the vault.

### Audit

Workspace owners and admins can open **Auditoria** to view and filter audit events. Entries show the actor, action, resource and time. Publication events include the version, and role changes include the previous and new roles.

Use `GET /api/v1/workspaces/{workspaceId}/audit` with optional `category`, `size`, and `before` parameters. Pass the returned `nextBefore` to fetch earlier events.

### Dashboard

Open **Visão geral** in a workspace to view published and draft workflow counts, execution volume and outcomes, average duration, frequently run workflows, and upcoming schedules. Owners and admins also see recent audit activity.

Choose 24 hours, 7, 30, or 90 days, or set a custom range. The API `GET /api/v1/workspaces/{workspaceId}/analytics` accepts inclusive `from` and exclusive `to` ISO 8601 timestamps and an optional `timeZone`. Rates use successful and failed runs. The time filter uses the execution request timestamp.

## Tests

Run `mvn -f backend/pom.xml verify` with JDK 21, Maven and a running Docker engine. The integration suite starts its own PostgreSQL container.

Run `mvn -f backend/pom.xml -pl core test` for graph and local execution unit tests. They use Java 21 and Maven and require no external services.

Run `npm --prefix frontend test` for the editing history and save queue regression tests.
