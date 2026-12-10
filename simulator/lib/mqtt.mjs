// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// A small MQTT 3.1.1 client (CONNECT, PUBLISH QoS 0/1, PUBACK, SUBSCRIBE, PINGREQ, DISCONNECT) on node:net, so the
// simulator has no third-party dependencies. It implements only what a device on the Tanuvintech Device API needs.
import net from 'node:net';
import { EventEmitter } from 'node:events';

export const PACKET = { CONNECT: 1, CONNACK: 2, PUBLISH: 3, PUBACK: 4, SUBSCRIBE: 8, SUBACK: 9, PINGREQ: 12, PINGRESP: 13, DISCONNECT: 14 };

export const CONNACK_CODES = {
  0: 'accepted', 1: 'unacceptable protocol version', 2: 'identifier rejected', 3: 'server unavailable',
  4: 'bad user name or password', 5: 'not authorized',
};

export function encodeLength(n) {
  const out = [];
  do {
    let b = n % 128;
    n = Math.floor(n / 128);
    if (n > 0) b |= 0x80;
    out.push(b);
  } while (n > 0);
  return Buffer.from(out);
}

function str(s) {
  const b = Buffer.from(s, 'utf8');
  const len = Buffer.alloc(2);
  len.writeUInt16BE(b.length);
  return Buffer.concat([len, b]);
}

function u16(n) {
  const b = Buffer.alloc(2);
  b.writeUInt16BE(n);
  return b;
}

function packet(firstByte, body) {
  return Buffer.concat([Buffer.from([firstByte]), encodeLength(body.length), body]);
}

export function encodeConnect({ clientId, username, password, keepAlive = 60, clean = true }) {
  let flags = clean ? 0x02 : 0;
  const payload = [str(clientId)];
  if (username != null) { flags |= 0x80; payload.push(str(username)); }
  if (password != null) { flags |= 0x40; payload.push(str(password)); }
  const vh = Buffer.concat([str('MQTT'), Buffer.from([4, flags]), u16(keepAlive)]);
  return packet(PACKET.CONNECT << 4, Buffer.concat([vh, ...payload]));
}

export function encodePublish({ topic, payload, qos = 0, packetId = 0 }) {
  const parts = [str(topic)];
  if (qos > 0) parts.push(u16(packetId));
  parts.push(Buffer.isBuffer(payload) ? payload : Buffer.from(payload, 'utf8'));
  return packet((PACKET.PUBLISH << 4) | (qos << 1), Buffer.concat(parts));
}

export function encodePuback(packetId) {
  return packet(PACKET.PUBACK << 4, u16(packetId));
}

export function encodeSubscribe(packetId, filter, qos = 1) {
  return packet((PACKET.SUBSCRIBE << 4) | 0x02, Buffer.concat([u16(packetId), str(filter), Buffer.from([qos])]));
}

/** Splits a byte stream into MQTT packets. Returns [packets, rest]. */
export function decodePackets(buf) {
  const packets = [];
  let off = 0;
  while (buf.length - off >= 2) {
    let mult = 1, len = 0, i = off + 1, b;
    do {
      if (i >= buf.length) return [packets, buf.subarray(off)];
      b = buf[i++];
      len += (b & 0x7f) * mult;
      mult *= 128;
    } while (b & 0x80);
    if (buf.length - i < len) break;
    packets.push({ type: buf[off] >> 4, flags: buf[off] & 0x0f, body: buf.subarray(i, i + len) });
    off = i + len;
  }
  return [packets, buf.subarray(off)];
}

export class MqttClient extends EventEmitter {
  constructor({ host, port = 1883, clientId, username, password, keepAlive = 60, connectTimeoutMs = 15000 }) {
    super();
    Object.assign(this, { host, port, clientId, username, password, keepAlive, connectTimeoutMs });
    this.nextId = 1;
    this.inflight = new Map();
    this.connected = false;
    this.rest = Buffer.alloc(0);
  }

  connect() {
    return new Promise((resolve, reject) => {
      const sock = net.connect({ host: this.host, port: this.port });
      this.sock = sock;
      sock.setNoDelay(true);
      const timer = setTimeout(() => { sock.destroy(); reject(new Error('connect timeout')); }, this.connectTimeoutMs);
      let settled = false;
      const fail = (e) => { if (!settled) { settled = true; clearTimeout(timer); reject(e); } };
      sock.on('connect', () => sock.write(encodeConnect(this)));
      sock.on('error', (e) => { fail(e); this.emit('error', e); });
      sock.on('close', () => {
        const was = this.connected;
        this.connected = false;
        clearInterval(this.pinger);
        for (const [, p] of this.inflight) p.reject(new Error('connection closed'));
        this.inflight.clear();
        fail(new Error('connection closed before CONNACK'));
        if (was) this.emit('close');
      });
      sock.on('data', (chunk) => {
        const [packets, rest] = decodePackets(this.rest.length ? Buffer.concat([this.rest, chunk]) : chunk);
        this.rest = rest;
        for (const p of packets) {
          if (p.type === PACKET.CONNACK) {
            const code = p.body[1];
            if (code === 0) {
              settled = true;
              clearTimeout(timer);
              this.connected = true;
              this.pinger = setInterval(() => this.sock.write(Buffer.from([PACKET.PINGREQ << 4, 0])), this.keepAlive * 500);
              resolve(this);
            } else {
              const e = new Error('CONNACK ' + code + ' (' + (CONNACK_CODES[code] || '?') + ')');
              e.code = code;
              fail(e);
              sock.destroy();
            }
          } else this.onPacket(p);
        }
      });
    });
  }

  onPacket(p) {
    if (p.type === PACKET.PUBACK || p.type === PACKET.SUBACK) {
      const id = p.body.readUInt16BE(0);
      const w = this.inflight.get(id);
      if (w) {
        this.inflight.delete(id);
        w.resolve(p);
      }
    } else if (p.type === PACKET.PUBLISH) {
      const qos = (p.flags >> 1) & 3;
      const tlen = p.body.readUInt16BE(0);
      const topic = p.body.subarray(2, 2 + tlen).toString('utf8');
      let off = 2 + tlen;
      if (qos > 0) {
        const id = p.body.readUInt16BE(off);
        off += 2;
        this.sock.write(encodePuback(id));
      }
      this.emit('message', topic, p.body.subarray(off).toString('utf8'));
    }
  }

  takeId() {
    for (let i = 0; i < 65535; i++) {
      const id = this.nextId;
      this.nextId = this.nextId === 65535 ? 1 : this.nextId + 1;
      if (!this.inflight.has(id)) return id;
    }
    throw new Error('no free packet id');
  }

  /** QoS 0 resolves once written; QoS 1 resolves on PUBACK. */
  publish(topic, payload, qos = 1) {
    if (!this.connected) return Promise.reject(new Error('not connected'));
    if (qos === 0) {
      return new Promise((resolve) => this.sock.write(encodePublish({ topic, payload }), () => resolve()));
    }
    const packetId = this.takeId();
    return new Promise((resolve, reject) => {
      this.inflight.set(packetId, { resolve, reject });
      this.sock.write(encodePublish({ topic, payload, qos: 1, packetId }));
    });
  }

  subscribe(filter, qos = 1) {
    const packetId = this.takeId();
    return new Promise((resolve, reject) => {
      this.inflight.set(packetId, { resolve, reject });
      this.sock.write(encodeSubscribe(packetId, filter, qos));
    });
  }

  end() {
    if (this.sock && !this.sock.destroyed) {
      if (this.connected) this.sock.write(Buffer.from([PACKET.DISCONNECT << 4, 0]));
      this.sock.end();
    }
  }
}
