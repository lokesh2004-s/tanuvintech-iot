# WebSocket API

Tanuvintech serves live updates (latest values, alarms, counts, notifications) over a single
WebSocket per browser session. This document separates what was **observed** on the reference
platform during Phase 1 from what is **designed** for Tanuvintech.

Provenance tags used below:

- **O**: observed in a controlled replay of the owner's own tenant (REA, 2026-12-09). Shapes only: keys and JSON types, never values.
- **D**: designed. Not observed; a reasonable implementation, also listed in [LEDGER.md](LEDGER.md).

Source data: [docs/discovery/ws-observed.json](discovery/ws-observed.json) (evidence ids
`ev_54d904cf6d7ad5cb…` and `ev_bc4cc018415ceab0…`).

## Endpoint and authentication

| Item | Value | Tag |
|---|---|---|
| URL | `wss://<host>/api/ws` | O |
| Connections per tab | 1, shared by every widget and badge on the page | O (one endpoint, 7 connects across 7 page loads) |
| Authentication | First client frame carries `authCmd: {cmdId, token}`; no token in the URL | O (shape) |
| Token | The same JWT used in the `X-Authorization` REST header | D (value never captured) |
| Auth failure | Server closes the socket (designed: close code 1008 "policy violation") | D |
| Token refresh | Client reconnects with a new token after a REST refresh | D |

## Frame envelope

Client to server (O):

```json
{
  "authCmd": { "cmdId": 0, "token": "<jwt>" },
  "cmds": [ { "type": "ENTITY_DATA", "cmdId": 1, "...": "..." } ]
}
```

- `authCmd` appears only in the first frame.
- `cmds` is an array, so one frame can open several subscriptions.
- `cmdId` is chosen by the client and echoed in every update, which lets one socket multiplex many subscriptions.

Server to client (O): one JSON object per update, with these common fields:

| Field | Type | Meaning |
|---|---|---|
| `cmdId` | number | Subscription the update belongs to |
| `cmdUpdateType` | string | Update kind (see the table below) |
| `errorCode` | number | 0 on success (D: non-zero codes listed below) |
| `errorMsg` | string or null | Human-readable error |

## Commands (client to server)

| `type` | Purpose | Request shape (O) |
|---|---|---|
| `ENTITY_DATA` | Paged entity query plus live latest values or time series | `{cmdId, query:{entityFilter:{type}, latestValues:[{key,type}], pageLink:{page,pageSize}}, latestCmd:{keys:[{key,type}]}}` |
| `ENTITY_COUNT` | Live count of entities that match a filter | `{cmdId, query:{entityFilter:{type, entityType}}}` |
| `ALARM_DATA` | Paged live alarm list | `{cmdId, query:{entityFilter, alarmFields:[], entityFields:[], latestValues:[], pageLink:{page,pageSize,statusList:[string],sortOrder:{key:{key,type},direction}}}}` |
| `ALARM_COUNT` | Live alarm count (Home and badge cards) | `{cmdId, query:{entityFilter, severityList:[string], statusList:[string]}}` |
| `NOTIFICATIONS` | Latest notifications for the bell menu | `{cmdId, limit, types:[]}` |
| `NOTIFICATIONS_COUNT` | Unread notification counter | `{cmdId}` |

Designed but not observed (D). These are needed for widgets on populated dashboards:

| `type` | Purpose |
|---|---|
| `ENTITY_DATA` with `tsCmd:{keys, startTs, timeWindow, interval, agg, limit}` | Time series for charts |
| `ENTITY_DATA` with `historyCmd` | Fixed-window history |
| `UNSUBSCRIBE` (per family) `{cmdId}` | Close one subscription without dropping the socket |
| `MARK_NOTIFICATIONS_AS_READ` `{cmdId, notifications:[id]}` | Bell menu read state |

## Updates (server to client)

