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
| `postgres` | `timescale/timescaledb:2.22.1-pg16` | PostgreSQL 16 + TimescaleDB, tuned for 8 GB, WAL archiving | none |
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

For a first dry run, set `TVT_LETSENCRYPT_STAGING=true`. You get an untrusted certificate, but the Let's Encrypt
production rate limits (5 failed validations per hour, 5 duplicate certificates per week) stay untouched. Then follow
§3.3 to switch to a real certificate.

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
# Off-site copy of backups (example, see §4.4)
0 5 * * *   rsync -a --delete /opt/tanuvintech/deploy/backups/ backup-host:/srv/tvt-backups/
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

By default, backups sit on the same disk as the database (LEDGER `tvt_m1_backup_disk`, unmeasured until the M4 load
test). With a year of telemetry, the database is 85–135 GB. Three dumps, one base backup and a week of WAL can
exceed what is left on a 200 GB disk. Do one or both of the following:

- Mount a second volume and set `TVT_BACKUP_DIR` to it (an absolute path, for example `/mnt/backups`).
- Lower `TVT_BACKUP_KEEP_DUMPS` to 1–2 and rely on the off-site copy for older dumps.

### 4.3 Monitoring

`deploy/scripts/disk-check.sh` (cron, §2.6) fails when the disk holding the backups or the Docker data root is above
`TVT_DISK_ALERT_PERCENT` (default 80 %). It also fails when the last dump is older than 26 hours. See §6 for the
size queries.

### 4.4 Off-site copies

A backup on the same machine does not survive losing that machine. Copy `deploy/backups/` off the server every
day, for example with `rsync` to another host, or with `restic`/`borg` to object storage. If the target is not
under your control, encrypt the copy: the backups are not encrypted and contain all tenant data.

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

### 7.2 TimescaleDB minor version

1. Change the image tag in `deploy/docker-compose.prod.yml` (the `postgres` service) and in
   `deploy/backup/Dockerfile`. They must match.
2. Run:

   ```sh
   dc build backup && dc up -d postgres backup
   dc exec postgres psql -X -U tanuvintech -d tanuvintech -c "ALTER EXTENSION timescaledb UPDATE"
   dc restart tvt-server
   ```

Dumps made before the update need the old version to restore (§5.1). Keep the old image until a new dump exists.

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
| Restore test | `bash tests/deploy/restore-test.sh` | Policies on the real `ts_kv` schema; compression and retention jobs; dump → new server and same server; PITR to a timestamp |
| TLS smoke test | `bash tests/deploy/smoke-tls.sh` | Full production stack with a self-signed certificate: production seed guard, redirect, headers, TLS 1.2+ (443 and 8883), seed login, MQTT/MQTTS CONNACK, PostgreSQL tuning, WAL archiving, JVM heap, memory limits, backups, certificate renewal for nginx and MQTTS |

Both use throwaway compose projects (`tvt-restoretest`, `tvt-smoke`) on high host ports and remove everything at
the end (`KEEP=1` keeps it for inspection). They need about 2 GB of free RAM for Docker. The smoke test also needs
the built jar and UI.
