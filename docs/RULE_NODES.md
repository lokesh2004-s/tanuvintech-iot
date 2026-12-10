# Rule nodes (M6)

Tanuvintech keeps a subset of the CE 4.3 rule engine: the nodes listed as IN in
[ARCHITECTURE.md §7](ARCHITECTURE.md), and nothing else. This page lists each node with its configuration, the
connections (relation types) it emits, and an example. The node code is CE 4.3.1.9 (R); the subset and the checks
around it are Tanuvintech code (`org.tanuvintech.common.rule.TvtRuleNodeScope`).

Tests: `TvtRuleNodeScopeTest` (unit), `TvtRuleNodeSubsetIT` (palette, save refusals, script limits),
`TvtAlarmLifecycleIT` and `TvtNotificationsIT` (the alarm chain at runtime), `f3-alarm-notification.spec.ts` (browser).

## How the subset is enforced

| Where | What happens to a node outside the subset |
|---|---|
| Palette (`GET /api/components`, `/api/component/{class}`) | Not registered at start-up: not offered, its descriptor answers 404. |
| Save (`POST /api/ruleChain/metadata`, import) | 400 *"Rule node type X is not available in Tanuvintech"*; nothing in the chain is changed. |
| Runtime | A node already stored in the database (from an older import) is not started; a warning is logged and messages routed to it are dropped. |
| Scripts | `scriptLang: "JS"` (or an old config with no `scriptLang`) is refused on save, in *Test script* and when the engine starts the node: *"JavaScript is disabled: use TBEL"*. |
| Send email node | Only with the platform mail server (`useSystemSmtpSettings: true`); an SMTP server in the node is refused. |

### Not available

* **OUT (§7)**: AI request, AWS Lambda / SNS / SQS, Google Pub/Sub, Azure IoT Hub, Kafka, RabbitMQ, send SMS (Twilio
  and others), Slack, push to edge, push to cloud, save to custom (Cassandra) table. Report generation, integration
  downlink and entity-group nodes are PE-only and do not exist in the CE base.
* **Hidden (not in the §7 list)**: assign to / unassign from customer, copy to entity view, delay (deprecated),
  check relation, message type filter and entity type filter (use the *switch* nodes), GPS geofencing filter and
  action, fetch device credentials, customer details, tenant details, related device attributes, device profile
  (use alarm rules, M7), REST call reply, synchronization start / end (deprecated), split array msg. They can be added
  later by listing them in `TvtRuleNodeScope.IN` and in this page, with tests.

## Scripts: TBEL only

Script nodes (script filter, switch, script transformation, log, generator, and the create and clear alarm details
builders) run **TBEL**, a sandboxed expression language with a Java-like syntax, executed in the server. JavaScript
needs a separate JS executor service, which a monolith does not run. It is off by default and the UI does not offer it.

| Setting | Default | Meaning |
|---|---|---|
| `TVT_SCRIPTS_JS_ENABLED` | `false` | `true` lets the server accept JavaScript again (the UI build still hides the choice). Not supported. |
| `TVT_SCRIPT_TIMEOUT_MS` | `500` | Time limit for one script invocation. Over it, the message goes to *Failure* with a timeout error. |
| `TVT_SCRIPT_MAX_MEMORY_MB` | `8` | Memory one invocation may allocate (strings, lists, maps). Over it: *"Script memory overflow!"*. |
| `TVT_SCRIPT_MAX_ERRORS` | `3` | Errors in a row (timeouts, overflows) before the script is blocked until the node is saved again. |

Inside a script, `msg` is the message body (a map), `metadata` the metadata (string values), `msgType` the type.

```
// script filter (True / False): temperature over 30
return msg.temperature != null && msg.temperature > 30;

// script transformation: Fahrenheit to Celsius, keep the rest
msg.temperatureC = (msg.temperatureF - 32) * 5 / 9;
return {msg: msg, metadata: metadata, msgType: msgType};

// switch: route by level, may return several connection names
if (msg.level > 90) { return ['critical', 'log']; }
return ['normal'];
```

## Message types (connection names out of *message type switch*)

