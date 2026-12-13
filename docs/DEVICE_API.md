# Device API

How devices talk to Tanuvintech: MQTT and HTTP, with the device's access token. Milestone M4.

**Provenance.** The topics, paths and payloads are those of the Apache-2.0 ThingsBoard CE 4.3.1.9 transports that
the server is forked from (**R** in [LEDGER.md](LEDGER.md)). They were *not* observed on the reference tenant: no
telemetry was sent there in Phase 1 (LEDGER `unk_f1ac963e`). Everything marked **D** below is designed for
Tanuvintech. Every behaviour in this document is covered by
[`TvtDeviceApiIT`](../backend/application/src/test/java/org/tanuvintech/server/it/TvtDeviceApiIT.java) unless it says
otherwise.

| Part | Provenance |
|---|---|
| MQTT topics and payloads, HTTP paths and payloads, provisioning | R (CE reference transport, kept unchanged) |
| Access tokens stored as SHA-256 hashes; the stored hash is not a token | D (M3, [SECURITY.md §4a](SECURITY.md)) |
| Back-pressure: bounded ingest queue, MQTT auto-read off, HTTP 429 | D (M4, [ARCHITECTURE.md §6](ARCHITECTURE.md)) |
| HTTP 400 for a malformed or wrongly shaped payload (CE answered 500) | D (M4) |
| Device-credential cache lifetime 5 minutes (CE: 24 hours); revoking still takes effect at once | D (M4) |

## 1. Endpoints

| Transport | Address | Notes |
|---|---|---|
| MQTT | `mqtt://<host>:1883` | Plain MQTT, MQTT 3.1.1 and 5. Can be bound to localhost only (`TVT_MQTT_PLAIN_BIND`, D14). |
| MQTTS | `mqtts://<host>:8883` | Same certificate as the web UI ([OPERATIONS.md](OPERATIONS.md)). |
| HTTP | `https://<host>/api/v1/...` | Through nginx, TLS only in production. |

QoS 0 and 1 are supported (QoS 2 is downgraded to 1, as in CE).

## 2. Authentication

A device authenticates with its **access token**: 16–256 characters of `A-Za-z0-9 . _ ~ -`; generated tokens are 24
random alphanumerics. The token is shown once when it is set ([SECURITY.md §4a](SECURITY.md)) and stored only as a
hash, so it cannot be read back later: generate a new one if it is lost.

- **MQTT:** the token is the CONNECT **user name**. Password empty, any client id.
- **HTTP:** the token is the path segment after `/api/v1/`.

| Case | MQTT | HTTP |
|---|---|---|
| Good token | CONNACK 0 (accepted) | 200 |
| Unknown token | CONNACK `5` (not authorized) | 401 |
| No user name | CONNACK `2` (identifier rejected): CE then tries the client id as MQTT-basic credentials | — |
| The stored hash (`h1$…`) presented as a token | CONNACK `5`, as unknown | 401 |
| Token replaced ("revoked") or device deleted | open sessions are closed at once; new CONNECTs get `5` | 401 at once |

MQTT 5 clients get the matching reason codes (`0x87` not authorized, `0x85` client identifier not valid); the IT
uses MQTT 3.1.1 only.

Credentials are cached for at most 5 minutes (`CACHE_SPECS_DEVICE_CREDENTIALS_TTL`), but replacing or deleting
credentials evicts the cache entry and closes the device's sessions immediately, so revocation does not wait for the
cache.

**Tokens in URLs (D).** The HTTP device API carries the token in the path, as CE does (R), so anything that logs URLs
sees it. The nginx access log uses a redacting format (`deploy/nginx/tvt-log.conf`): `/api/v1/<token>/…`, and the
`accessToken`, `activateToken` and `resetToken` query values are replaced. The nginx *error* log still prints the request
line when the upstream fails (for example while tvt-server restarts), and a proxy or load balancer in front of nginx
logs whatever it is configured to. Prefer MQTT, where the token is in the CONNECT packet, for devices that can use it.

## 3. Telemetry

**MQTT** publish to `v1/devices/me/telemetry`. **HTTP** `POST /api/v1/{token}/telemetry` with
`Content-Type: application/json`. Three payload shapes are accepted (R):

