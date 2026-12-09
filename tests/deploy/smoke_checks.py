# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
"""In-network checks for tests/deploy/smoke-tls.sh. Runs inside the stack's network (tvt-certbot image, which
ships python3), so it reaches nginx and tvt-server by service name. Trusts only the stack's own certificate
(/certs/tvt/fullchain.pem) and verifies the host name, as a device or browser would after trusting it.

Usage: python3 smoke_checks.py [all|fingerprints]
Env: TVT_DOMAIN, SMOKE_EMAIL, SMOKE_PASSWORD."""
import hashlib
import http.client
import json
import os
import socket
import ssl
import sys

DOMAIN = os.environ["TVT_DOMAIN"]
CA = "/certs/tvt/fullchain.pem"
fails = 0


def ok(msg):
    print(f"  ok   {msg}")


def bad(msg):
    global fails
    fails += 1
    print(f"  FAIL {msg}")


def check(cond, msg):
    ok(msg) if cond else bad(msg)


def tls_ctx(min_v=None, max_v=None, legacy=False):
    ctx = ssl.create_default_context(cafile=CA)
    if legacy:
        # Let this client offer old protocol versions, so a refusal comes from the server.
        ctx.set_ciphers("DEFAULT:@SECLEVEL=0")
    if min_v:
        ctx.minimum_version = min_v
    if max_v:
        ctx.maximum_version = max_v
    return ctx


def tls_socket(host, port, ctx):
    raw = socket.create_connection((host, port), timeout=10)
    return ctx.wrap_socket(raw, server_hostname=DOMAIN)


def cert_fp(host, port):
    # Fingerprint only (no trust check): during a renewal nginx and MQTTS briefly serve different certificates.
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    with tls_socket(host, port, ctx) as s:
        return hashlib.sha256(s.getpeercert(binary_form=True)).hexdigest()


class NginxHTTPS(http.client.HTTPSConnection):
    """Connects to the nginx service but verifies the certificate against TVT_DOMAIN, like a browser would."""

    def connect(self):
        self.sock = tls_socket("nginx", 443, self._context)


def https(method, path, body=None, headers=None):
    conn = NginxHTTPS(DOMAIN, 443, context=tls_ctx(), timeout=20)
    hdrs = {"Host": DOMAIN}
    hdrs.update(headers or {})
    conn.request(method, path, body=body, headers=hdrs)
    r = conn.getresponse()
    data = r.read()
    conn.close()
    return r, data


def mqtt_connect(sock, username):
    """MQTT 3.1.1 CONNECT with an access token as user name; returns the CONNACK return code."""
    client_id = b"tvt-smoke"
    user = username.encode()
    var_header = b"\x00\x04MQTT\x04\x82\x00\x3c"  # protocol name, level 4, flags: user name + clean session, keepalive 60
    payload = len(client_id).to_bytes(2, "big") + client_id + len(user).to_bytes(2, "big") + user
    rest = var_header + payload
    sock.sendall(b"\x10" + bytes([len(rest)]) + rest)
    resp = sock.recv(4)
    if len(resp) < 4 or resp[0] != 0x20:
        raise RuntimeError(f"no CONNACK, got {resp!r}")
    return resp[3]


def headers_check(r, where):
    h = {k.lower(): v for k, v in r.getheaders()}
    check("max-age=31536000" in h.get("strict-transport-security", ""), f"{where}: HSTS")
    csp = h.get("content-security-policy", "")
    check("default-src 'self'" in csp and "frame-ancestors 'self'" in csp and "object-src 'none'" in csp, f"{where}: CSP")
    check(h.get("x-frame-options") == "SAMEORIGIN", f"{where}: X-Frame-Options SAMEORIGIN")
    check(h.get("referrer-policy") == "strict-origin-when-cross-origin", f"{where}: Referrer-Policy")
    check(h.get("x-content-type-options") == "nosniff", f"{where}: X-Content-Type-Options")
    check(h.get("server") == "nginx", f"{where}: no nginx version in Server header ({h.get('server')})")


