import exec from 'k6/execution';
import { sleep } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';
import { clearInterval, clearTimeout, setInterval, setTimeout } from 'k6/timers';
import { createRoom, joinRoom } from './lib/room-api.js';
import { compareSnapshots, connectValkey, instanceName, readApp, resetValkeyStats, snapshotServers } from './lib/server-stats.js';
import { openStomp } from './lib/stomp.js';
import { buildReport } from './lib/summary.js';

const ROOMS = Number(__ENV.ROOMS || 2);
const PLAYERS = Number(__ENV.PLAYERS || 4);
const DURATION = __ENV.DURATION || '60s';
const TARGETS = (__ENV.TARGETS || 'http://localhost:18081,http://localhost:18082').split(',');
const ROUTING = __ENV.ROUTING || 'owner';
const LB_URL = __ENV.LB_URL || 'http://localhost:18080';
const LABEL = __ENV.LABEL || 'current';
const STEER_RTT_P99_MS = Number(__ENV.STEER_RTT_P99_MS || 300);
const DELTA_INTERVAL_P99_MS = Number(__ENV.DELTA_INTERVAL_P99_MS || 150);

const STEER_INTERVAL_MS = 100;
const SERVER_SAMPLE_INTERVAL_SECONDS = 2;
const PLAYING_TIMEOUT_MS = 30000;
const UNACKED_GRACE_MS = 1000;
const INNER_RING_RATIO = 0.4;
const CIRCLE_TURN_RADIANS = 1.5;

function toMillis(duration) {
  const units = { ms: 1, s: 1000, m: 60000, h: 3600000 };
  return [...duration.matchAll(/(\d+)(ms|s|m|h)/g)].reduce((sum, [, n, unit]) => sum + Number(n) * units[unit], 0);
}

const DURATION_MS = toMillis(DURATION);
const INSTANCE_NAMES = TARGETS.map(instanceName);

const steerRtt = new Trend('steer_rtt', true);
const deltaInterval = new Trend('delta_interval', true);
const wsConnectTime = new Trend('ws_connect_time', true);
const steersSent = new Counter('steers_sent');
const steerAcked = new Rate('steer_acked');
const deltaTickGaps = new Counter('delta_tick_gaps');
const wsConnectFailures = new Counter('ws_connect_failures');
const stompErrors = new Counter('stomp_errors');
const gameReachedPlaying = new Rate('game_reached_playing');
const roomJoinFailures = new Counter('room_join_failures');
const received = {
  delta: new Counter('ws_msgs_worm_delta'),
  snapshot: new Counter('ws_msgs_worm_snapshot'),
  state: new Counter('ws_msgs_worm_state'),
  room: new Counter('ws_msgs_room'),
  errorQueue: new Counter('ws_msgs_error_queue'),
};
const sampledCores = Object.fromEntries(INSTANCE_NAMES.map((name) => [name, new Trend(`${name}_cpu_cores`)]));
const sampledHeap = Object.fromEntries(INSTANCE_NAMES.map((name) => [name, new Trend(`${name}_heap_mb`)]));

const valkey = connectValkey(__ENV.VALKEY_ADDR);