`Post telemetry`, `Post attributes`, `RPC Request from Device`, `RPC Request to Device`, `Connect Event`,
`Disconnect Event`, `Activity Event`, `Inactivity Event`, `Entity Created`, `Entity Updated`, `Entity Deleted`,
`Entity Assigned`, `Entity Unassigned`, `Attributes Updated`, `Attributes Deleted`, `Alarm Acknowledged`,
`Alarm Cleared`, `Timeseries Updated`, `Timeseries Deleted`, `Other`.

Most nodes emit **Success** and **Failure**; the table says when a node emits others.

## Filter

| Node (class) | Configuration | Emits | Example |
|---|---|---|---|
| message type switch (`TbMsgTypeSwitchNode`) | none | one connection per message type (above) | the root chain's first node |
| script (`TbJsFilterNode`) | `scriptLang` (`TBEL`), `tbelScript` | True, False, Failure | `return msg.temperature > 30;` |
| switch (`TbJsSwitchNode`) | `scriptLang`, `tbelScript` returning a list of connection names | the names returned, Failure | see Scripts |
| check fields presence (`TbCheckMessageNode`) | `messageNames[]`, `metadataNames[]`, `checkAllKeys` (all vs any) | True, False | only `temperature` readings: `messageNames: ["temperature"]` |
| device profile switch (`TbDeviceTypeSwitchNode`) | none | the device profile name, Failure | `thermostat` → heating chain |
| asset profile switch (`TbAssetTypeSwitchNode`) | none | the asset profile name, Failure | `building` |
| entity type switch (`TbOriginatorTypeSwitchNode`) | none | `Device`, `Asset`, `Customer`, `Tenant`, `Entity View`, `Alarm`, `User`, … | |
| alarm status filter (`TbCheckAlarmStatusNode`) | `alarmStatusList[]` (`ACTIVE_UNACK`, `ACTIVE_ACK`, `CLEARED_UNACK`, `CLEARED_ACK`) | True, False | after *create alarm*, only new unacknowledged ones |

## Enrichment

| Node | Configuration | Emits | Example |
|---|---|---|---|
| originator attributes (`TbGetAttributesNode`) | `clientAttributeNames[]`, `sharedAttributeNames[]`, `serverAttributeNames[]`, `latestTsKeyNames[]`, `tellFailureIfAbsent`, `getLatestValueWithTs`, `fetchTo` (`METADATA`/`DATA`) | Success, Failure | add server attribute `threshold` to metadata, compare in a script |
| originator fields (`TbGetOriginatorFieldsNode`) | `dataMapping` (field → key), `ignoreNullStrings`, `fetchTo` | Success, Failure | `name` → `deviceName`, `type` → `deviceType` |
| originator telemetry (`TbGetTelemetryNode`) | `latestTsKeyNames[]`, `startInterval`/`endInterval` + units (or patterns), `fetchMode` (`FIRST`/`LAST`/`ALL`), `orderBy`, `aggregation`, `limit` | Success, Failure | last hour of `temperature` for an average |
| customer attributes (`TbGetCustomerAttributeNode`) | `dataToFetch` (`ATTRIBUTES`/`LATEST_TELEMETRY`), `dataMapping`, `fetchTo` | Success, Failure | the customer's `alertEmail` |
| related entity data (`TbGetRelatedAttributeNode`) | `relationsQuery` (direction, max level, filters), `dataToFetch` (attributes, telemetry or fields), `dataMapping`, `fetchTo` | Success, Failure | the building asset's `address` for a sensor |
| tenant attributes (`TbGetTenantAttributeNode`) | `dataToFetch`, `dataMapping`, `fetchTo` | Success, Failure | a tenant-wide `maxTemperature` |
| calculate delta (`CalculateDeltaNode`) | `inputValueKey`, `outputValueKey`, `useCache`, `addPeriodBetweenMsgs`, `periodValueKey`, `round`, `tellFailureIfDeltaIsNegative`, `excludeZeroDeltas` | Success, Failure, Other | meter reading `pulses` → `pulsesDelta` |

## Transformation

