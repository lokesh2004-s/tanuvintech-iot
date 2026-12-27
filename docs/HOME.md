# Home page: the attention board

`/home` when no home dashboard is configured. Code: `ui/src/app/tvt/home/`. This part is for tenant administrators and
customer users; the system administrator has the page described under "System administrator".

It answers one question: **what needs a look right now?** Its layout, contents and texts are Tanuvintech's own.

| Part | Shows |
|---|---|
| Pulse (top) | One sentence with the number of waiting things, the share of devices that send data, active alarms by severity, and the time of the last check |
| Look at these first | One queue of active alarms and devices that send no data: critical, major, no data, minor, warning, indeterminate; newest first within a level; 8 rows |
| Set up your site | Tenant administrators only. Connect, Show, Guard, Share. A stage is done when the data proves it. The part goes away when all four are done |
| Your screens | Up to 6 dashboards: starred ones first, then recently opened ones |

- The pulse and the queue are read again every 15 s while the page is visible. If a read fails, the last values stay and
  the "Checked at" time stands still.
- Every part has its own loading, error (with Try again) and empty state.
- The newest alarms are read per severity, so an old critical alarm is not pushed out by many warnings.
- A device without data shows no last-seen time: `DeviceInfo` has none.

## System administrator

| Part | Shows |
|---|---|
| Server (top) | One sentence, then CPU, memory and disk: the last value and the last hour. "Busy" starts at 85 % |
| On this server | Number of tenants, tenant profiles, customers, users, devices and assets |
| Messages from devices | One bar per day for the last 30 days, in the browser's time zone |
| Newest tenants | The last 5, with links to all tenants and to the add dialog |
| Optional features | Whether outgoing mail and two-factor sign-in are set up |

The load and the message counts are time series that the platform keeps on the system's API usage state
(`cpuUsage`, `memoryUsage`, `discUsage`, `transportMsgCountHourly`). The server part is read again every 30 s while the page
is visible. They are read over the WebSocket, because the REST telemetry API refuses them to the system administrator. On a cluster it shows the values the platform stores there, not one row per server.

## History

The Home page of M8 followed the card layout observed on the reference (LEDGER L001). It was replaced on 2026-12-24 by
this design. The old page stays in the Git history. The records of what was observed are kept (docs/LEDGER.md,
docs/discovery/).
