# Tanuvintech website hosting guide: AWS (Tanglish)

23 Dec 2026-la ezhudhinadhu. Full technical details: [OPERATIONS.md](OPERATIONS.md).

Example-la `iot.unga-domain.com`, `SERVER_IP` nu irukkura edathula unga real address podu.
Commands enga run pannanum nu ovvoru box-kku mela irukku: **PC** (PowerShell) illa **SERVER**.

## Eppadi work aagum

```
Customer browser / app --https 443--+
                                    +--> unga server (Ubuntu + Docker) --> database + daily backup
Device (ESP32 etc.) --MQTTS 8883----+
```

Orey oru server podhum: AWS **Lightsail**, Mumbai region. Lightsail-na AWS-oda fixed maasa vilai server. Website, server program, database, https certificate, backup ellam Docker-la thaanaa odum.

## Step 0: Munnaadi venum

| Enna | Edhukku |
|---|---|
| Lawyer kitta "OK" (keezha "Problems" 1) | Customers-kku open pannura munnaadi |
| Domain (example `unga-domain.com`) | Website address |
| AWS account + card | Server |
| Brevo account | Password reset, alarm mail |
| Map tile provider account (MapTiler maathiri) | Dashboard-la map use pannina mattum |
| Password manager (Bitwarden maathiri) | Ellaa passwords-um |

Domain, server, account ellam **company peru + company email**-la edu. Ovvondrulayum 2-step login on pannu.

### Domain vaanguradhu

1. Cloudflare, Namecheap, GoDaddy, Hostinger edhulayaavadhu company email-la account open pannu, 2-step login on pannu.
2. Name search pannu (example `.com`, illana `.in`). Orey domain podhum: website, `iot.` platform, mail ellam adhukkulaye.
3. Vaangura munnaadi **renewal price** paaru. Hosting, website builder, email, SSL extras vendaam.
4. Owner details company perula, sariyaana email-oda podu. WHOIS privacy, **auto-renew** on pannu.
5. Verification mail vandha udane click pannu.
6. Brand name-a vera yaaravadhu register pannirukkaangala nu <https://tmrsearch.ipindia.gov.in/>-la paaru.

Devices-la indha address irukkum; pinnaadi maathina ovvoru device-aiyum maathanum. So name-a yosichu mudivu pannu.

### Maasa selavu (23 Dec 2026 nilavaram, tax thaniya)

| Enna | Selavu |
|---|---|
| Lightsail server (4 vCPU, 8 GB, 320 GB disk, IP address) | $84 |
| Automatic snapshots (server backup) | 1 GB-kku $0.05. Example: 60 GB = $3 |
| Mail (Brevo) | oru naalaikku 300 varai free |
| Domain (varusham), map provider, lawyer | thaniya |

Vaangura munnaadi vilaiya andha site-la thirumba paaru.

Idhe 8 GB-la 2 vCPU plan $44-kku irukku. Namma load test 4 vCPU alavukku thaan; 2 vCPU-la test pannala. Adhanaala 4 vCPU edu.

### AWS account

1. <https://aws.amazon.com> > Create account: company email, company peru, card.
2. Plan kekkumbodhu **Paid plan** edu. Free plan 6 maasathula illa credits theerndhadhum mudiyum, account-e close aagum: customers
   website-kku adhu aagaadhu.
3. Root login-ku **MFA** (2-step) on pannu.
4. Billing > Budgets-la maasam $100 budget podu: adha thaandina mail varum.

## Step 1: SSH key (PC)

Server-kku password illaama safe-a poga oru key.

```powershell
ssh-keygen -t rsa -b 4096
```

Kelvikku Enter; passphrase onnu podu. "Overwrite (y/n)?" nu ketta **n** podu: unga kitta already key irukku, adhaye use pannu.

Key irukkura folder-a thira. `id_rsa.pub` file-a Step 2-la upload pannuvom:

```powershell
explorer $env:USERPROFILE\.ssh
```

## Step 2: Server create pannu (AWS Lightsail website)

<https://lightsail.aws.amazon.com> > **Create instance**

1. Region: **Mumbai (ap-south-1)**
2. Platform: **Linux/Unix**, **OS Only**, **Ubuntu 24.04 LTS**
3. SSH key: **Upload key** > `id_rsa.pub`
4. **Automatic snapshots** on pannu
5. Plan: **Compute-optimized**, **$84: 4 vCPU, 8 GB RAM, 320 GB**. 8 GB-la 2 vCPU plan-um irukku; adhu illa.
6. Name: `tanuvintech` > Create

**Static IP (kattaayam):** Networking > **Create static IP** > Mumbai > indha instance-kku attach. Adhu thaan `SERVER_IP`.
Idhu illana server stop/start pannumbodhu IP maarum. Attach pannirundha free.