| Node | Configuration | Emits | Example |
|---|---|---|---|
| script (`TbTransformMsgNode`) | `scriptLang`, `tbelScript` returning `{msg, metadata, msgType}` | Success, Failure | see Scripts |
| change originator (`TbChangeOriginatorNode`) | `originatorSource` (`CUSTOMER`, `TENANT`, `RELATED`, `ALARM_ORIGINATOR`, `ENTITY`), `relationsQuery`, `entityType` + `entityNamePattern` | Success, Failure | post a sensor reading as the building's telemetry |
| rename keys (`TbRenameKeysNode`) | `renameIn` (`DATA`/`METADATA`), `renameKeysMapping` | Success, Failure | `temp` → `temperature` |
| copy key-value pairs (`TbCopyKeysNode`) | `copyFrom` (`DATA`/`METADATA`), `keys[]` (regular expressions allowed) | Success, Failure | `deviceName` from metadata into the body |
| delete key-value pairs (`TbDeleteKeysNode`) | `deleteFrom`, `keys[]` | Success, Failure | drop `rssi` before saving |
| deduplication (`TbMsgDeduplicationNode`) | `interval` (s), `strategy` (`FIRST`/`LAST`/`ALL`), `outMsgType`, `maxPendingMsgs`, `maxRetries` | Success, Failure | one reading per device per minute |
| to email (`TbMsgToEmailNode`) | `fromTemplate`, `toTemplate`, `ccTemplate`, `bccTemplate`, `subjectTemplate`, `bodyTemplate`, `mailBodyType` (`PLAIN`/`HTML`/`DYNAMIC`); `${metadataKey}` and `$[dataKey]` placeholders | Success, Failure | feeds *send email* |
| json path (`TbJsonPathNode`) | `jsonPath` | Success, Failure | `$.values.temperature` |

## Action

| Node | Configuration | Emits | Example |
|---|---|---|---|
| save time series (`TbMsgTimeseriesNode`) | `defaultTTL`, `useServerTs`, `processingSettings` (`ON_EVERY_MESSAGE`, deduplicate, WebSocket only, …) | Success, Failure | root chain |
| save attributes (`TbMsgAttributesNode`) | `scope` (`CLIENT_SCOPE`/`SERVER_SCOPE`/`SHARED_SCOPE`), `notifyDevice`, `sendAttributesUpdatedNotification`, `updateAttributesOnlyOnValueChange`, `processingSettings` | Success, Failure | root chain |
| delete attributes (`TbMsgDeleteAttributesNode`) | `scope`, `keys[]`, `sendAttributesDeletedNotification`, `notifyDevice` | Success, Failure | |
| create alarm (`TbCreateAlarmNode`) | `alarmType`, `severity` (or `dynamicSeverity` from a `${key}`), `scriptLang` + `alarmDetailsBuildTbel`, `propagate`, `propagateToOwner`, `propagateToTenant`, `relationTypes[]`, `useMessageAlarmData`, `overwriteAlarmDetails` | Created, Updated, False, Failure | see *Threshold alarm* below |
| clear alarm (`TbClearAlarmNode`) | `alarmType`, `scriptLang` + `alarmDetailsBuildTbel` | Cleared, False, Failure | see below |
| create relation (`TbCreateRelationNode`) | `direction`, `relationType`, `entityType`, `entityNamePattern`, `entityTypePattern`, `createEntityIfNotExists`, `removeCurrentRelations`, `changeOriginatorToRelatedEntity` | Success, Failure | link a gateway's child device to its site |
| delete relation (`TbDeleteRelationNode`) | `direction`, `relationType`, `deleteForSingleEntity`, `entityType`, `entityNamePattern` | Success, Failure | |
| log (`TbLogNode`) | `scriptLang`, `tbelScript` returning a string | Success, Failure | `return 'Incoming: ' + JSON.stringify(msg);` |
| rpc call request (`TbSendRPCRequestNode`) | `timeoutInSeconds`; the body holds `method` and `params` | Success, Failure | server-side RPC to a device (root chain) |
| rpc call reply (`TbSendRPCReplyNode`) | `serviceIdMetaDataAttribute`, `sessionIdMetaDataAttribute`, `requestIdMetaDataAttribute` | Success, Failure | answer an RPC request from a device |
| math function (`TbMathNode`) | `operation` (`ADD`, `SUB`, `MULT`, `DIV`, `SIN`, …, `CUSTOM`), `arguments[]` (message, metadata, attribute, time series, constant), `customFunction`, `result` (where to put it, `resultValuePrecision`) | Success, Failure | `CUSTOM`: `(x - 32) / 1.8` |
| generator (`TbMsgGeneratorNode`) | `msgCount`, `periodInSeconds`, `originatorType` + `originatorId`, `scriptLang` + `tbelScript` | Success, Failure | test data in a chain under construction |
| device state (`TbDeviceStateNode`) | `event` (`CONNECT_EVENT`, `ACTIVITY_EVENT`, `DISCONNECT_EVENT`, `INACTIVITY_EVENT`) | Success, Failure, Rate limited | mark a device active when an integration posts for it |
| message count (`TbMsgCountNode`) | `interval` (s), `telemetryPrefix` | Success, Failure | messages per minute as telemetry |
| calculated fields and alarm rules (`TbCalculatedFieldsNode`) | none | Success, Failure | hands messages to calculated fields and alarm rules (M7) |