```json
{"temperature": 21.5, "humidity": 40, "door": "open", "on": true}
```

```json
{"ts": 1765350000000, "values": {"pressure": 1013.2}}
```

```json
[{"ts": 1765349999000, "values": {"rssi": -70}}, {"ts": 1765350000000, "values": {"rssi": -65}}]
```

- Without `ts`, the server's receive time is used. `ts` is epoch milliseconds (UTC).
- Values may be numbers, strings, booleans or JSON objects; each key becomes one row in `ts_kv`.
- One row per (device, key, ts): re-sending the same `ts` for a key overwrites the value.
- Acknowledgement: MQTT QoS 1 PUBACK and HTTP 200 are sent once the message is in the ingest queue (§6), not once
  it is stored. Storage follows within the latency measured in [OPERATIONS.md](OPERATIONS.md) "Load test".

Examples:

```sh
mosquitto_pub -h iot.example.com -p 8883 --capath /etc/ssl/certs -u "$TOKEN" -q 1 \
  -t v1/devices/me/telemetry -m '{"temperature":21.5}'
curl -X POST "https://iot.example.com/api/v1/$TOKEN/telemetry" \
  -H 'Content-Type: application/json' -d '{"temperature":21.5}'
```

## 4. Attributes

| What | MQTT | HTTP |
|---|---|---|
| Publish client attributes | publish `v1/devices/me/attributes` with `{"firmware":"1.0.3"}` | `POST /api/v1/{token}/attributes` (body must be a JSON object) |
| Request client and shared attributes | subscribe `v1/devices/me/attributes/response/+`, then publish `v1/devices/me/attributes/request/{id}` with `{"clientKeys":"firmware,model","sharedKeys":"targetTemp"}`; the answer arrives on `.../response/{id}` | `GET /api/v1/{token}/attributes?clientKeys=firmware&sharedKeys=interval` |
| Shared-attribute updates pushed to the device | subscribe `v1/devices/me/attributes`; each change arrives as `{"targetTemp":24}` | long poll `GET /api/v1/{token}/attributes/updates?timeout=30000` (not in the IT) |

**Subscribe first, then request once.** The server acknowledges the subscription to `v1/devices/me/attributes` a moment before
it is active (CE design), so a change saved in that moment is not pushed. After every connect, subscribe to updates and then
request the current values.

Response to a request (R):

```json
{"client": {"firmware": "1.0.3", "model": "TVT-1"}, "shared": {"targetTemp": 22}}
```

## 5. RPC

**Server → device** (an application or rule chain calls `POST /api/rpc/twoway/{deviceId}` or `/oneway/{deviceId}`
with `{"method":"getState","params":{...},"timeout":10000}`):

| | MQTT | HTTP |
|---|---|---|
| Receive requests | subscribe `v1/devices/me/rpc/request/+`; a request arrives on `.../request/{id}` as `{"method":"getState","params":{"n":42}}` | long poll `GET /api/v1/{token}/rpc?timeout=20000`; the answer is `{"id":12,"method":"...","params":{...}}` |
| Reply (two-way only) | publish any JSON to `v1/devices/me/rpc/response/{id}` | `POST /api/v1/{token}/rpc/{id}` with any JSON |

The REST caller of `/twoway` gets the device's reply as the response body. With no reply within `timeout`, or with the
device offline, it gets 504. The older path `/api/plugins/rpc/twoway/{deviceId}` tells the two apart: 408 for no reply,
409 for an offline device. The server waits at least 5 s, also when `timeout` is shorter. Both are CE behaviour
(`TvtDeviceApiIT.mqttServerSideRpc`, `TvtVerificationFixesIT.twoWayRpcToAnOfflineDevice`).

**Device → server** (client-side RPC): publish `{"method":"getTime","params":{}}` to `v1/devices/me/rpc/request/{id}`
(HTTP: `POST /api/v1/{token}/rpc`). The message goes to the tenant's rule chain; a reply comes back on
`v1/devices/me/rpc/response/{id}` only if the rule chain sends one ("rpc call reply" node). The default root chain only
logs it. Rule-chain replies are M6 scope and not tested in M4.

