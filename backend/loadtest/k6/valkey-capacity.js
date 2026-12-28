import exec from 'k6/execution';
import { Counter } from 'k6/metrics';
import redis from 'k6/x/redis';
import { compareSnapshots, readValkey, resetValkeyStats } from './lib/server-stats.js';

const ROOMS = Number(__ENV.ROOMS || 20);
const INSTANCES = Number(__ENV.INSTANCES || 2);
const DURATION = __ENV.DURATION || '40s';
const LABEL = __ENV.LABEL || `capacity-r${ROOMS}-i${INSTANCES}`;
const VALKEY_URL = `redis://${__ENV.VALKEY_ADDR || 'valkey:6379'}`;

const PLAYERS_PER_ROOM = 9;
const ROOM_TICKS_PER_SECOND = 10;
const STEERS_PER_TICK = PLAYERS_PER_ROOM;
const DELTAS_PER_TICK = 2;
const SNAPSHOT_SECONDS_PER_ROOM = 10;
const OUTBOUND_SECONDS_PER_ROOM = 4;
const OUTBOUND_PER_PERIOD = 3;

const ROOM_EVENTS_MAX_LENGTH = '1000';
const ROOM_EVENTS_TTL_MILLIS = '600000';
const ROOM_EVENTS_READ_COUNT = '100';
const ROOM_EVENTS_BLOCK_MILLIS = '100';
const OUTBOUND_MAX_LENGTH = '2000';
const TRANSIENT_CHANNEL = 'room:outbound:transient';
const OUTBOUND_STREAM = 'room:outbound';

const DELTA_BYTES = 1580;
const SNAPSHOT_BYTES = 142000;
const OUTBOUND_BYTES = 1250;

const ROOM_EVENTS_SCRIPT = `
local id = redis.call('XADD', KEYS[1], 'MAXLEN', '~', ARGV[1], '*', unpack(ARGV, 3))
redis.call('PEXPIRE', KEYS[1], ARGV[2])
return id`;

const client = new redis.Client(VALKEY_URL);
const entriesRead = new Counter('room_events_read');

function filler(bytes) {
  return JSON.stringify({ '@type': 'WebSocketOutboundEvent', payload: 'x'.repeat(bytes) }).slice(0, bytes);
}

const DELTA_PAYLOAD = filler(DELTA_BYTES);
const SNAPSHOT_PAYLOAD = filler(SNAPSHOT_BYTES);
const OUTBOUND_PAYLOAD = filler(OUTBOUND_BYTES);
const TRACEPARENT = '00-1c2b6b523f14ef288690a09011286051-df94e7eb5ec9dfd5-03';

function roomEventsKey(room) {
  return `room:CAP${room}:events`;
}

function steerPayload(room, player, seq) {
  return JSON.stringify({
    '@type': 'SteerCommandEvent',
    eventId: 'fe47fb38-e79b-495b-b5eb-29a266a1a3f4',
    joinCode: `CAP${room}`,
    playerName: `방${room}손님${player}`,
    angle: -2.7433742476053347,
    seq,
    timestamp: 1798112190.64637496,
  });
}

const steady = (rate, timeUnit, exec) => ({
  executor: 'constant-arrival-rate',
  rate,
  timeUnit,
  duration: DURATION,
  preAllocatedVUs: 20,
  maxVUs: 600,
  exec,
});

export const options = {
  setupTimeout: '2m',
  scenarios: {
    roomTick: steady(ROOMS * ROOM_TICKS_PER_SECOND, '1s', 'roomTick'),
    snapshot: steady(ROOMS, `${SNAPSHOT_SECONDS_PER_ROOM}s`, 'snapshot'),
    outbound: steady(ROOMS * OUTBOUND_PER_PERIOD, `${OUTBOUND_SECONDS_PER_ROOM}s`, 'outbound'),
    roomEventReaders: {
      executor: 'per-vu-iterations',
      vus: INSTANCES,
      iterations: 1,
      maxDuration: `${DURATION}`,
      exec: 'readRoomEvents',
    },
  },
  thresholds: {
    'iteration_duration{scenario:roomTick}': ['p(99)<50'],
    dropped_iterations: ['count==0'],
  },
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max', 'count'],
};

export async function setup() {
  await client.sendCommand('FLUSHALL');
  const sha = await client.sendCommand('SCRIPT', 'LOAD', ROOM_EVENTS_SCRIPT);
  await resetValkeyStats(client);
  return { sha, before: { takenAt: Date.now(), apps: {}, valkey: await readValkey(client) } };
}

export async function roomTick(data) {
  const iteration = exec.scenario.iterationInTest;
  const room = iteration % ROOMS;
  const seq = Math.floor(iteration / ROOMS);
  for (let player = 0; player < STEERS_PER_TICK; player++) {
    await client.sendCommand('EVALSHA', data.sha, '1', roomEventsKey(room), ROOM_EVENTS_MAX_LENGTH, ROOM_EVENTS_TTL_MILLIS,
      'payload', steerPayload(room, player, seq), 'traceparent', TRACEPARENT);
  }
  for (let i = 0; i < DELTAS_PER_TICK; i++) {
    await client.sendCommand('PUBLISH', TRANSIENT_CHANNEL, DELTA_PAYLOAD);
  }
}

export async function snapshot() {
  await client.sendCommand('PUBLISH', TRANSIENT_CHANNEL, SNAPSHOT_PAYLOAD);
}