**Firewall (kattaayam):** instance > **Networking** > IPv4 Firewall. Idhu mattum irukkanum:

| Port | Yaarukku |
|---|---|
| 22 (SSH) | "Restrict to IP address": unga office/veedu IP. "Allow Lightsail browser SSH" tick |
| 80, 443 | All |
| 8883 (Custom, TCP) | All |

22-kku pazhaya "Any IP" rule irundha azhi: rendu rule irundha loose-aana rule thaan work aagum. Adhe page-la **IPv6 networking off**
pannu: IPv6-kku thani firewall, adha thaniya paathukka vendaam. Server-kulla irukkura `ufw` firewall-a nambaadha: Docker open
pannura ports-a adhu thadukkaadhu.

## Step 3: Domain-a server-kku kaattu

Domain vaangina edathula DNS settings-la:

| Type | Name | Value |
|---|---|---|
| A | `iot` | `SERVER_IP` |

Check (PC). `SERVER_IP` varanum; sila nimisham aagalaam:

```powershell
Resolve-DnsName iot.unga-domain.com
```

Idhu sariya vara varaikkum Step 7 start pannaadha: https certificate kedaikkaadhu.

## Step 4: Mail (Brevo)

1. Brevo > Senders & Domains > unga domain add pannu. Kudukkura DNS records-a Step 3 edathulaye podu > Verify.
2. Brevo > SMTP & API > **SMTP key** create pannu. Idhu password; password manager-la vai.

AWS-la mail port 25 block. Adhanaala port **2525** use pannuvom.

## Step 5: Server ready pannu (SERVER)

PC-la irundhu ulla po:

```powershell
ssh ubuntu@SERVER_IP
```

Ulla ponadhum admin aagu. **Ovvoru thadava login pannumbodhum idha mudhalla podu:**

```sh
sudo -i
```

Docker install (Docker-oda official steps):

```sh
apt update && apt upgrade -y
apt install -y ca-certificates curl
install -m 0755 -d /etc/apt/keyrings
curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
chmod a+r /etc/apt/keyrings/docker.asc
tee /etc/apt/sources.list.d/docker.sources <<EOF
Types: deb
URIs: https://download.docker.com/linux/ubuntu
Suites: $(. /etc/os-release && echo "$VERSION_CODENAME")
Components: stable
Architectures: $(dpkg --print-architecture)
Signed-By: /etc/apt/keyrings/docker.asc
EOF
apt update
apt install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
```

Memory safety (2 GB swap), security updates thaanaa. Ovvoru line-a thaniya run pannu; kelvi vandha **Yes**:

```sh
fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
echo '/swapfile none swap sw 0 0' >> /etc/fstab
apt install -y unattended-upgrades && dpkg-reconfigure -plow unattended-upgrades
reboot
```

## Step 6: Website files-a server-kku anuppu (PC)

**Git Bash**-la (project folder `tanuvintech-iot`):

```sh
bash deploy/scripts/make-release.sh
```

Idhu `LOKI\tanuvintech-release.tar.gz` (sumaar 375 MB) create pannum. Passwords, local settings adhula pogaadhu.
Code maathina apparam package pannina, mudhalla build pannanum (OPERATIONS.md 2.2).

PowerShell-la:

```powershell
scp C:\Users\sloke\Downloads\LOKI\tanuvintech-release.tar.gz ubuntu@SERVER_IP:/home/ubuntu/
```

## Step 7: Settings, start (SERVER)

Ovvoru line-a thaniya run pannu. Password-a copy pannina apparam mattum `nano` line.

```sh
mv /home/ubuntu/tanuvintech-release.tar.gz /opt/
cd /opt && tar -xzf tanuvintech-release.tar.gz && cd tanuvintech
cp deploy/.env.example deploy/.env && chmod 600 deploy/.env
openssl rand -base64 32     # database password: idha copy pannu
nano deploy/.env
```

Indha lines-a maathu. `< >` rendum eduthudanum:

| Line | Value |
|---|---|
| `TVT_DOMAIN=` | `iot.unga-domain.com` |
| `TVT_LETSENCRYPT_EMAIL=` | unga email |
| `TVT_LETSENCRYPT_AGREE_TOS=` | Let's Encrypt agreement padichutu `yes` |
| `TVT_LETSENCRYPT_STAGING=` | mudhal test-kku `true` |
| `TVT_DB_PASSWORD=` | mela generate pannadhu. Apparam maathaadha |
| `TVT_SEED_SYSADMIN_EMAIL=` | mudhal admin email (`@tanuvintech.local` koodaadhu) |
| `TVT_SEED_SYSADMIN_PASSWORD=` | pudhu strong password |
| `TVT_MQTT_PLAIN_BIND=` | `127.0.0.1` (devices secure 8883 mattum use pannum) |
| `TVT_MAIL_HOST=` | `smtp-relay.brevo.com` |
| `TVT_MAIL_PORT=` | `2525` |
| `TVT_MAIL_USERNAME=` | Brevo SMTP login |
| `TVT_MAIL_PASSWORD=` | Brevo SMTP key |
| `TVT_MAIL_FROM=` | `alerts@unga-domain.com` |
| `TVT_MAP_TILE_URL=`, `TVT_MAP_TILE_ATTRIBUTION=` | map provider kudukkuradhu (map use pannina) |
| `TVT_GRAFANA_ADMIN_PASSWORD=` | edhavadhu random password (ippo use aagaadhu) |

