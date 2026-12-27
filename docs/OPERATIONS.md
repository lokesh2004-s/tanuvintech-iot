# Tanuvintech operations guide

How to deploy, run, back up, restore and upgrade a production Tanuvintech server. Written in M1; M9 extends it
(metrics, rate limits, audit). Architecture background: [ARCHITECTURE.md](ARCHITECTURE.md) §3, §5 and §9.

All commands run from the repository root on the server unless a step says otherwise. `dc` below is short for:

```sh
alias dc='docker compose -f deploy/docker-compose.prod.yml'
```

## 1. What runs where

| Service | Image | Role | Host ports |
|---|---|---|---|
| `nginx` | `tanuvintech/tvt-web` | UI, `/api` and `/api/ws` proxy, TLS 1.2+, security headers, ACME challenge | 80, 443 |
| `tvt-server` | `tanuvintech/tvt-server` | Platform server (one JVM, `-Xmx2560m`), MQTT and MQTTS | 1883, 8883 |
| `postgres` | `timescale/timescaledb:2.32.3-pg16` | PostgreSQL 16 + TimescaleDB, tuned for 8 GB, WAL archiving | none |
| `backup` | `tanuvintech/tvt-backup` | Nightly `pg_dump`, weekly base backup, WAL archive housekeeping | none |
| `cert-init` | `tanuvintech/tvt-certbot` | One-shot at every `up`: makes sure a certificate exists | none |
| `certbot` | `tanuvintech/tvt-certbot` | Let's Encrypt issuance and renewal (profile `letsencrypt`) | none |

Memory budget (8 GB host): PostgreSQL `shared_buffers=2GB`, `effective_cache_size=4GB`, `work_mem=16MB`; JVM heap
2.5 GB. Container memory limits: postgres and tvt-server 3.5 GB each, backup 1 GB, nginx and certbot 256 MB.

Files on the host (all gitignored, relative to `deploy/` unless you set absolute paths in `deploy/.env`):

| Path | Content |
|---|---|
| `deploy/.env` | Every setting and secret (from [deploy/.env.example](../deploy/.env.example)) |
| `deploy/certs/live/` | The certificate in use (`fullchain.pem`, `privkey.pem`), shared by nginx and MQTTS |
| `deploy/certs/letsencrypt/` | certbot's account and certificate lineage |
| `deploy/backups/dumps/` | Nightly logical dumps (`tvt-<db>-<UTC time>.dump` + `.sha256` + `.meta`) |
| `deploy/backups/base/` | Weekly physical base backups |
| `deploy/backups/wal/` | Continuous WAL archive (gzip), written by PostgreSQL |

Docker volumes: `pgdata` (database), `tvtdata` (server state), `certbot-webroot` (ACME challenges).

## 2. Fresh-server deploy

### 2.1 Prerequisites

- Ubuntu 24.04 LTS (or any Linux with Docker Engine 27+ and Compose v2), 4 vCPU, 8 GB RAM, 200 GB SSD.
- A DNS name (for example `iot.example.com`) whose A/AAAA record points at the server.
- Firewall: allow inbound TCP 80, 443, 8883 and, while plain MQTT is on (D14), 1883. Nothing else needs to be public.
- Swap: 2 GB of swap avoids the kernel killing PostgreSQL under a short memory spike.
- Time sync (systemd-timesyncd or chrony): TLS and the backup schedule depend on a correct clock.

### 2.2 Build the artifacts

