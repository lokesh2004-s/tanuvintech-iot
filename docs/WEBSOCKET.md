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

## Designed behaviour for Tanuvintech (D)

Error codes, all D:

| `errorCode` | Meaning |
|---|---|
| 0 | OK |
| 1 | Bad request (unknown `type`, invalid query) |
| 2 | Unauthorized (expired token); the socket closes after this frame |
| 3 | Forbidden: the entity is outside the user's tenant or customer scope |
| 4 | Limit exceeded (subscriptions per session, or entities per query) |
| 5 | Internal error |

Limits (D), sized for 1,000 devices, 200 users and 200 dashboards on one server:

| Limit | Value |
|---|---|
| Sessions per user | 10 |
| Subscriptions per session | 200 |
| Entities per `ENTITY_DATA` page | 100 |
| Server push rate per subscription | at most 1 update per 500 ms; updates in between are merged, latest value wins |

Fan-out (D): telemetry is saved, then an in-process event bus delivers it to the matching subscriptions. Subscriptions are indexed by entity id. There is no external broker, because the target is a single-node monolith (see ARCHITECTURE.md).

Heartbeat (D): standard WebSocket ping every 30 s. The server drops the session after 2 missed pongs.

Reconnect (D): exponential backoff (1 s, 2 s, 4 s … up to 30 s). After reconnecting, the client replays its active `cmds` using the same `cmdId`s.

## Tests

The tests will cover:

- The auth frame is required, and the socket closes without it.
- `cmdId` routing works with several subscriptions on one socket.
- Tenant isolation: a subscription to another tenant's entity returns error 3.
- Merging and rate limiting.
- Unsubscribing frees resources.
- Reconnect and replay.

These belong to milestone M5 (see the milestone plan in ARCHITECTURE.md).