## External

| Node | Configuration | Emits | Example |
|---|---|---|---|
| send email (`TbSendEmailNode`) | `useSystemSmtpSettings: true` (only value accepted) | Success, Failure | after *to email*: mail the customer contact |
| send notification (`TbNotificationNode`) | `targets[]` (notification target ids), `templateId` | Success, Failure | in-app + email to tenant admins from a custom chain |
| rest api call (`TbRestApiCallNode`) | `restEndpointUrlPattern`, `requestMethod`, `headers`, `readTimeoutMs`, `maxParallelRequestsCount`, `credentials`, proxy settings | Success, Failure | post an alarm to your ticketing system |
| mqtt (`TbMqttNode`) | `topicPattern`, `host`, `port`, `clientId`, `cleanSession`, `retainedMessage`, `ssl`, `protocolVersion`, `credentials` | Success, Failure | forward to a plant MQTT broker |

The REST and MQTT nodes connect out from the server; the destination is chosen by the tenant administrator. Use them
only towards systems you operate.

## Flow

| Node | Configuration | Emits | Example |
|---|---|---|---|
| rule chain (`TbRuleChainInputNode`) | `ruleChainId`, `forwardMsgToDefaultRuleChain` | what the called chain's *output* nodes return | split the root chain by device type |
| output (`TbRuleChainOutputNode`) | none (its node name is the connection name back in the caller) | — | |
| checkpoint (`TbCheckpointNode`) | `queueName` | Success, Failure | moves the message to another queue (in-memory queue in the monolith) |
| acknowledge (`TbAckNode`) | none | Success | ends processing early for fire-and-forget chains |

## Threshold alarm (F3)

The F3 flow, as `TvtAlarmLifecycleIT`, `TvtNotificationsIT` and the F3 E2E build it, starts from the root chain's
*Save Timeseries* node:

```
Save Timeseries --Success--> script "temperature > 30"   --True--> create alarm "High Temperature" (CRITICAL)
                \--Success--> script "temperature <= 30" --True--> clear alarm  "High Temperature"
```

```
// raise
return msg.temperature != null && msg.temperature > 30;
// clear
return msg.temperature != null && msg.temperature <= 30;
```

The create alarm node puts the message into the alarm details (`alarmDetailsBuildTbel`:
`var details = {}; if (metadata.prevAlarmDetails != null) { details = JSON.parse(metadata.prevAlarmDetails); } details.data = msg; return details;`).
A second reading over the threshold updates the same alarm; one at or under it clears it. A notification rule with
the *Alarm* trigger (created, cleared) then sends the in-app notification and the email: see
[FLOWS.md F3](discovery/FLOWS.md) and [OPERATIONS.md "Outgoing mail"](OPERATIONS.md).

Alarm rules on device profiles and calculated fields (the CE 4.3 way of raising alarms without a rule chain) arrive
with their screens in M7; they use the same alarm service, so alarms raised either way share one lifecycle.