| `cmdUpdateType` | Shape (O) |
|---|---|
| `ENTITY_DATA` | `{cmdId, data:{data:[{entityId:{entityType,id}, latest:{<SCOPE>:{<key>:{ts,value}}}, timeseries:{}, aggLatest:{}, readAttrs, readTs}], totalPages, totalElements, hasNext}, update:null, allowedEntities}` |
| `COUNT_DATA` | `{cmdId, count}` |
| `ALARM_DATA` | `{cmdId, data:{data:[], totalPages, totalElements, hasNext}, update:null, totalEntities, allowedEntities}` |
| `ALARM_COUNT_DATA` | `{cmdId, count}` |
| `NOTIFICATIONS` | `{cmdId, notifications:[], totalUnreadCount, sequenceNumber, update:null}` |
| `NOTIFICATIONS_COUNT` | `{cmdId, totalUnreadCount, sequenceNumber}` |

Notes:

- **First and later updates** (O + D): the first update carries the full page in `data`. Later updates carry only the changed rows in `update` (D: observed only as `null`, because no telemetry arrived while I was capturing).
- **Value format** (O): latest values arrive as `{ts, value}`, and `value` is a string even for numbers. `latest` is keyed by scope, for example `TIME_SERIES`. ATTRIBUTE scopes are designed (D).
- **Ordering** (O): `sequenceNumber` on notification updates lets the client drop updates that arrive out of order.

## Designed behaviour for Tanuvintech (D), implemented in M5

Everything in this section is **designed**. The reference was never observed doing it. Since M5 the fork does it,
and the tests named in the last column check it. Where the implementation departs from the original design, the
"As built" column says so and LEDGER has a `tvt_m5_*` item.

Error codes. Error frames carry `errorCode` and `errorMsg`, plus `cmdId` (v2 commands) or `subscriptionId` (v1
`ATTRIBUTES`/`TIMESERIES` commands, as in CE):

| `errorCode` | Meaning | As built | Test |
|---|---|---|---|
| 0 | OK | as designed | all |
| 1 | Bad request (unknown `type`, invalid query) | as designed. An unparsable frame is answered with `cmdId` 1 | `TvtWebSocketIT.unknownCommandIsBadRequest` |
| 2 | Unauthorized (expired token); the socket closes after this frame | the expiry is checked when a command arrives. The frame is followed by close **4401**. Subscriptions that are only receiving keep running past expiry, as in CE | `expiredTokenGetsError2AndClose4401` |
| 3 | Forbidden: the entity is outside the user's tenant or customer scope | as designed. A missing entity gets the same answer, so ids can't be probed | `TvtCrossTenantIsolationIT` (WebSocket probes) |
| 4 | Limit exceeded (subscriptions per session, or entities per query) | as designed, and also for the session limits (the error frame is followed by close 1008 with the same reason) | `subscriptionLimitAndUnsubscribeFreesSlot`, `pageSizeAboveCapIsRefused`, `sessionsPerUserLimit` |
| 5 | Internal error | as designed | - |

CE numbered these differently (2 = `INTERNAL_ERROR`, 3 = `BAD_REQUEST`, 4 = `UNAUTHORIZED`). The fork's
`SubscriptionErrorCode` uses the table above. The fork's UI shows any non-zero `errorCode` as an error, except
code 2: it skips the toast for 2 and reconnects with a fresh token (`websocket.service.ts`). Nothing else depends on
the numbers.

Limits (D), sized for 1,000 devices, 200 users and 200 dashboards on one server. Each can be changed with an env
variable (`deploy/.env.example`):

| Limit | Designed | As built |
|---|---|---|
| Sessions per user | 10 | 10 (`TVT_WS_MAX_SESSIONS_PER_USER`), for every role |
| Sessions per public customer | - | 100 (`TVT_WS_MAX_SESSIONS_PER_PUBLIC_CUSTOMER`). All anonymous viewers of a tenant's public dashboards share it |
| Subscriptions per session | 200 | 200 (`TVT_WS_MAX_SUBSCRIPTIONS_PER_SESSION`), counted by `cmdId`. Re-sending a `cmdId` updates it in place; an unsubscribe frees it |
| Entities per `ENTITY_DATA` / `ALARM_DATA` page | 100 | **1024** (`TVT_WS_MAX_ENTITIES_PER_PAGE`). The dashboard UI asks for pages of 1024 entities (entity aliases), so 100 would break ordinary widgets (`tvt_m5_ws_page_cap`) |
| Server push rate per subscription | at most 1 update per 500 ms, merged, latest value wins | **not built**. The CE engine pushes each telemetry update once (charts receive increments), and CE's per-session update rate limit stays. Merging on top would drop chart points (`tvt_m5_ws_merge`) |