Save: Ctrl+O, Enter, Ctrl+X. Indha file-oda copy-a password manager-la vai; idhu backup-la **varaadhu**.

Start (ovvoru line-a thaniya):

```sh
echo "alias dc='docker compose -f /opt/tanuvintech/deploy/docker-compose.prod.yml'" >> ~/.bashrc && . ~/.bashrc
dc up -d --build
dc logs -f tvt-server       # mudhal thadava sila nimisham. Veliya vara Ctrl+C
dc ps                       # tvt-server, postgres "healthy" aaganum
dc logs --tail 30 certbot   # certificate kedachucha
```

`https://iot.unga-domain.com` thira. Staging-la irukkuradhaala browser warning **varanum**, adhu sari. Ippo real
certificate:

```sh
sed -i 's/^TVT_LETSENCRYPT_STAGING=.*/TVT_LETSENCRYPT_STAGING=false/' deploy/.env
D=$(grep '^TVT_DOMAIN=' deploy/.env | cut -d= -f2)
dc run --rm --entrypoint certbot certbot certonly --webroot -w /var/www/certbot --cert-name "$D" -d "$D" \
  --force-renewal --non-interactive --deploy-hook /opt/tvt/deploy-hook.sh
dc up -d certbot
deploy/scripts/mqtts-cert-reload.sh
```

5 nimisham kazhichu page-a reload pannu: warning illaama lock icon varanum.

## Step 8: Mudhal login

1. Admin email/password vechu login > **password maathu** > 2-step login on pannu.
2. Server-la mudhal password-a azhi: `nano deploy/.env` > `TVT_SEED_SYSADMIN_PASSWORD=` kaali pannu.
3. **Tenants > +**: ovvoru company customer-kkum oru tenant. Adhukku tenant admin user create pannu; activation
   mail varudha nu paaru. Mail varudhuna Step 4 sari.
4. Oru test tenant-la device, dashboard, alarm create panni full-a use panni paaru.

## Step 9: Thaanaa odura velaigal (SERVER)

`crontab -e` thirandhu keezha paste pannu:

```cron
15 4 * * *   cd /opt/tanuvintech && deploy/scripts/mqtts-cert-reload.sh >> /var/log/tvt-cert.log 2>&1
*/30 * * * * cd /opt/tanuvintech && deploy/scripts/disk-check.sh >> /var/log/tvt-disk.log 2>&1
```

- **Backup:** dhinamum thaanaa server-kulla edukkum. Aana server-e pona adhuvum pogum. Adhaan Step 2-la Automatic snapshots
  on pannom: kadaisi 7 naal copy irukkum. Server-a delete panna andha snapshots-um pogum. Customers vandha apparam vera
  idathukku copy (OPERATIONS.md 4.4) set pannu.
- **Restore test:** customers varumunnaadi oru thadava backup-la irundhu thirumba eduthu paaru (OPERATIONS.md 5.1).
- **Site down alert:** UptimeRobot maathiri service-la website address podu; down aana mail varum.
- **Disk:** maasam oru thadava `df -h`, `/var/log/tvt-disk.log` paaru.

## Step 10: Customers-kku open pannura munnaadi

- [ ] Lawyer OK
- [ ] Privacy policy, Terms of Service pages website-la irukku
- [ ] https lock icon varudhu; mail varudhu
- [ ] Rendu test tenant: onnoda data innonnula theriyala
- [ ] Oru real device 8883 vazhiya data anuppudhu
- [ ] Backup restore test mudinjadhu
- [ ] Tamil texts-a oru aal padichu paathaachu (ellam machine translation)
- [ ] Mudhalla 1-2 friendly customers oru maasam free-a use pannattum

## Pudhu version podura vidham

PC-la build + `make-release.sh`, `scp`. Apparam SERVER-la:

```sh
cd /opt/tanuvintech && dc exec backup backup-dump.sh      # mudhalla backup
mv /home/ubuntu/tanuvintech-release.tar.gz /opt/
cd /opt && tar -xzf tanuvintech-release.tar.gz && cd tanuvintech
dc up -d --build && dc ps
```

