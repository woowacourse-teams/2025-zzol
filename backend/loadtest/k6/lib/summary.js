const TOP_VALKEY_COMMANDS = 15;
const LATENCY_COMMANDS = ['evalsha', 'xadd', 'publish', 'xread', 'pexpire', 'hello'];

function fixed(value, digits = 1) {
  return value === undefined || value === null || Number.isNaN(value) ? '-' : Number(value).toFixed(digits);
}

function metricValues(data, name) {
  return data.metrics[name] ? data.metrics[name].values : {};
}

function trendRow(data, name, label) {
  const v = metricValues(data, name);
  const cells = [v.avg, v.med, v['p(95)'], v['p(99)'], v.max].map((x) => fixed(x).padStart(8));
  return `${label.padEnd(22)}${cells.join('')}${String(v.count || 0).padStart(10)}`;
}

function count(data, name) {
  return metricValues(data, name).count || 0;
}

function clientSection(data) {
  const reachedPlaying = metricValues(data, 'game_reached_playing');
  const steerAcked = metricValues(data, 'steer_acked');
  return [
    '-- client (ms)          avg     p50     p95     p99     max     count',
    trendRow(data, 'steer_rtt', 'steer round trip'),
    trendRow(data, 'delta_interval', 'delta inter-arrival'),
    trendRow(data, 'ws_connect_time', 'ws connect'),
    `steers sent ${count(data, 'steers_sent')}, acked ${fixed((steerAcked.rate || 0) * 100, 2)}%`,
    `delta tick gaps ${count(data, 'delta_tick_gaps')}`,
    `messages received: delta ${count(data, 'ws_msgs_worm_delta')}, snapshot ${count(data, 'ws_msgs_worm_snapshot')}, ` +
      `state ${count(data, 'ws_msgs_worm_state')}, room ${count(data, 'ws_msgs_room')}, ` +
      `error queue ${count(data, 'ws_msgs_error_queue')}`,
    `room join failures ${count(data, 'room_join_failures')}, ws connect failures ${count(data, 'ws_connect_failures')}, ` +
      `stomp errors ${count(data, 'stomp_errors')}`,
    `players that reached PLAYING ${reachedPlaying.passes || 0}/${(reachedPlaying.passes || 0) + (reachedPlaying.fails || 0)}`,
  ];
}

function serverSection(data, comparison, instanceNames) {
  const lines = [`-- servers (window ${fixed(comparison.windowSeconds)}s)`];
  for (const name of instanceNames) {
    const app = comparison.apps[name];
    const cores = metricValues(data, `${name}_cpu_cores`);
    const heap = metricValues(data, `${name}_heap_mb`);
    lines.push(
      `${name.padEnd(8)} cpu ${fixed(app.cpuSeconds)}s, avg ${fixed(app.avgCores, 2)} cores, ` +
        `sampled avg/max ${fixed(cores.avg, 2)}/${fixed(cores.max, 2)} cores, heap avg/max ${fixed(heap.avg, 0)}/${fixed(heap.max, 0)} MB`,
    );
  }
  const valkey = comparison.valkey;
  if (!valkey) {
    lines.push('valkey   not measured');
    return lines;
  }
  lines.push(
    `valkey   cpu ${fixed(valkey.cpuSeconds, 2)}s, ${valkey.commands} commands (${fixed(valkey.commandsPerSecond, 0)}/s), ` +
      `net in/out ${fixed(valkey.netInputMb, 2)}/${fixed(valkey.netOutputMb, 2)} MB, memory ${fixed(valkey.usedMemoryMbAtEnd)} MB`,
  );
  lines.push(
    `valkey   main thread busy ${fixed(valkey.eventLoopBusyRatio * 100, 1)}% (commands ${fixed(valkey.eventLoopCommandRatio * 100, 1)}%), ` +
      `main thread cpu ${fixed(valkey.mainThreadCpuSeconds, 2)}s, avg loop cycle ${fixed(valkey.eventLoopAvgCycleMicros, 0)}us, ` +
      `new connections ${fixed(valkey.connectionsPerSecond, 1)}/s, clients ${valkey.connectedClientsAtEnd}, ` +
      `peak memory ${fixed(valkey.peakMemoryMb)} MB, output buffer disconnections ${valkey.outputBufferDisconnections}`,
  );
  lines.push('-- valkey server-side latency (us)   p50     p99   p99.9');
  for (const command of LATENCY_COMMANDS) {
    const p = valkey.commandLatencyMicros[command];
    if (p) {
      lines.push(`${command.padEnd(30)}${[p.p50, p.p99, p['p99.9']].map((x) => fixed(x, 0).padStart(8)).join('')}`);
    }
  }
  lines.push(
    `valkey latency spikes over 1ms: ${
      valkey.latencySpikes.length === 0
        ? 'none'
        : valkey.latencySpikes.map(({ event, maxMs }) => `${event} max ${maxMs}ms`).join(', ')
    }`,
  );
  lines.push(
    `valkey top commands: ${valkey.commandCalls
      .slice(0, TOP_VALKEY_COMMANDS)
      .map(({ command, calls }) => `${command} ${calls}`)
      .join(', ')}`,
  );
  return lines;
}

function thresholdSection(data) {
  const lines = ['-- thresholds'];
  for (const [name, metric] of Object.entries(data.metrics)) {
    for (const [expression, result] of Object.entries(metric.thresholds || {})) {
      lines.push(`${result.ok ? 'ok  ' : 'FAIL'} ${name} ${expression}`);
    }
  }
  return lines;
}

export function buildReport({ data, params, comparison, instanceNames }) {
  const header = `== worm-game [${params.label}] routing=${params.routing} rooms=${params.rooms} players=${params.players} ` +
    `duration=${params.duration} targets=${instanceNames.join(',')}`;
  const text = [header, ...clientSection(data), ...serverSection(data, comparison, instanceNames), ...thresholdSection(data)]
    .join('\n');
  const json = { params, comparison, metrics: data.metrics };
  return { text: `${text}\n`, json: JSON.stringify(json, null, 2) };
}