## 6. Back-pressure (D)

The monolith's in-process queue is bounded (ARCHITECTURE.md §6, `org.tanuvintech.server.transport.IngestGate`):

| Setting | Default | Meaning |
|---|---|---|
| `TVT_INGEST_QUEUE_CAPACITY` | 50000 | Messages waiting in the in-process queue before the transports push back |
| `TVT_INGEST_RESUME_RATIO` | 0.8 | They resume below capacity × ratio (40,000), so the gate does not flap |
| `TVT_INGEST_RETRY_AFTER_SECONDS` | 1 | `Retry-After` on the 429 |
| `TVT_INGEST_RESUME_CHECK_MS` | 50 | How often a paused MQTT connection re-checks |

While the queue is full:

- **MQTT:** the server stops reading from device sockets (Netty auto-read off). A message already read is held in the
  session and acknowledged (PUBACK) once there is room; nothing is dropped. TCP flow control slows the device down.
  Devices should keep at most a few unacknowledged QoS 1 messages in flight. A device that pipelines more than 100
  messages into one paused connection is disconnected by the CE per-session limit (`MQTT_MSG_QUEUE_SIZE_PER_DEVICE_LIMIT`).
  A pause longer than 1.5 × the keep-alive also ends the connection, because PINGREQ waits in the same queue.
- **HTTP:** `POST /api/v1/{token}/telemetry`, `/attributes` and `/rpc` answer **429** with `Retry-After` and
  `{"status":429,"errorCode":"INGEST_QUEUE_FULL","message":"Ingest queue is full, retry later"}`, before the token is
  looked up. The device should retry after the given number of seconds. Reads, RPC replies and provisioning are not
  gated.

Messages in the queue are lost if the server crashes (at-most-once, D12).

## 7. Errors

| Answer | When |
|---|---|
| HTTP 200 | Accepted (queued) |
| HTTP 400 | Malformed JSON, a payload that is not an object or array of the shapes in §3, attributes that are not an object (D: CE answered 500) |
| HTTP 401 | Unknown, replaced or deleted token; the stored hash used as a token |
| HTTP 413 | Body over `HTTP_TRANSPORT_MAX_PAYLOAD_SIZE_LIMIT_CONFIGURATION` (64 KB for `/rpc`, 50 MB otherwise) (R, not in the IT) |
| HTTP 429 | Ingest queue full (§6); or the tenant profile's transport rate limits (`TvtOpsSecurityIT.restAndDeviceApiLimitsFromTheEnvironmentAnswer429`) |
| MQTT CONNACK 5 / 2 | Not authorized / no user name (§2) |
| MQTT disconnect | Malformed packet, payload over `NETTY_MAX_PAYLOAD_SIZE` (64 KB), invalid topic, per-session queue limit (R) |
| MQTT PUBACK with no error | MQTT 3.1.1 has no negative PUBACK: a payload the server cannot parse is logged and the connection is closed (R) |

## 8. Provisioning (D8, R)

A device can obtain its own token with the device profile's provisioning key and secret (profile "Device provisioning"
tab):

```json
{"deviceName": "pump-17", "provisionDeviceKey": "<profile key>", "provisionDeviceSecret": "<profile secret>"}
```

- **HTTP:** `POST /api/v1/provision`.
- **MQTT:** connect with user name `provision`, subscribe `/provision/response`, publish the request to `/provision/request`.

Answer: `{"credentialsType":"ACCESS_TOKEN","credentialsValue":"<token>","status":"SUCCESS"}`; with a wrong key or
secret `{"errorMsg":"Provision data was not found!","status":"NOT_FOUND"}`. The token is sent only in this answer
and stored hashed. Add `"credentialsType":"ACCESS_TOKEN","token":"<own token>"` to choose the token instead.

## 9. Not covered in M4

- The gateway API (`v1/gateway/*`, D2) and Sparkplug B: CE code, kept, not tested here.
- Protobuf payloads (device profile "Protobuf" transport type): CE code, kept, not tested here.
- CoAP, LwM2M and SNMP transports are off (M0).
- Telemetry → WebSocket → live chart (the rest of F2) is M5.
- Redacting the nginx error log (§2, "Tokens in URLs").