`deploy/.env`, certificates, database appadiye irukkum. 1-3 nimisham website down aagum; raathiri pannu.

## Edhavadhu work aagalana

| Problem | Paakka vendiyadhu |
|---|---|
| Website thirakkala | `dc ps`; Lightsail firewall 80/443; DNS |
| Certificate varala | `dc logs certbot`; DNS IP sariya; port 80 open-a |
| 502 page | server innum start aagudhu: 2-3 nimisham wait, `dc logs --tail 50 tvt-server` |
| Mail varala | port 2525-a; Brevo-la domain verified-a; `dc logs tvt-server \| grep -i mail` |
| Device connect aagala | port 8883, TLS on, sariyaana access token |

## Problems: customers use pannumbodhu enna varalaam

1. **Legal (perusu).** Website code ThingsBoard CE 4.3.1.9, Apache-2.0: commercial-a use pannalaam, LICENSE/NOTICE
   files irukkanum (irukku). Mudhalla unga ThingsBoard **Cloud** account-a paathu dhaan plan pannom. Home page-um 7 API paths-um
   apdi vandhadhu; 24 Dec 2026 andru namma sondha design-aa maathittom, aana Cloud account use pannadhu nadandhadhu dhaan. Andha Cloud terms
   clause 3.2: (a) service-a copy panna koodaadhu, (b) reverse engineer panna koodaadhu, (e) ThingsBoard Cloud-oda
   potti podura business-kkaaga service-a use panna koodaadhu. License-kkum idhukkum sambandham illa; idhu nee accept
   pannina contract. Claim varaadhu nu yaarum sollamudiyaadhu.
2. **Security updates.** ThingsBoard 4.4 mudhal license maariduchu, so namma 4.3.x-la nikkurom. 4.3.x updates niruthitta
   security fixes naama thaan pannanum.
3. **Orey server.** Server down aana ellaa customers-kkum down. "99.9% uptime" nu contract-la ezhudhaadha.
4. **Disk.** Full load-la (100 msg/second) oru varushathula database mattum 120-157 GB; 320 GB disk-la
   backups-um serndhu varum, so disk alert-a paathukko. Konjam customers-na romba naal podhum.
5. **Customer data.** Email, phone, location ellam vechirukkom: leak aana unga company poruppu. India DPDP Act-oda
   main rules 13 May 2027-la irundhu. Privacy policy, customer contract-la data clause venum.
6. **Maps.** Free OpenStreetMap server commercial use-kku illa; block pannalaam. Paid tile provider podu.
7. **Mail limit.** Brevo free-la oru naalaikku 300 mail. Alarm adhigam vandha theerndhu poidum; paid plan edu.
8. **Safety-critical use koodaadhu.** Alarm late-a varalaam, varaamalum pogalaam. Fire, medical maathiri
   vishayathukku idha mattum nambakoodaadhu nu Terms-la ezhudhu.
9. **Test pannaadhadhu.** PC-la 100 msg/s load test pass. Real server-la, maasakkanakkaana data-voda innum illa.
   Adhaan mudhalla 1-2 customers.

## Sources

- ThingsBoard Cloud terms (clause 3.2): <https://thingsboard.io/products/paas/terms-of-use/>
- Lightsail plans, vilai: <https://docs.aws.amazon.com/lightsail/latest/userguide/amazon-lightsail-bundles.html>
- Snapshot vilai, 7 naal: <https://docs.aws.amazon.com/lightsail/latest/userguide/amazon-lightsail-faq-snapshots.html>
- SSH key upload: <https://docs.aws.amazon.com/lightsail/latest/userguide/lightsail-how-to-set-up-ssh.html>
- Static IP: <https://docs.aws.amazon.com/lightsail/latest/userguide/lightsail-create-static-ip.html>
- Lightsail firewall: <https://docs.aws.amazon.com/lightsail/latest/userguide/understanding-firewall-and-port-mappings-in-amazon-lightsail.html>
- AWS Free / Paid plan: <https://docs.aws.amazon.com/awsaccountbilling/latest/aboutv2/free-tier-plans.html>
- AWS mail port 25 block: <https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/ec2-resource-limits.html>
- Brevo ports: <https://developers.brevo.com/docs/smtp-integration>
- Brevo free limit: <https://www.brevo.com/free-smtp-server>
- Docker install: <https://docs.docker.com/engine/install/ubuntu/>
- Docker and ufw: <https://docs.docker.com/engine/network/packet-filtering-firewalls/>
- OpenStreetMap: <https://osmfoundation.org/wiki/Licence_and_Legal_FAQ>
- DPDP dates: <https://www.legal500.com/firms/237811-saga-legal/c-india/news-and-developments/the-privacy-timer-starts-now-analysing-the-dpdp-rules-and-its-18-month-countdown>