The images copy a server jar and a UI build made outside Docker (see [README.md](../README.md) "Local
development", steps 1 and 2). Build them on a build machine or on the server:

```sh
mvn -B -f backend/pom.xml -pl application -am package -Dtest='org/tanuvintech/**/*Test' -Dsurefire.failIfNoSpecifiedTests=false
(cd ui && yarn install --frozen-lockfile && yarn build:prod)
node tools/brand-check/tb-brand-check.mjs ui/target/generated-resources/public
```

If you build elsewhere, copy the repository with `backend/application/target/thingsboard-*-boot.jar` and
`ui/target/generated-resources/public/` to the server.

### 2.3 Configure

```sh
cp deploy/.env.example deploy/.env
chmod 600 deploy/.env
```

Replace every `<placeholder>`:

- `TVT_DOMAIN`, `TVT_LETSENCRYPT_EMAIL`, and `TVT_LETSENCRYPT_AGREE_TOS=yes` once you have read the Let's
  Encrypt Subscriber Agreement.
- `TVT_DB_PASSWORD`: `openssl rand -base64 32`.
- `TVT_SEED_SYSADMIN_EMAIL` and `TVT_SEED_SYSADMIN_PASSWORD`: the first system administrator. The server refuses the
  local demo account from `deploy/seed/demo.env` in production, and production never reads that file.

- `TVT_MAP_TILE_URL` and `TVT_MAP_TILE_ATTRIBUTION`, if dashboards use maps: your own tile server or a paid tile
  provider. Without them map widgets load tiles from the public `tile.openstreetmap.org`, which is not for commercial
  or heavy use and may block the site ([WIDGETS.md](WIDGETS.md) "Map tiles").

For a first dry run, set `TVT_LETSENCRYPT_STAGING=true`. You get an untrusted certificate, but the Let's Encrypt
production rate limits (5 failed validations per hour, 5 duplicate certificates per week) stay untouched. Then follow
§3.3 to switch to a real certificate.

These have working defaults; change them only if the host needs it. Every other variable is explained where it is used
in this document or in [SECURITY.md](SECURITY.md), and in the comments of `deploy/.env.example`.

| Variable | Default | What it does |
|---|---|---|
| `TVT_HTTP_PORT`, `TVT_HTTPS_PORT`, `TVT_MQTT_PORT`, `TVT_MQTTS_PORT` | 80, 443, 1883, 8883 | Host ports |
| `TVT_BASE_URL` | `https://TVT_DOMAIN` | Address in mails, activation and reset links, and device connection commands. Set it only if `TVT_HTTPS_PORT` is not 443 |
| `TVT_DB_NAME`, `TVT_DB_USER` | `tanuvintech` | Database and its owner, created on the first start; do not change them later |
| `TVT_CERTS_DIR` | `./certs` | Certificates on the host, relative to `deploy/` |
| `TVT_IMAGE_TAG` | `prod` | Tag of the locally built images |
| `TVT_JAVA_OPTS` | 1 GB to 2.5 GB heap, G1 | JVM options; the 2.5 GB heap fits the 3.5 GB container limit |
| `TVT_BACKUP_ON_START` | `true` | Take a dump and a base backup on the first start when none exist |
| `TVT_SECURITY_LOCKOUT_DURATION_SECONDS` | `900` | How long a locked user name stays locked (SECURITY.md §2) |
### 2.4 Start

```sh
dc up -d --build
dc logs -f tvt-server     # first start: "installing schema and system data", then "starting server"
```

What happens on the first start:

1. `cert-init` writes a self-signed placeholder certificate for `TVT_DOMAIN` into `deploy/certs/live/`, so nginx
   and MQTTS can start.
2. `postgres` initialises the database with data checksums.
3. `tvt-server` installs the schema and system data, creates the seed sysadmin, applies the TimescaleDB policies
   (1-day chunks, compression after 7 days, retention 365 days), then starts.
4. `certbot` gets a Let's Encrypt certificate through `http://TVT_DOMAIN/.well-known/acme-challenge/`. Its deploy
   hook copies the certificate into `deploy/certs/live/`. nginx picks it up within 5 minutes.
5. `backup` takes a first dump and a first base backup, so the server can be restored from day one.

Then:

```sh
deploy/scripts/mqtts-cert-reload.sh      # MQTTS switches from the placeholder to the Let's Encrypt certificate
```

### 2.5 Verify

```sh
dc ps                                                    # all services running, tvt-server and postgres healthy
curl -sI http://$TVT_DOMAIN/ | head -3                   # 301 to https://
curl -sI https://$TVT_DOMAIN/ | grep -iE 'strict-transport|content-security|x-frame|referrer'
openssl s_client -connect $TVT_DOMAIN:8883 -servername $TVT_DOMAIN </dev/null 2>/dev/null | openssl x509 -noout -issuer -enddate
ls deploy/backups/dumps deploy/backups/base
```

Sign in at `https://TVT_DOMAIN` with the seed account and change its password. Then remove
`TVT_SEED_SYSADMIN_PASSWORD` from `deploy/.env`. It is only read when the database is empty.

### 2.6 Host cron jobs

Add these to `crontab -e` for root, or for a user in the `docker` group:

```cron
# MQTTS picks up a renewed certificate (restarts tvt-server only when needed)
15 4 * * *  cd /opt/tanuvintech && deploy/scripts/mqtts-cert-reload.sh >> /var/log/tvt-cert.log 2>&1
# Disk usage alert (exit code != 0 => cron mails the output)
*/30 * * * * cd /opt/tanuvintech && deploy/scripts/disk-check.sh
# Off-site copy of backups (§4.4), and a check that the copy is fresh
0 5 * * *   cd /opt/tanuvintech && deploy/scripts/offsite-sync.sh
0 8 * * *   cd /opt/tanuvintech && deploy/scripts/offsite-sync.sh --check
```

## 3. Certificates

### 3.1 How it works

- One certificate (ECDSA P-256 from Let's Encrypt) serves HTTPS on 443 and MQTTS on 8883.
- `certbot` tries `certbot renew` every 12 hours. Let's Encrypt certificates last 90 days, and certbot renews when
  30 days are left.
- After a renewal, the deploy hook copies the files to `deploy/certs/live/`. Permissions: directory `0750
  root:799`, key `0640`. The server user is uid/gid 799.
- nginx checks the files every 5 minutes (`TVT_CERT_WATCH_INTERVAL`) and reloads itself without downtime.
- The MQTTS listener reads the certificate only when the server starts (LEDGER `tvt_m1_mqtts_cert_reload`).
  `deploy/scripts/mqtts-cert-reload.sh` compares what port 8883 serves with the file and restarts `tvt-server`
  only if they differ. MQTT devices reconnect within about a minute.

### 3.2 Check status

```sh
dc exec certbot certbot certificates
dc logs --tail 50 certbot
openssl x509 -in deploy/certs/live/fullchain.pem -noout -issuer -enddate
```

### 3.3 Force a renewal or switch from staging to production

```sh
# set TVT_LETSENCRYPT_STAGING=false in deploy/.env, then:
dc run --rm --entrypoint certbot certbot certonly --webroot -w /var/www/certbot \
   --cert-name "$TVT_DOMAIN" -d "$TVT_DOMAIN" --force-renewal --non-interactive \
   --deploy-hook /opt/tvt/deploy-hook.sh
dc up -d certbot
deploy/scripts/mqtts-cert-reload.sh
```

### 3.4 Changing the domain

Set the new `TVT_DOMAIN` and point DNS at the server. Then delete `deploy/certs/live/*` and run `dc up -d`:
`cert-init` writes a new placeholder and `certbot` issues a certificate for the new name. Finish with
`deploy/scripts/mqtts-cert-reload.sh`. Devices that pin the old name or certificate must be updated.

### 3.5 Without Let's Encrypt

To use your own certificate, leave `COMPOSE_PROFILES` empty and put `fullchain.pem` and `privkey.pem` (PEM,
unencrypted key) into `deploy/certs/live/` with the permissions above. Then run `dc up -d` and
`deploy/scripts/mqtts-cert-reload.sh`. With an empty profile and no files, the self-signed placeholder stays in
use. That is only for tests ([tests/deploy/smoke-tls.sh](../tests/deploy/smoke-tls.sh)).

## 4. Backups

### 4.1 What is backed up

| Kind | When (UTC, configurable) | Kept | Restores to |
|---|---|---|---|
| Logical dump (`pg_dump -Fc`) | nightly 02:30 (`TVT_BACKUP_DUMP_SCHEDULE`) | newest 3 (`TVT_BACKUP_KEEP_DUMPS`) | the moment of the dump, on any server with the same TimescaleDB version |
| Physical base backup (`pg_basebackup`) | Sundays 03:00 (`TVT_BACKUP_BASE_SCHEDULE`) | newest 1 (`TVT_BACKUP_KEEP_BASE`) | together with the WAL archive: any moment since that base backup |
| WAL archive | continuous; at least every 15 min (`archive_timeout=900`) | back to the oldest kept base backup | — |

Each dump has a `.sha256` file and a `.meta` file that records the PostgreSQL and TimescaleDB versions it needs.
`deploy/backups/last-dump.ok` and `last-base.ok` hold the time of the last success. The `backup` container turns
unhealthy when the last dump is more than 26 hours old.

The certificates, `deploy/.env` and the `tvtdata` volume are **not** in these backups. Keep `deploy/.env` in a
password manager. The `tvtdata` volume holds rebuildable calculated-field state.

Run a backup now:

```sh
dc exec backup backup-dump.sh
dc exec backup backup-base.sh
```

TimescaleDB's `pg_dump` prints three warnings about "circular foreign-key constraints" on its catalog tables
(`hypertable`, `chunk`, `continuous_agg`). They are expected. `restore-dump.sh` runs the restore inside
`timescaledb_pre_restore()` / `timescaledb_post_restore()`, which handles them.

### 4.2 Disk budget

By default, backups sit on the same disk as the database (LEDGER `tvt_m1_backup_disk`). The M4 load test (§9)
measured them at the design load of 100 msg/s:

| At one year | Size |
|---|---|
| Database | about 120–157 GB (90–129 GB if chunks are compressed after 2 days instead of 7) |
| One nightly dump | about 38 GB (≈ 2.9 bytes per compressed row) |
| Weekly base backup | close to the database size |
| WAL archive | 6.3–7.5 GB per day, 44–53 GB for a week |

So at one year the backups need roughly 290–320 GB beyond the database, and **do not fit on the 200 GB disk**. In the
first months they do: at month *n* the database is about 5–9 GB × *n* plus 40 GB of uncompressed window and about
15 GB of other data, and one dump about 3 GB × *n*. Before that runs out:

- Mount a second volume of at least 350 GB (250 GB with one dump kept) and set `TVT_BACKUP_DIR` to it (an absolute
  path, for example `/mnt/backups`).
- Lower `TVT_BACKUP_KEEP_DUMPS` to 1–2 and rely on the off-site copy for older dumps.
- `disk-check.sh` (§4.3) warns at 80 % either way.

### 4.3 Monitoring

`deploy/scripts/disk-check.sh` (cron, §2.6) fails when the disk holding the backups or the Docker data root is above
`TVT_DISK_ALERT_PERCENT` (default 80 %). It also fails when the last dump is older than 26 hours. See §6 for the
size queries.

### 4.4 Separate volume and off-site copies (M9)

Two things are left to the owner, because they depend on the hosting: which volume holds the backups, and where the
off-site copy goes. Both are set in `deploy/.env`; nothing in the repository names a host.

**Separate volume.** A backup on the database disk is lost with that disk, and at one year it no longer fits (§4.2).
Attach a second block volume (at least 350 GB), then:

```sh
sudo mkfs.ext4 -L tvt-backups /dev/<volume>            # once; check the device name with lsblk first
sudo mkdir -p /mnt/tvt-backups
echo 'LABEL=tvt-backups /mnt/tvt-backups ext4 defaults,nofail 0 2' | sudo tee -a /etc/fstab
sudo mount /mnt/tvt-backups
sudo mkdir -p /mnt/tvt-backups/{dumps,base,wal}
sudo rsync -a deploy/backups/ /mnt/tvt-backups/         # keep the existing WAL archive and base backup
# deploy/.env: TVT_BACKUP_DIR=/mnt/tvt-backups
dc up -d postgres backup                                # both mount the new directory
dc exec backup backup-base.sh                           # a fresh base backup on the new volume
```

`nofail` lets the server boot without the volume. If the volume is missing, the backup directory is empty and
`archive_command` fails: PostgreSQL then keeps WAL in `pg_wal` and `disk-check.sh` reports the stale dump. Fix the
mount before the database disk fills.

**Off-site copy.** `deploy/scripts/offsite-sync.sh` copies the whole backup directory (dumps, base backups, WAL
archive) with rsync over SSH. Settings in `deploy/.env`:

| Variable | Default | Meaning |
|---|---|---|
| `TVT_OFFSITE_RSYNC_TARGET` | empty (no copy; the script exits 2) | `user@host:/path/`, reached with an SSH key of the user running cron |
| `TVT_OFFSITE_RSYNC_OPTS` | `-a --delete --partial` | rsync options; add `-e "ssh -p 2222"` for another port |
| `TVT_OFFSITE_MAX_AGE_HOURS` | `30` | `--check` fails when the newest dump on the target is older |

Partial files (`*.part`) are never copied. `--check` lists the target and fails if no dump is younger than the
limit, so a broken copy is noticed even when cron does not mail. `restore-test.sh` runs both modes against a local
target.

The backups are not encrypted and hold all tenant data. Use a target you control. For object storage or a host you
don't control, use `restic` or `borg` with a key kept apart from the server instead of this script.

## 5. Restore

Both procedures are exercised by [tests/deploy/restore-test.sh](../tests/deploy/restore-test.sh). Run it after
changing anything in `deploy/backup/` or the PostgreSQL settings.

### 5.1 From the nightly dump (same or new server)

The dump must be restored into the TimescaleDB version recorded in its `.meta` file. The script checks this.

```sh
dc stop tvt-server                                   # nothing may write while the database is replaced
dc exec backup restore-dump.sh --force latest        # or a file: /backups/dumps/tvt-tanuvintech-20261209T023000Z.dump
dc start tvt-server                                  # re-applies the TimescaleDB policies on start
```

- Without `--force`, the script refuses to replace an existing database.
- `--db NAME` restores into another database, for example to inspect an old dump without touching production:
  `dc exec backup restore-dump.sh --db tvt_inspect latest`. Afterwards run
  `dc exec postgres psql -U tanuvintech -d postgres -c 'drop database tvt_inspect'`.

On a **new server**:

1. Deploy as in §2 with the same `deploy/.env` and the same image versions.
2. Before the first start, copy the dump files into the new `deploy/backups/dumps/`.
3. Run `dc up -d postgres backup`, then `restore-dump.sh --force latest` as above.
4. Run `dc up -d`.

### 5.2 Point-in-time recovery (base backup + WAL)

Use this to undo a mistake at a known time, for example a tenant deleted at 14:32. You can recover to any moment
after the newest kept base backup.

```sh
dc stop tvt-server backup
dc stop postgres
# keep the damaged database until the recovered one is verified
docker volume create tanuvintech_pgdata_pitr
dc run --rm --no-deps --entrypoint /opt/tvt/pitr-prepare.sh \
   -v tanuvintech_pgdata_pitr:/pitrdata backup latest /pitrdata/pgdata "2026-12-09 14:30:00+00"
```

Then start PostgreSQL on the recovered directory, using the production settings:

1. Create `deploy/docker-compose.pitr.yml` with this content:

   ```yaml
   services:
     postgres:
       environment: { PGDATA: /pitrdata/pgdata }
       volumes: [ "tanuvintech_pgdata_pitr:/pitrdata" ]
   volumes:
     tanuvintech_pgdata_pitr: { external: true }
   ```

2. Start it:

   ```sh
   docker compose -f deploy/docker-compose.prod.yml -f deploy/docker-compose.pitr.yml up -d postgres
   docker compose -f deploy/docker-compose.prod.yml -f deploy/docker-compose.pitr.yml logs -f postgres
   # wait for "archive recovery complete" and "database system is ready to accept connections"
   ```

3. Check the data, then start `tvt-server` and `backup` with the same two `-f` files. Take a new base backup at
   once (`backup-base.sh`): recovery starts a new WAL timeline.
4. Once you are satisfied, keep the override file in place, or copy the data back into `pgdata`. Then delete the
   old volume.

Without a target time, recovery replays all archived WAL and promotes. That is the "latest" state minus the
segment PostgreSQL had not archived yet (at most `archive_timeout`, 15 minutes). If the old data volume is intact,
first copy its newest `pg_wal/` segments into `/pitrdata/pgdata/pg_wal/` to recover those as well.
This procedure (override file, production `postgres` service) was run against the restore-test stack in M1.

The recovery server must not use lower settings than the server that wrote the WAL (`max_connections`,
`max_worker_processes`, `max_wal_senders`). Otherwise PostgreSQL aborts with "insufficient parameter settings".
Recovering in the production `postgres` service avoids this.

## 6. Disk monitoring

| What | Command |
|---|---|
| Host disks | `df -h / /var/lib/docker "$TVT_BACKUP_DIR"` |
| Docker images, volumes, build cache | `docker system df` (free space: `docker image prune`, `docker builder prune`) |
| Database size | `dc exec postgres psql -U tanuvintech -tAc "select pg_size_pretty(pg_database_size('tanuvintech'))"` |
| Telemetry size and compression | `dc exec postgres psql -U tanuvintech -c "select pg_size_pretty(hypertable_size('ts_kv')), (select count(*) from timescaledb_information.chunks where hypertable_name='ts_kv' and is_compressed) as compressed_chunks"` |
| Compression ratio | `dc exec postgres psql -U tanuvintech -c "select round(sum(before_compression_total_bytes)::numeric/sum(after_compression_total_bytes),1) from chunk_compression_stats('ts_kv')"` |
| Largest tables | `dc exec postgres psql -U tanuvintech -c "select relname, pg_size_pretty(pg_total_relation_size(relid)) from pg_statio_user_tables order by pg_total_relation_size(relid) desc limit 10"` |
| Policy jobs ran | `dc exec postgres psql -U tanuvintech -c "select job_id, proc_name, last_run_status, last_successful_finish, next_start from timescaledb_information.job_stats"` |
| WAL archive and backups | `du -sh deploy/backups/*` |
| Container logs | capped at 5 × 50 MB per container (`json-file` options in the compose file) |

If the disk fills up anyway:

- Lower `TVT_TS_RETENTION_DAYS` and restart `tvt-server`. The retention job drops whole chunks, which frees space at
  once. Per-tenant TTLs work as in CE.
- Lower the backup retention.
- Check that `archive_command` is not failing: `select * from pg_stat_archiver`. A failing archive makes
  PostgreSQL keep every WAL segment in `pg_wal`.

PostgreSQL stops accepting writes when its volume is full. Act at 80 %.

### 6.1 Telemetry retention, compression and aggregates (M9, M10)

`tvt-server` applies `deploy/server/sql/tvt-timescale-policies.sql` at every start. The SQL is idempotent:
changing a variable and restarting is enough.

| Variable | Default | What it does |
|---|---|---|
| `TVT_TS_COMPRESS_AFTER_DAYS` | `7` | Raw `ts_kv` chunks older than this are compressed (about 10× smaller). `2` saves 30–40 GB at one year (§4.2) but makes late writes to 2–7-day-old data slower; it is an option, not the default. Must be lower than the retention. |
| `TVT_TS_RETENTION_DAYS` | `365` | Raw chunks older than this are dropped. `0` keeps raw data forever. |
| `TVT_TS_CAGGS` | `on` | Hourly and daily continuous aggregates `ts_kv_1h` and `ts_kv_1d` (avg, min, max, sum and count of numeric values per entity and key). `off` removes their jobs and keeps the data. |
| `TVT_TS_CAGG_RETENTION_DAYS` | `730` | Aggregate buckets older than this are dropped. `0` keeps them forever. At least 8. |
| `TVT_TS_AGGREGATES_READ` | `expired` | When charts read the aggregates: `expired`, `long-range` or `off` (below). |

Aggregate jobs: `ts_kv_1h` refreshes every 30 minutes and `ts_kv_1d` every hour, over the last 3 days (data older
than 3 days that arrives late is not picked up; refresh by hand, below). Both are compressed after 7 days. The
aggregates outlive the raw data: with the defaults you keep one year of raw values and two years of hourly and daily
statistics.

Charts and every other aggregated query (Average, Min, Max, Sum, Count with a grouping interval) read the aggregates as
`TVT_TS_AGGREGATES_READ` says:

| Value | Behaviour |
|---|---|
| `expired` (default) | Only the part of the range older than `TVT_TS_RETENTION_DAYS` comes from the aggregates, so a two-year chart works after the raw year is dropped. Everything inside the raw retention stays exact. |
| `long-range` | Also ranges of 7 days or more whose start and grouping interval are whole hours; the last 3 days stay raw. Faster for month and year charts, but data that arrives more than 3 days late is missing until the aggregates are refreshed by hand. |
| `off` | Raw data only. |

Limits: numeric keys only (text keys and raw "None" queries end at the raw retention), grouping of one hour or more, and
a start that is not on a whole hour is rounded to it. Deleting a device's telemetry also deletes its aggregate rows.
Tested in `TvtChartAggregatesIT`. The aggregates can also be read with SQL:

```sh
dc exec postgres psql -U tanuvintech -c "select to_timestamp(bucket/1000) as hour, avg_v, max_v, cnt from ts_kv_1h where entity_id = '<device id>' and key = (select key_id from key_dictionary where key = 'temperature') order by bucket desc limit 24"
```

One-off jobs:

```sh
# Refresh the aggregates for the last 364 days (after a restore from an old dump, or after data older than 3 days
# arrived late). Keep the window inside TVT_TS_RETENTION_DAYS: refreshing a period whose raw data was already dropped
# can empty its aggregates, and they are then the only copy.
dc exec postgres psql -U tanuvintech \
  -c "CALL refresh_continuous_aggregate('ts_kv_1h', (extract(epoch from now() - interval '364 days') * 1000)::bigint, (extract(epoch from now()) * 1000)::bigint)" \
  -c "CALL refresh_continuous_aggregate('ts_kv_1d', (extract(epoch from now() - interval '364 days') * 1000)::bigint, (extract(epoch from now()) * 1000)::bigint)"
# Run a policy job now (job ids from the "Policy jobs ran" query in §6)
dc exec postgres psql -U tanuvintech -c "CALL run_job(<job_id>)"
```

`TvtTimescalePoliciesIT` and `restore-test.sh` run all of these jobs on backdated data (§8).

## 7. Upgrades

Always take a fresh dump first: `dc exec backup backup-dump.sh`.

### 7.1 Tanuvintech releases

```sh
git pull                                   # or unpack the release
# rebuild the jar and the UI (§2.2), then:
dc build
dc up -d                                   # recreates changed containers; the server applies migrations on start
dc logs -f tvt-server
```

Read the CHANGELOG entry first: a release may call for a one-off upgrade step. To roll back, check out the previous
release, rebuild, and restore the dump taken before the upgrade (§5.1). Database migrations are not reversible.

#### Coming from a build before the Phase 4 fixes (2026-12-13)

- **API keys stop working** (SECURITY.md §7). The upgrade does not delete the stored keys: rows in the table `api_key`
  stay as they are, in clear text and unusable. Only expired ones are removed, once a day. Programs that signed in with a
  key need a user's email and password (`POST /api/auth/login`) instead. Look at the rows, then delete them:

  ```sh
  dc exec postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT id, tenant_id, user_id, description FROM api_key"'
  dc exec postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "DELETE FROM api_key"'
  ```

  Going back to the old build brings undeleted keys back to life. Dumps taken before the delete still contain them.
- **The two Edge notification rules** that every tenant got stay in existing tenants. They never fire, because Edge is
  off. A tenant administrator can delete them under Notification center. New tenants do not get them.

### 7.2 TimescaleDB minor version

1. Change the image tag in `deploy/docker-compose.prod.yml` (the `postgres` service) and in
   `deploy/backup/Dockerfile`. They must match.
2. Run:

   ```sh
   dc build backup && dc up -d postgres backup
   dc exec postgres psql -X -U tanuvintech -d tanuvintech -c "ALTER EXTENSION timescaledb UPDATE"
   dc restart tvt-server
   ```

**M9 moves from 2.22.1 to 2.32.3** (PostgreSQL 16.10 to 16.16, security fixes), so run step 2 once on every stack
created before M9, including a local development stack. The server works before the `ALTER EXTENSION`, but until you
run it a new dump cannot be restored with the new image; `backup-dump.sh` logs a warning. Then take a new dump
(`dc exec backup backup-dump.sh`).

Dumps made before the update need the old version to restore (§5.1). Keep the old image until a new dump exists.
`tests/deploy/timescale-upgrade-test.sh` runs these steps on a throwaway volume.

### 7.3 PostgreSQL major version (for example 16 → 17)

Do it by dump and restore:

1. Take a dump.
2. Stop the stack and keep the old `pgdata` volume, renamed by copying, as the rollback.
3. Change both image tags.
4. Start `postgres` on a new volume.
5. Run `restore-dump.sh --force`.
6. Start the rest.

Test it on a copy first: `tests/deploy/restore-test.sh` with the new tags.

### 7.4 Host and Docker

Patch the OS regularly. Docker restarts every service (`restart: unless-stopped`) after a reboot. Check
`dc ps` afterwards.

## 8. Tests for this deployment

| Test | Command | What it proves |
|---|---|---|
| Restore test | `bash tests/deploy/restore-test.sh` | Install from the current images; policies and continuous aggregates on the real schema; compression, retention and aggregate jobs on backdated data; dump → new server and same server; PITR to a timestamp; off-site copy and its freshness check (M9) |
| Timescale policies (IT) | `mvn -pl application test -Dtest=TvtTimescalePoliciesIT` | Policy SQL on TimescaleDB 2.32.3: idempotence, backdated data, aggregate sums, raw retention keeping aggregates, compression, the 2-day option, `TVT_TS_CAGGS=off` |
| TLS smoke test | `bash tests/deploy/smoke-tls.sh` | Full production stack with a self-signed certificate: production seed guard, redirect, headers, TLS 1.2+ (443 and 8883), seed login, MQTT/MQTTS CONNACK, PostgreSQL tuning, WAL archiving, JVM heap, memory limits, backups, certificate renewal for nginx and MQTTS; container hardening, aggregates, the metrics token, Prometheus and Grafana (M9) |
| TimescaleDB upgrade test | `bash tests/deploy/timescale-upgrade-test.sh` | §7.2 from the 2.22.1 image to the current one on the same volume: data unchanged before and after `ALTER EXTENSION`, policies and jobs run, the version warning, a new dump restores (M9) |

The three scripts use throwaway compose projects (`tvt-restoretest`, `tvt-smoke`, `tvt-tsupgrade`) on high host ports and remove everything at
the end (`KEEP=1` keeps it for inspection). They need about 2 GB of free RAM for Docker. The smoke test also needs
the built jar and UI.

## 9. Load test (M4, re-run in M10: §9.5)

Run on 2026-12-10 with `node simulator/loadtest/loadtest.mjs` (profile `100@3600,500@300,100@300`, 1,000 devices:
800 MQTT and 200 HTTP, 4 keys per message, values from a random walk). The driver starts a throwaway compose project
(`tvt-loadtest`), seeds the devices, runs the [simulator](../simulator/README.md) in a container on the compose
network and measures from the database. The raw output (`result.json`, `sim-report.json`, `docker-stats.csv`, logs)
stays in `simulator/out/`, which is not committed.

### 9.1 Two interruptions, and what is valid

**The PC slept for 29 minutes during the steady hour.** No log line, probe row or stored row exists from
**08:57:30 to 09:26:18 UTC (1,728 s)**; the simulator, the server and PostgreSQL were all frozen with the Docker VM.
On waking, the simulator skipped the sends it had missed rather than bursting to catch up (172,584 messages never
sent), and 82 HTTP requests that were open at the moment of sleep failed. The longest ack in phase 1, 1,729 s, is a
message sent just before the sleep.

- The steady phase therefore has **31.2 minutes of clean running in two windows**: 08:41:06–08:57:30 (16.4 min)
  and 09:26:18–09:41:06 (14.8 min). Measurements use these windows minus a 60 s settle after waking:
  **1,812 s (30.2 min)**. The driver finds such stalls itself (a gap of more than 30 s between probe rows) and reports
  both the whole phase and the valid windows.
- The steady state is not one continuous hour. The simulator's 10-second rates stayed at 100 sent and 100 acked
  per second in both windows; latency was not split per window. Slow effects over a full hour, such as autovacuum
  on `ts_kv_latest` or chunk growth, were observed for 30 minutes only.
- **The driver process was killed at 09:42:15 UTC**, 70 s into the burst, when the session that ran it ended. The stack
  and the simulator container kept running. A sampler was restarted at about 09:43 and the driver re-attached with
  `--attach <out dir>`, which waited for the simulator and then measured. Lost with the first driver: the CPU and
  memory samples of the steady hour and the first ~70 s of the burst, and the WAL checkpoints. WAL per phase was
  recomputed from the archive files' times, which counts whole 16 MiB segments.

To repeat a clean hour: keep the PC awake (lid open), run the driver in a terminal that stays open, and check
`stalls` in `result.json`.

### 9.2 Results

The test machine: Docker Desktop VM with 4 vCPU and 3.9 GB (the 4 GB cap), on a 16 GB Windows PC that also ran the
simulator. Container limits were scaled down (§9.4).

| | Steady 100 msg/s (valid 30.2 min) | Burst 500 msg/s (5 min) | Cool-down 100 msg/s (5 min) |
|---|---|---|---|
| Messages sent / acked / failed | 187,415 / 187,332 / 82 (whole phase, see §9.1) | 149,998 / 149,998 / 0 | 29,999 / 29,999 / 0 |
| Stored, messages/s | **100.1** (734,193 rows) | **500.1** (607,671 rows) | 100.1 (121,580 rows) |
| HTTP 429 / back-pressure gate closed | 0 / no | 0 / no | 0 / no |
| Device ack latency p99 (simulator) | 52 ms | 178 ms | 49 ms |
| **Ingest-to-storage p50 / p99 / max** | 103 / **207** / 609 ms (9,025 probes) | 136 / **1,030** / 1,821 ms (7,614) | 107 / 224 / 1,224 ms (1,519) |
| tvt-server CPU avg / max (100 % = 1 vCPU) | not sampled (§9.1); cool-down stands in | 54 % / 108 % | 25 % / 52 % |
| tvt-server memory (limit 1,800 MiB, heap ≤ 1,280 MiB) | — | 1,716 MiB | 1,714 MiB |
| PostgreSQL CPU avg / max | — | 100 % / 319 % | 22 % / 52 % |
| PostgreSQL memory (limit 1,200 MiB) | — | 493 MiB | 522 MiB |
| WAL written (whole segments) / archived gzip | 242 KB/s / 73 KB/s | 1.12 MB/s / 320 KB/s | 280 KB/s / 87 KB/s |

- Ingest-to-storage is the time from the device's `ts` to the commit of the row in `ts_kv` (a trigger on the probe
  key stamps `clock_timestamp()`; simulator and database share the Docker VM clock). The p50 of about 100 ms is
  mostly the CE time-series batch delay. It is **not** ingest-to-WebSocket, the §8 target in ARCHITECTURE.md (p99
  under 2 s), which needs the M5 WebSocket path. The burst p99 of 1.03 s leaves about 1 s for that path.
- In the burst PostgreSQL is the busiest process (one vCPU on average, three at peak); tvt-server stays under about
  one vCPU. The JVM sits close to its container limit at 1.7 GB of 1.8 GB, mostly heap reserved at start
  (`-Xms1g`). The container was not killed or restarted; GC logs were not collected.
- The steady-hour WAL rate counts the phase minus the frozen time (27 segments in 1,872 s).

**Compression** (every chunk compressed with `compress_chunk`, sizes from `chunk_compression_stats` and
`hypertable_size`):

| Data | Rows | Bytes/row before | Bytes/row after | Ratio |
|---|---|---|---|---|
| Live `ts_kv` from the run (2 partial day chunks) | 1,488,551 | 163 | 7.4 | 22× |
| Full day, 100 devices × 4 keys every 10 s, random walk (smooth sensors) | 3,456,000 | 171 | 5.0 | 34× |
| Same, independent random values (noisy sensors, worst realistic case) | 3,456,000 | 172 | 8.1 | 21× |

The restore test's 2.9× (`tvt_m1_compression_ratio`) came from a tiny table of random doubles; at production
density the segments are long enough to compress 21–34×, above the 10–20× assumed in §5 of ARCHITECTURE.md and well
above the 8× fallback threshold. Uncompressed rows are about **165 bytes**, twice the 80 bytes assumed.

**Backups at this load:**

| Item | Measured | Per row |
|---|---|---|
| Nightly dump (`pg_dump -Fc -Z6`), empty system data | about 20 MB (smoke run) | — |
| Dump growth, compressed chunks | live +4 MB for 1.45 M rows; density samples +20 MB for 6.9 M rows | **≈ 2.9 bytes** |
| Dump growth, uncompressed chunks | live +11 MB for 1.45 M rows | ≈ 7.5 bytes |
| WAL archive (gzip -1), 100 msg/s | 73–87 KB/s | **6.3–7.5 GB/day** |
| Raw WAL, 100 msg/s | 242–280 KB/s, 21–24 GB/day (recycled in `pg_wal`, `max_wal_size=4GB`) | — |
| Archive failures | 0 | — |

Most of the WAL is the 4 inserts per message into `ts_kv` with its index, the 4 updates of `ts_kv_latest`, and full
page writes after each checkpoint. Compressing a day's chunk writes extra WAL once per chunk (not separately measured).

### 9.3 Sizing at one year (100 msg/s, 4 keys: 34.6 M rows/day, 12.6 B rows/year)

| Item | Assumed (ARCHITECTURE.md §5) | Measured, extrapolated linearly |
|---|---|---|
| Compressed telemetry, one year | 50–100 GB (10–20×) | **64–102 GB** (5.0–8.1 bytes/row) |
| Uncompressed 7-day window | about 20 GB (80 bytes/row) | **about 40 GB** (165 bytes/row); about 11.5 GB if compressed after 2 days |
| Entities, audit, events, `pg_wal` | about 15 GB | not measured beyond `pg_wal` (≤ 4 GB plus a margin); keep 15 GB |
| **Database at one year** | **85–135 GB of 200 GB** | **about 120–157 GB of 200 GB**; 90–129 GB with a 2-day window |
| One nightly dump | — | **about 38 GB** (12.6 B × 2.9 bytes + the uncompressed window) |
| Weekly base backup (tar + gzip) | — | close to the database size: the compressed chunks barely shrink further |
| WAL archive, one week | — | **44–53 GB** |

**The backups do not fit on the database disk** (`tvt_m1_backup_disk`): the database alone is 60–80 % of 200 GB at one
year, and three dumps (about 115 GB), a base backup (about 120–157 GB) and a week of WAL (about 50 GB) add up to
roughly 290–320 GB more. A separate backup volume of at least **350 GB** (or 250 GB with one dump kept, §4.2), plus the
off-site copy (§4.4), is needed before the first year fills. Owner decision, recorded in LEDGER.

### 9.4 Not run at full scale

- **Memory and CPU scaled down** to fit the 4 GB Docker cap: tvt-server 1.8 GB limit with a 1.28 GB heap (production
  3.5 GB / 2.5 GB), PostgreSQL 1.2 GB with `shared_buffers=512MB` (production 3.5 GB / 2 GB). The 4 vCPU were shared
  with Windows and the simulator. Production settings for WAL and archiving were used as in
  `deploy/docker-compose.prod.yml`. The 8 GB production host should do at least as well; that was not tested.
- **The steady hour is 30.2 valid minutes in two windows, not one hour** (§9.1). Resource samples for it are
  missing; the 5-minute cool-down at the same rate stands in.
- **The year is extrapolated**, not run: the database held 1.5 M live rows plus 6.9 M sample rows, against 12.6 B in a
  year. Retention, continuous aggregates and the scheduled compression job were not exercised here (the restore test
  covers the jobs).
- **Values are synthetic.** Real sensors with constant or slowly changing values compress at least as well as the
  random walk; text or JSON values would not.
- **The probe trigger** adds one insert into an unlogged table for 5 % of the messages; its cost is included in the
  numbers.
- **Not measured in M4:** ingest-to-WebSocket latency (measured in M5, §10), the back-pressure gate under a real overload (the 500 msg/s
  burst never reached it; `TvtDeviceApiIT` tests it), MQTTS, and a production host.

### 9.5 Re-run in M10 (2026-12-12)

Same driver, devices and scaling as above, with the M10 server (audit log, rate limits, metrics and continuous
aggregates on, TimescaleDB 2.32.3). Two runs on the same day: A with a 20-minute steady phase
(`100@1200,500@300,100@300`), then **B with the full hour** (`100@3600,500@300,100@300`, 14:14 to 15:24 UTC). The PC was on
mains power with sleep off; neither run had a stall (no gap over 30 s between probe rows). The local development stack of
this PC (about 0.7 GB) ran next to both in the same 3.8 GB Docker VM.

| | M4 | M10 run A | **M10 run B** |
|---|---|---|---|
| Steady 100 msg/s: valid time | 30.2 min in two windows | 20 min | **60 min, uninterrupted** |
| Messages sent / acked / failed | 187,415 / 187,332 / 82 | 119,998 / 119,998 / 0 | 359,999 / 359,999 / **0** |
| Ingest-to-storage p50 / p99 / max | 103 / 207 / 609 ms | 94 / 192 / 244 ms | 103 / **211** / 1,731 ms |
| Device ack p99 | 52 ms | 47 ms | 49 ms |
| tvt-server CPU avg, memory max | not sampled | 33 %, 1,547 MiB | 30 %, 1,609 MiB of 1,800 |
| PostgreSQL CPU avg, memory max | not sampled | 25 %, 292 MiB | 24 %, 521 MiB of 1,200 |
| WAL written / archived gzip | 242 / 73 KB/s | 253 / 72 KB/s | 257 / 79 KB/s |
| **Burst 500 msg/s, 5 min:** stored | 500.1 msg/s | 500.0 msg/s | **500.0 msg/s** |
| Messages sent / acked / failed, HTTP 429 | 149,998 / 149,998 / 0, 0 | 149,997 / 149,997 / 0, 0 | 149,998 / 149,998 / **0**, 0 |
| Ingest-to-storage p50 / p99 / max | 136 / 1,030 / 1,821 ms | 131 / 335 / 624 ms | 131 / **1,203** / 3,204 ms |
| Device ack p99 | 178 ms | 122 ms | 75 ms |
| tvt-server CPU avg / max | 54 % / 108 % | 64 % / 107 % | 60 % / 97 % |
| PostgreSQL CPU avg / max | 100 % / 319 % | 99 % / 162 % | 93 % / 134 % |
| **Cool-down 100 msg/s, 5 min:** p50 / p99 / max | 107 / 224 / 1,224 ms | 102 / 210 / 1,288 ms | 97 / 196 / 216 ms |
| Compression: live / full day smooth / full day noisy | 22× / 34× / 21× | 20× / 34× / 22× | 23× / 34× / 22× |
| Bytes per row: before / smooth / noisy | 165 / 5.0 / 8.1 | 171 / 5.0 / 7.9 | 171 / 5.0 / 7.9 |

- The throughput targets hold for a continuous hour, and the sizing in §9.3 does not change.
- Performance is the same as in M4, not better. The burst p99 differs between the two M10 runs (335 ms and 1,203 ms) with
  the same p50; the cause of the slower tail was not investigated. Plan with about 1.2 s p99 and single rows at 3 s in a
  burst on hardware like this.
- WAL archive failures: 0.
- Still not measured: the production host, the production memory settings, and a database that already holds months of
  data. Repeat this on the production host before go-live (`tvt_m4_loadtest_partial`).
## 10. Live update latency (M5, M10)

Run on 2026-12-10 with `node simulator/loadtest/ws-latency.mjs` (profile `100@60,500@300,100@60`, 1,000 devices:
800 MQTT and 200 HTTP, 4 keys, 5 % of the messages carry a `probe` key with the send time). It uses the same
throwaway compose project and memory scaling as §9 (project `tvt-wslatency`, Docker VM 4 vCPU / 3.9 GB). A
dashboard-like client (`simulator/loadtest/ws-probe.mjs`) signs in as the tenant administrator and holds one
`ENTITY_DATA` subscription over all 1,000 devices (latest value of `probe`, page size 1024) through nginx.
Latency = arrival of the WebSocket update minus the device's send time. The client and the simulator both run on the
Docker VM clock. Target (ARCHITECTURE.md): p99 under 2 s at 500 msg/s bursts.

| Phase | Rate | Samples | p50 | p95 | p99 | max |
|---|---|---|---|---|---|---|
| 1 (warm-up) | 100 msg/s, 60 s | 419 | 116 ms | 256 ms | 604 ms | 728 ms |
| 2 (burst) | 500 msg/s, 300 s | 7,599 | 148 ms | 301 ms | **509 ms** | 886 ms |
| 3 | 100 msg/s, 60 s | 303 | 115 ms | 191 ms | 219 ms | 285 ms |

- **Pass:** burst p99 509 ms, a quarter of the 2 s target. All messages were sent and acknowledged (no failures, no
  429); the WebSocket client got 8,189 updates and no error frames.
- The first minute includes JIT warm-up of a freshly installed server, which explains its higher p99.
- The PC stayed awake for the whole run (about 10 minutes); no gaps.
- Limits, as for §9: dev PC, memory about half of production, one subscriber. Many browsers on the same data were
  not tested; each adds one update per message per subscription (WEBSOCKET.md "Limits", `tvt_m5_ws_merge`).

**Re-run in M10 (2026-12-12)**, same profile and scaling, twice, with the local development stack running next to it:

| Phase | Run | Samples | p50 | p95 | p99 | max | p99 in M5 |
|---|---|---|---|---|---|---|---|
| 1 (warm-up), 100 msg/s, 60 s | A | 412 | 127 ms | 390 ms | 600 ms | 711 ms | 604 ms |
| | B | 407 | 126 ms | 237 ms | 462 ms | 546 ms | |
| 2 (burst), 500 msg/s, 300 s | A | 7,346 | 151 ms | 295 ms | **591 ms** | 1,023 ms | 509 ms |
| | B | 7,490 | 153 ms | 326 ms | **718 ms** | 1,305 ms | |
| 3, 100 msg/s, 60 s | A | 283 | 118 ms | 198 ms | 226 ms | 238 ms | 219 ms |
| | B | 284 | 124 ms | 197 ms | 220 ms | 233 ms | |

**Pass:** both burst p99 values are well under the 2 s target, and somewhat higher than in M5. Every probe message arrived
at the WebSocket client (7,899 in run A, 8,037 in run B).

## 11. CSP check (M5)

`tests/e2e/specs/widget-bundles.spec.ts` serves the production CSP (`deploy/nginx/snippets/tvt-security-headers.conf`)
to a real Chromium and opens a dashboard with one widget from each of the 20 in-scope bundles (2026-12-10):

- Production CSP: 0 violations, 0 widget errors.
- Without `'unsafe-eval'`: 175 blocked `eval` calls, all 20 widgets fail. `'unsafe-eval'` stays
  (`tvt_m1_csp_unsafe_eval`, docs/WIDGETS.md).

## 12. Outgoing mail (M6)

Email (alarm notifications, password reset, user activation, the *send email* rule node) goes through one SMTP
server, set **only** by environment variables in `deploy/.env`. The *Mail server* settings page is gone, the stored
CE `mail` settings are ignored, and `POST /api/admin/settings` with key `mail` answers 400. Rule nodes cannot carry
their own SMTP server either (docs/RULE_NODES.md).

| Variable | Default | Meaning |
|---|---|---|
| `TVT_MAIL_HOST` | empty | SMTP host. Empty = email off: in-app notifications still work; mail sends fail with *"Mail server is not configured"*. |
| `TVT_MAIL_PORT` | `587` (prod), `25` (server default) | SMTP port. |
| `TVT_MAIL_PROTOCOL` | `smtp` | `smtp` or `smtps` (TLS from the first byte, usually port 465). |
| `TVT_MAIL_USERNAME`, `TVT_MAIL_PASSWORD` | empty | SMTP login. The password is never returned by the API. |
| `TVT_MAIL_FROM` | empty | Sender address; must be allowed by the relay (SPF/DKIM of its domain). |
| `TVT_MAIL_STARTTLS` | `true` (prod) | STARTTLS on `smtp`. |
| `TVT_MAIL_TLS_VERSION` | `TLSv1.2` | Minimum TLS version for STARTTLS. |
| `TVT_MAIL_TIMEOUT_MS` | `10000` | Connect and read timeout. |

Change: edit `deploy/.env`, then `docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env up -d tvt-server`.
Check: as system administrator, `GET /api/admin/settings/mail` shows the environment values (no password,
`tvtManagedByEnvironment: true`), and `POST /api/admin/settings/testMail` (any body) sends a test message to the
administrator's own address through the environment server.

**Development and tests** use Mailpit (an SMTP catcher): `deploy/docker-compose.yml` runs it as `mailpit`, the
server sends to `mailpit:1025`, and the messages are at <http://127.0.0.1:8025>. Nothing leaves the PC.
`TvtNotificationsIT` starts its own Mailpit container; the F3 E2E reads the dev stack's Mailpit API.

**Notification channels:** in-app (WEB, the bell) and EMAIL only (`TVT_NOTIFICATION_DELIVERY_METHODS`, default
`WEB,EMAIL`; WEB cannot be removed). SMS, Slack, Microsoft Teams and the mobile app are not available; templates or
recipients using them are refused, and the system *Notifications* settings page (Slack and mobile app) is gone.

## 13. Metrics and monitoring (M9)

### 13.1 The metrics endpoint

`tvt-server` serves Prometheus metrics at `http://tvt-server:8080/actuator/prometheus`, inside the Docker network
only. It needs a bearer token:

```sh
# deploy/.env
TVT_METRICS_TOKEN=<openssl rand -hex 32>
```

Without a token the endpoint answers 404. nginx never forwards `/actuator` (SECURITY.md §5b). Check it from the host:

```sh
dc exec nginx sh -c 'wget -q -O - --header="Authorization: Bearer $TVT_METRICS_TOKEN" http://tvt-server:8080/actuator/prometheus' | grep ^tvt_
```

(The `nginx` container does not have the token. Paste it instead of `$TVT_METRICS_TOKEN`, or run the command from the
`prometheus` container.)

| Metric | What it shows |
|---|---|
| `tvt_usage_total{key="transport_msg_count"}`, `…transport_dp_count`, `…storage_dp_count`, `…re_exec_count`, `…tbel_exec_count`, `…email_exec_count`, `…created_alarms_count` | Counters behind the API usage page; `rate(...[5m])` is the ingest rate |
| `tvt_ingest_queue_depth`, `tvt_ingest_queue_capacity`, `tvt_ingest_gate_closed` | In-memory queue backlog and the back-pressure gate (DEVICE_API.md §6) |
| `tvt_ingest_http_rejected_total`, `tvt_ingest_mqtt_pauses_total`, `tvt_ingest_gate_closed_events_total` | Back-pressure events |
| `tvt_ws_sessions`, `tvt_ws_subscriptions` | Open WebSocket sessions and live subscriptions |
| `hikaricp_connections_active`, `…_idle`, `…_pending`, `…_max` | Database connection pool |
| `disk_free_bytes{path="/data"}`, `disk_total_bytes{…}` | Free space of the server's data volume and `/tmp` (`tvt.metrics.disk-paths`) |
| `tvt_db_size_bytes`, `tvt_db_telemetry_size_bytes` | Database and `ts_kv` size, refreshed at most every 60 s (`TVT_METRICS_DB_SIZE_CACHE_SECONDS`) |
| `jvm_*`, `process_*`, `system_cpu_usage` | JVM heap, GC, threads, CPU |

The database disk itself is not visible to `tvt-server`; `tvt_db_size_bytes` and the host check `disk-check.sh`
(§4.3) cover it.

### 13.2 Prometheus and Grafana (optional profile)

```sh
# deploy/.env: TVT_METRICS_TOKEN and TVT_GRAFANA_ADMIN_PASSWORD set; then
COMPOSE_PROFILES=letsencrypt,monitoring dc up -d     # or add monitoring to COMPOSE_PROFILES in deploy/.env
```

- Prometheus (`prom/prometheus:v3.13.7`, 512 MB) scrapes `tvt-server` every 15 s and keeps 15 days
  (`TVT_PROMETHEUS_RETENTION`), about 1–2 GB. It has no published port.
- Grafana (`grafana/grafana:12.4.17`, 256 MB) listens on `127.0.0.1:3000` (`TVT_GRAFANA_PORT`) only. It refuses to
  start without `TVT_GRAFANA_ADMIN_PASSWORD`. Reach it with an SSH tunnel:
  `ssh -L 3000:127.0.0.1:3000 <server>`, then open <http://localhost:3000>.
- The dashboard *Tanuvintech overview* is provisioned from `deploy/monitoring/grafana/dashboards/`: ingest rate,
  queue depth and back-pressure, WebSocket sessions, DB pool, disk free, database size, rule-engine executions, JVM
  heap and CPU.

The profile adds about 0.8 GB of memory at most. On the 8 GB server that is fine; leave it off if memory is tight.
Alerting is not set up: add rules in Grafana if you want mail on, for example, `tvt_ingest_gate_closed == 1` for
5 minutes or disk free below 20 %.