def main():
    if sys.argv[1:] == ["fingerprints"]:
        print(f"nginx={cert_fp('nginx', 443)} mqtts={cert_fp('tvt-server', 8883)}")
        return 0

    print("== HTTP (port 80)")
    c = http.client.HTTPConnection("nginx", 80, timeout=10)
    c.request("GET", "/devices?x=1", headers={"Host": DOMAIN})
    r = c.getresponse(); r.read()
    check(r.status == 301 and r.getheader("Location") == f"https://{DOMAIN}/devices?x=1",
          f"HTTP redirects to HTTPS ({r.status} {r.getheader('Location')})")
    c.request("GET", "/.well-known/acme-challenge/not-there", headers={"Host": DOMAIN})
    r = c.getresponse(); r.read()
    check(r.status == 404, f"ACME challenge path is served on HTTP, not redirected ({r.status})")
    c.close()

    print("== HTTPS (port 443)")
    r, body = https("GET", "/")
    check(r.status == 200 and b"<title>Tanuvintech</title>" in body, f"UI index over HTTPS ({r.status})")
    headers_check(r, "index.html")
    r, _ = https("GET", "/assets/tvt/favicon.svg")
    check(r.status == 200, f"static asset ({r.status})")
    headers_check(r, "static asset")
    r, _ = https("GET", "/api/auth/user")
    check(r.status == 401, f"API without token is 401 ({r.status})")
    headers_check(r, "API")
    r, _ = https("GET", "/docs/anything")
    check(r.status == 200, f"/docs placeholder ({r.status})")

    print("== Login with the production seed sysadmin")
    r, body = https("POST", "/api/auth/login",
                    body=json.dumps({"username": os.environ["SMOKE_EMAIL"], "password": os.environ["SMOKE_PASSWORD"]}),
                    headers={"Content-Type": "application/json"})
    token = json.loads(body).get("token") if r.status == 200 else None
    check(token is not None, f"login ({r.status})")
    if token:
        r, body = https("GET", "/api/auth/user", headers={"X-Authorization": f"Bearer {token}"})
        user = json.loads(body) if r.status == 200 else {}
        check(user.get("authority") == "SYS_ADMIN" and user.get("email") == os.environ["SMOKE_EMAIL"],
              f"token works, user is the seed SYS_ADMIN ({r.status})")
    r, _ = https("POST", "/api/auth/login", body=json.dumps({"username": "sysadmin@tanuvintech.local", "password": "x" * 12}),
                 headers={"Content-Type": "application/json"})
    check(r.status == 401, f"demo sysadmin does not exist in production ({r.status})")

    print("== TLS versions (nginx 443, MQTTS 8883)")
    for host, port in (("nginx", 443), ("tvt-server", 8883)):
        for name, ver in (("TLS 1.0", ssl.TLSVersion.TLSv1), ("TLS 1.1", ssl.TLSVersion.TLSv1_1)):
            try:
                with tls_socket(host, port, tls_ctx(ver, ver, legacy=True)):
                    bad(f"{host}:{port} accepted {name}")
            except (ssl.SSLError, ConnectionError, OSError):
                ok(f"{host}:{port} refuses {name}")
        with tls_socket(host, port, tls_ctx(ssl.TLSVersion.TLSv1_2, ssl.TLSVersion.TLSv1_2)) as s:
            check(s.version() == "TLSv1.2" and "ECDHE" in s.cipher()[0], f"{host}:{port} TLS 1.2 with {s.cipher()[0]}")
    with tls_socket("nginx", 443, tls_ctx(ssl.TLSVersion.TLSv1_3)) as s:
        check(s.version() == "TLSv1.3", "nginx:443 TLS 1.3")

    print("== MQTT")
    nginx_fp, mqtts_fp = cert_fp("nginx", 443), cert_fp("tvt-server", 8883)
    check(nginx_fp == mqtts_fp, "MQTTS serves the same certificate as nginx")
    with tls_socket("tvt-server", 8883, tls_ctx()) as s:
        ok("MQTTS certificate verifies for the domain name")
        rc = mqtt_connect(s, "not-a-device-token")
        check(rc in (4, 5), f"MQTTS CONNECT with an unknown token answered with CONNACK refused (rc={rc})")
    with socket.create_connection(("tvt-server", 1883), timeout=10) as s:
        rc = mqtt_connect(s, "not-a-device-token")
        check(rc in (4, 5), f"plain MQTT 1883 (D14 on) answers CONNACK refused (rc={rc})")

    return 1 if fails else 0


if __name__ == "__main__":
    sys.exit(main())