Scope (D): every subscription's explicit entity filter (`singleEntity`, `entityList`) is checked against the caller's
tenant and customer before the subscription is created. Broad filters (`entityType`, queries) are resolved by the CE
entity query service inside the caller's scope. v1 `ATTRIBUTES`/`TIMESERIES` subscriptions go through the CE access
validator. Public (anonymous) sessions only see entities assigned to their tenant's public customer.

Fan-out (D): telemetry is saved, then the in-process CE subscription manager delivers it to the matching
subscriptions. There is no external broker, because the target is a single-node monolith (see ARCHITECTURE.md).

Heartbeat (D): the server pings every 30 s and drops the session (close 4500) when 90 s pass without a pong, which is
2 missed pongs after the first ping. Change it with `TB_SERVER_WS_PING_TIMEOUT`, in ms (default 90000). Test:
`serverPingsAndDropsSilentClients`, with a 3 s timeout.

Reconnect (D): exponential backoff, 1 s, 2 s, 4 s … up to 30 s (UI `websocket.service.ts`). After reconnecting, the
client re-sends its active subscriptions. The CE UI renumbers them from 1 in subscription order, so the `cmdId`s match
the earlier ones only when the subscription order is the same (`tvt_m5_ws_replay_ids`). The server accepts any
`cmdId`, including the earlier ones (`reconnectReplaysSubscriptionsWithSameCmdIds`). After close 4401 the UI refreshes
its token before reconnecting and shows no error.

Token in the URL: refused. A `?token=` query parameter closes the socket with 1008, because the token would end up in
proxy and access logs. Authentication failure closes with 1008 "Authentication failed". A socket that sends nothing is
closed after 10 s with 1008 "Authentication timeout". Change the time with `TB_SERVER_WS_AUTH_TIMEOUT_MS`.

## Tests

| What | Test |
|---|---|
| The auth frame is required, and the socket closes without it (1008); a bad token gives 1008; a token in the URL gives 1008 | `TvtWebSocketIT.firstFrameMustAuthenticate`, `badTokenClosesWith1008`, `tokenInUrlIsRefused` |
| A socket that never sends the auth frame is closed (1008) | `TvtVerificationFixesIT.silentWebSocketIsClosedAfterTheAuthTimeout` |
| `cmdId` routing works with several subscriptions on one socket, `tsCmd` and `historyCmd` included | `routesUpdatesByCmdIdForTsLatestAndHistory` |
| Tenant and customer isolation: error 3 for `singleEntity`, `entityList`, v1 `TIMESERIES`/`ATTRIBUTES`, `ALARM_DATA` and `ENTITY_COUNT`; broad subscriptions carry no victim data | `TvtCrossTenantIsolationIT` (report `target/tvt-cross-tenant-report.md`) |
| Public sessions: scoped to public entities, their own session budget | `TvtPublicShareIT.publicWebSocketIsScopedAndLimited` |
| Unsubscribing frees the slot; limits | `subscriptionLimitAndUnsubscribeFreesSlot`, `pageSizeAboveCapIsRefused`, `sessionsPerUserLimit` |
| Notifications count, push and mark-as-read | `notificationsCountAndMarkAsRead` |
| Ping and drop | `serverPingsAndDropsSilentClients` |
| Reconnect and replay | `reconnectReplaysSubscriptionsWithSameCmdIds` |
| Ingest-to-WebSocket latency | `simulator/loadtest/ws-latency.mjs`, results in OPERATIONS.md "Live update latency" |
| Merging | not built (see Limits) |