export const options = {
  setupTimeout: '5m',
  scenarios: {
    players: {
      executor: 'per-vu-iterations',
      vus: ROOMS * PLAYERS,
      iterations: 1,
      maxDuration: `${Math.ceil(DURATION_MS / 1000) + 30}s`,
      exec: 'player',
    },
    serverSampler: {
      executor: 'constant-vus',
      vus: 1,
      duration: DURATION,
      exec: 'sampleServers',
    },
  },
  thresholds: {
    steer_rtt: [`p(99)<${STEER_RTT_P99_MS}`],
    delta_interval: [`p(99)<${DELTA_INTERVAL_P99_MS}`],
    steer_acked: ['rate>0.99'],
    game_reached_playing: ['rate==1'],
    ws_connect_failures: ['count==0'],
    stomp_errors: ['count==0'],
    room_join_failures: ['count==0'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(95)', 'p(99)', 'max', 'count'],
};

function playerName(roomIndex, playerIndex) {
  return `방${roomIndex}손님${playerIndex}`;
}

function roomTarget(roomIndex) {
  return ROUTING === 'lb' ? LB_URL : TARGETS[roomIndex % TARGETS.length];
}

export async function setup() {
  await resetValkeyStats(valkey);
  const before = await snapshotServers(TARGETS, valkey);
  const rooms = [];
  for (let roomIndex = 0; roomIndex < ROOMS; roomIndex++) {
    const target = roomTarget(roomIndex);
    const hostName = playerName(roomIndex, 0);
    const created = createRoom(TARGETS[roomIndex % TARGETS.length], hostName);
    const guestNames = Array.from({ length: PLAYERS - 1 }, (_, i) => playerName(roomIndex, i + 1));
    const joinedGuests = joinRoom(target, created.joinCode, guestNames).filter((guest) => guest !== null);
    roomJoinFailures.add(guestNames.length - joinedGuests.length);
    rooms.push({
      target,
      joinCode: created.joinCode,
      players: [
        { name: hostName, token: created.roomSessionToken, isHost: true },
        ...joinedGuests.map((guest) => ({ ...guest, isHost: false })),
      ],
    });
  }
  return { before, rooms };
}

function nextTargetAngle(worm, arenaRadius) {
  if (Math.hypot(worm.x, worm.y) > arenaRadius * INNER_RING_RATIO) {
    return Math.atan2(-worm.y, -worm.x);
  }
  return worm.angle + CIRCLE_TURN_RADIANS;
}

export function player(data) {
  const index = exec.scenario.iterationInTest;
  const room = data.rooms[Math.floor(index / PLAYERS)];
  const me = room.players[index % PLAYERS];
  if (!me) {
    return;
  }
  const topic = (suffix) => `/topic/room/${room.joinCode}${suffix}`;
  const app = (suffix) => `/app/room/${room.joinCode}${suffix}`;

  const socketOpenedAt = Date.now();
  const pendingSteers = new Map();
  let myWorm = null;
  let arenaRadius = 0;
  let lastTick = null;
  let lastDeltaAt = null;
  let steerSeq = 0;
  let steerTimer = null;
  let hostPoller = null;
  let gameSelected = false;
  let startSent = false;
  let reachedPlaying = false;
  let closed = false;
  let stomp = null;
  let timeouts = [];

  const sendSteer = () => {
    steerSeq += 1;
    const angle = myWorm ? nextTargetAngle(myWorm, arenaRadius) : 0;
    pendingSteers.set(steerSeq, Date.now());
    stomp.send(app('/worm/steer'), { angle, seq: steerSeq });
    steersSent.add(1);
  };

  const stopSteering = () => {
    clearInterval(steerTimer);
    steerTimer = null;
    const stoppedAt = Date.now();
    for (const sentAt of pendingSteers.values()) {
      if (stoppedAt - sentAt > UNACKED_GRACE_MS) {
        steerAcked.add(false);
      }
    }
    pendingSteers.clear();
  };

  const shutDown = () => {
    if (closed) {
      return;
    }
    closed = true;
    stopSteering();
    clearInterval(hostPoller);
    timeouts.forEach(clearTimeout);
    if (!reachedPlaying) {
      gameReachedPlaying.add(false);
    }
    stomp.close();
  };

  const onDelta = (response) => {
    const now = Date.now();
    const delta = response.data;
    received.delta.add(1);
    if (lastDeltaAt !== null) {
      deltaInterval.add(now - lastDeltaAt);
    }
    if (lastTick !== null && delta.tick > lastTick + 1) {
      deltaTickGaps.add(1);
    }
    lastDeltaAt = now;
    lastTick = delta.tick;
    arenaRadius = delta.radius;
    myWorm = delta.worms.find((worm) => worm.playerName === me.name) || myWorm;
    if (!myWorm) {
      return;
    }
    for (const [seq, sentAt] of pendingSteers) {
      if (seq <= myWorm.lastSeq) {
        steerRtt.add(now - sentAt);
        steerAcked.add(true);
        pendingSteers.delete(seq);
      }
    }
  };

  const onWormState = (response) => {
    received.state.add(1);
    const state = response.data.state;
    if (state === 'PLAYING' && !reachedPlaying) {
      reachedPlaying = true;
      gameReachedPlaying.add(true);
      steerTimer = setInterval(sendSteer, STEER_INTERVAL_MS);
    } else if (state === 'FINISH') {
      stopSteering();
    } else if (state === 'DONE') {
      shutDown();
    }
  };

  const onPlayers = (response) => {
    received.room.add(1);
    const players = response.data;
    const everyoneReady = players.length === room.players.length && players.every((p) => p.isReady);
    if (me.isHost && gameSelected && everyoneReady && !startSent) {
      startSent = true;
      stomp.send(app('/minigame/command'), { commandType: 'START_MINI_GAME', commandRequest: { hostName: me.name } });
    }
  };

  const onMiniGames = (response) => {
    received.room.add(1);
    gameSelected = response.data.includes('WORM_GAME');
  };

  const onConnected = (client) => {
    wsConnectTime.add(Date.now() - socketOpenedAt);
    client.subscribe(topic(''), onPlayers);
    client.subscribe(topic('/minigame'), onMiniGames);
    client.subscribe(topic('/round'), () => received.room.add(1));
    client.subscribe(topic('/worm/state'), onWormState);
    client.subscribe('/user/queue/worm/snapshot', () => received.snapshot.add(1));
    client.subscribe(topic('/worm'), onDelta);
    client.subscribe(topic('/worm/snapshot'), () => received.snapshot.add(1));
    client.subscribe('/user/queue/errors', () => received.errorQueue.add(1));
    if (me.isHost) {
      client.send(app('/update-minigames'), { hostName: me.name, miniGameTypes: ['WORM_GAME'] });
      hostPoller = setInterval(() => client.send(app('/update-players')), 1000);
    } else {
      client.send(app('/update-ready'), { joinCode: room.joinCode, playerName: me.name, isReady: true });
    }
  };

  stomp = openStomp({
    baseUrl: room.target,
    connectHeaders: { roomToken: me.token },
    onConnected,
    onStompError: (message, body) => {
      stompErrors.add(1);
      console.error(`STOMP ERROR for ${me.name}: ${message} ${body}`);
    },
    onSocketError: (error) => {
      wsConnectFailures.add(1);
      console.error(`websocket error for ${me.name}: ${error}`);
    },
    onClose: shutDown,
  });

  timeouts = [
    setTimeout(() => !reachedPlaying && shutDown(), PLAYING_TIMEOUT_MS),
    setTimeout(shutDown, DURATION_MS),
  ];
}

export function sampleServers() {
  for (const target of TARGETS) {
    const name = instanceName(target);
    const app = readApp(target);
    sampledCores[name].add(app.cpuCores);
    sampledHeap[name].add(app.heapMb);
  }
  sleep(SERVER_SAMPLE_INTERVAL_SECONDS);
}

export async function handleSummary(data) {
  const after = await snapshotServers(TARGETS, valkey);
  const comparison = compareSnapshots(data.setup_data.before, after);
  const params = { label: LABEL, routing: ROUTING, rooms: ROOMS, players: PLAYERS, duration: DURATION, targets: TARGETS };
  const report = buildReport({ data, params, comparison, instanceNames: INSTANCE_NAMES });
  return {
    stdout: report.text,
    [`results/${LABEL}-${ROUTING}-summary.txt`]: report.text,
    [`results/${LABEL}-${ROUTING}-summary.json`]: report.json,
  };
}
