// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
import test from 'node:test';
import assert from 'node:assert/strict';
import net from 'node:net';
import { encodeLength, encodeConnect, encodePublish, decodePackets, MqttClient, PACKET } from '../lib/mqtt.mjs';

test('remaining length varint (MQTT 3.1.1 §2.2.3 examples)', () => {
  assert.deepEqual([...encodeLength(0)], [0x00]);
  assert.deepEqual([...encodeLength(127)], [0x7f]);
  assert.deepEqual([...encodeLength(128)], [0x80, 0x01]);
  assert.deepEqual([...encodeLength(16383)], [0xff, 0x7f]);
  assert.deepEqual([...encodeLength(16384)], [0x80, 0x80, 0x01]);
});

test('CONNECT carries the access token as user name and no password', () => {
  const p = encodeConnect({ clientId: 'c1', username: 'TOKEN123', keepAlive: 30 });
  assert.equal(p[0], 0x10);
  const [[pk]] = decodePackets(p);
  assert.equal(pk.type, PACKET.CONNECT);
  assert.equal(pk.body.subarray(2, 6).toString(), 'MQTT');
  assert.equal(pk.body[6], 4); // protocol level 3.1.1
  assert.equal(pk.body[7], 0x82); // user name + clean session
  assert.equal(pk.body.readUInt16BE(8), 30);
  assert.ok(pk.body.toString().endsWith('TOKEN123'));
});

test('PUBLISH QoS 1 round trip through the decoder, split across chunks', () => {
  const p = encodePublish({ topic: 'v1/devices/me/telemetry', payload: '{"a":1}', qos: 1, packetId: 513 });
  assert.equal(p[0], 0x32);
  const [none, rest] = decodePackets(p.subarray(0, 5));
  assert.equal(none.length, 0);
  const [[pk], rest2] = decodePackets(Buffer.concat([rest, p.subarray(5)]));
  assert.equal(rest2.length, 0);
  assert.equal(pk.type, PACKET.PUBLISH);
  assert.equal((pk.flags >> 1) & 3, 1);
  assert.equal(pk.body.readUInt16BE(0), 23);
  assert.equal(pk.body.readUInt16BE(25), 513);
  assert.equal(pk.body.subarray(27).toString(), '{"a":1}');
});

test('client connects, gets PUBACK, and reports a refused CONNACK code', async () => {
  const server = net.createServer((s) => {
    let buf = Buffer.alloc(0);
    s.on('data', (c) => {
      const [pks, rest] = decodePackets(Buffer.concat([buf, c]));
      buf = rest;
      for (const pk of pks) {
        if (pk.type === PACKET.CONNECT) {
          const user = pk.body.subarray(pk.body.length - 4).toString();
          s.write(Buffer.from([0x20, 2, 0, user === 'good' ? 0 : 5]));
        } else if (pk.type === PACKET.PUBLISH) {
          const tlen = pk.body.readUInt16BE(0);
          s.write(Buffer.from([0x40, 2, pk.body[2 + tlen], pk.body[3 + tlen]]));
        }
      }
    });
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const port = server.address().port;
  try {
    const ok = new MqttClient({ host: '127.0.0.1', port, clientId: 'a', username: 'good' });
    await ok.connect();
    await ok.publish('v1/devices/me/telemetry', '{"t":1}', 1);
    await ok.publish('v1/devices/me/telemetry', '{"t":2}', 1);
    assert.equal(ok.inflight.size, 0);
    ok.end();
    const bad = new MqttClient({ host: '127.0.0.1', port, clientId: 'b', username: 'nope' });
    await assert.rejects(bad.connect(), (e) => e.code === 5);
  } finally {
    server.close();
  }
});