export async function outbound() {
  await client.sendCommand('XADD', OUTBOUND_STREAM, 'MAXLEN', '~', OUTBOUND_MAX_LENGTH, '*', 'payload', OUTBOUND_PAYLOAD);
}

async function readOrNil(readerClient, ...args) {
  try {
    return await readerClient.sendCommand(...args);
  } catch (error) {
    if (String(error).includes('redis: nil')) {
      return null;
    }
    throw error;
  }
}

function streamEntries(reply) {
  if (!reply) {
    return [];
  }
  return Array.isArray(reply) ? reply : Object.entries(reply);
}

export async function readRoomEvents() {
  const instance = exec.vu.idInTest % INSTANCES;
  const keys = [];
  for (let room = instance; room < ROOMS; room += INSTANCES) {
    keys.push(roomEventsKey(room));
  }
  const lastIds = Object.fromEntries(keys.map((key) => [key, '$']));
  const outboundReader = new redis.Client(VALKEY_URL);
  let outboundId = '$';
  const deadline = Date.now() + Number(DURATION.replace('s', '')) * 1000;
  while (Date.now() < deadline) {
    const reply = await readOrNil(client, 'XREAD', 'COUNT', ROOM_EVENTS_READ_COUNT, 'BLOCK', ROOM_EVENTS_BLOCK_MILLIS, 'STREAMS',
      ...keys, ...keys.map((key) => lastIds[key]));
    for (const [key, entries] of streamEntries(reply)) {
      if (entries.length > 0) {
        lastIds[key] = entries[entries.length - 1][0];
        entriesRead.add(entries.length);
      }
    }
    const outboundReply = await readOrNil(outboundReader, 'XREAD', 'COUNT', '100', 'BLOCK', '1', 'STREAMS',
      OUTBOUND_STREAM, outboundId);
    for (const [, entries] of streamEntries(outboundReply)) {
      if (entries.length > 0) {
        outboundId = entries[entries.length - 1][0];
      }
    }
  }
}

function fixed(value, digits = 1) {
  return value === undefined || value === null || Number.isNaN(value) ? '-' : Number(value).toFixed(digits);
}

function trend(data, name) {
  const v = data.metrics[name] ? data.metrics[name].values : {};
  return `p50 ${fixed(v.med, 2)} p95 ${fixed(v['p(95)'], 2)} p99 ${fixed(v['p(99)'], 2)} max ${fixed(v.max, 2)} ms`;
}

export async function handleSummary(data) {
  const after = { takenAt: Date.now(), apps: {}, valkey: await readValkey(client) };
  const { windowSeconds, valkey } = compareSnapshots(data.setup_data.before, after);
  const latency = (command) => {
    const p = valkey.commandLatencyMicros[command] || {};
    return `${command} p50/p99/p99.9 ${fixed(p.p50, 0)}/${fixed(p.p99, 0)}/${fixed(p['p99.9'], 0)}us`;
  };
  const metric = (name, key) => (data.metrics[name] ? data.metrics[name].values[key] : 0) || 0;
  const row = {
    label: LABEL,
    rooms: ROOMS,
    players: ROOMS * PLAYERS_PER_ROOM,
    instances: INSTANCES,
    windowSeconds,
    busyPercent: valkey.eventLoopBusyRatio * 100,
    cpuPercent: (valkey.cpuSeconds / windowSeconds) * 100,
    commandsPerSecond: valkey.commandsPerSecond,
    netInMbPerSecond: valkey.netInputMb / windowSeconds,
    netOutMbPerSecond: valkey.netOutputMb / windowSeconds,
    peakMemoryMb: valkey.peakMemoryMb,
    outputBufferDisconnections: valkey.outputBufferDisconnections,
    droppedIterations: metric('dropped_iterations', 'count'),
    roomEventsRead: metric('room_events_read', 'count'),
    steersSent: metric('iterations', 'count'),
  };
  const text = [
    `== valkey-capacity [${LABEL}] rooms=${ROOMS} (players ${row.players}) instances=${INSTANCES} window=${fixed(windowSeconds)}s`,
    `main thread busy ${fixed(row.busyPercent)}%, cpu ${fixed(row.cpuPercent)}%, ${fixed(row.commandsPerSecond, 0)} commands/s, ` +
      `net in/out ${fixed(row.netInMbPerSecond, 2)}/${fixed(row.netOutMbPerSecond, 2)} MB/s, peak memory ${fixed(row.peakMemoryMb)} MB`,
    `clients ${valkey.connectedClientsAtEnd}, output buffer disconnections ${row.outputBufferDisconnections}, ` +
      `dropped iterations ${row.droppedIterations}, room events read ${row.roomEventsRead}`,
    `client room tick (9 EVALSHA + 2 PUBLISH, sequential): ${trend(data, 'iteration_duration{scenario:roomTick}')}`,
    `server: ${['evalsha', 'publish', 'xread', 'xadd'].map(latency).join(', ')}`,
    `latency spikes over 1ms: ${valkey.latencySpikes.map(({ event, maxMs }) => `${event} max ${maxMs}ms`).join(', ') || 'none'}`,
  ].join('\n');
  return {
    stdout: `${text}\n`,
    [`results/${LABEL}.txt`]: `${text}\n`,
    [`results/${LABEL}.json`]: JSON.stringify({ row, valkey, metrics: data.metrics }, null, 2),
  };
}
