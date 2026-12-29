import http from 'k6/http';
import redis from 'k6/x/redis';

const BYTES_PER_MB = 1024 * 1024;

export function instanceName(baseUrl) {
  const host = baseUrl.replace(/^https?:\/\//, '').split(/[:/]/)[0];
  return host.replace(/[^a-zA-Z0-9_]/g, '_');
}

function actuatorValue(baseUrl, metric, tag) {
  const query = tag ? `?tag=${tag}` : '';
  const res = http.get(`${baseUrl}/actuator/metrics/${metric}${query}`, { tags: { name: 'actuator' } });
  return res.status === 200 ? res.json('measurements.0.value') : null;
}

export function readApp(baseUrl) {
  return {
    cpuSeconds: actuatorValue(baseUrl, 'process.cpu.time') / 1e9,
    cpuCores: actuatorValue(baseUrl, 'process.cpu.usage') * actuatorValue(baseUrl, 'system.cpu.count'),
    heapMb: actuatorValue(baseUrl, 'jvm.memory.used', 'area:heap') / BYTES_PER_MB,
  };
}

function parseLatencyPercentiles(value) {
  const percentiles = {};
  for (const part of value.split(',')) {
    const [name, micros] = part.split('=');
    percentiles[name] = Number(micros);
  }
  return percentiles;
}

function parseInfo(text) {
  const fields = {};
  const commandCalls = {};
  const commandLatencyMicros = {};
  for (const line of text.split('\r\n')) {
    const colon = line.indexOf(':');
    if (colon < 0) {
      continue;
    }
    const key = line.slice(0, colon);
    const value = line.slice(colon + 1);
    if (key.startsWith('cmdstat_')) {
      commandCalls[key.slice('cmdstat_'.length)] = Number(/calls=(\d+)/.exec(value)[1]);
    } else if (key.startsWith('latency_percentiles_usec_')) {
      commandLatencyMicros[key.slice('latency_percentiles_usec_'.length)] = parseLatencyPercentiles(value);
    } else {
      fields[key] = value;
    }
  }
  return { fields, commandCalls, commandLatencyMicros };
}

export function connectValkey(address) {
  return address ? new redis.Client(`redis://${address}`) : null;
}

export async function resetValkeyStats(client) {
  if (client) {
    await client.sendCommand('CONFIG', 'RESETSTAT');
    await client.sendCommand('LATENCY', 'RESET');
  }
}

async function latencySpikes(client) {
  const events = await client.sendCommand('LATENCY', 'LATEST');
  return events.map(([event, , latestMs, maxMs]) => ({ event, latestMs, maxMs })).sort((a, b) => b.maxMs - a.maxMs);
}

export async function readValkey(client) {
  if (!client) {
    return null;
  }
  const { fields, commandCalls, commandLatencyMicros } = parseInfo(await client.sendCommand('INFO', 'everything'));
  return {
    cpuSeconds: Number(fields.used_cpu_sys) + Number(fields.used_cpu_user),
    mainThreadCpuSeconds: Number(fields.used_cpu_sys_main_thread) + Number(fields.used_cpu_user_main_thread),
    eventLoopBusyMicros: Number(fields.eventloop_duration_sum),
    eventLoopCommandMicros: Number(fields.eventloop_duration_cmd_sum),
    eventLoopCycles: Number(fields.eventloop_cycles),
    connectionsReceived: Number(fields.total_connections_received),
    connectedClients: Number(fields.connected_clients),
    outputBufferDisconnections: Number(fields.client_output_buffer_limit_disconnections || 0),
    peakMemoryMb: Number(fields.used_memory_peak) / BYTES_PER_MB,
    commandLatencyMicros,
    latencySpikes: await latencySpikes(client),
    commandsProcessed: Number(fields.total_commands_processed),
    netInputMb: Number(fields.total_net_input_bytes) / BYTES_PER_MB,
    netOutputMb: Number(fields.total_net_output_bytes) / BYTES_PER_MB,
    usedMemoryMb: Number(fields.used_memory) / BYTES_PER_MB,
    commandCalls,
  };
}

export async function snapshotServers(targets, valkeyClient) {
  const apps = {};
  for (const target of targets) {
    apps[instanceName(target)] = readApp(target);
  }
  return { takenAt: Date.now(), apps, valkey: await readValkey(valkeyClient) };
}

function commandCallDeltas(before, after) {
  return Object.entries(after.commandCalls)
    .map(([command, calls]) => ({ command, calls: calls - (before.commandCalls[command] || 0) }))
    .filter(({ calls }) => calls > 0)
    .sort((a, b) => b.calls - a.calls);
}

export function compareSnapshots(before, after) {
  const windowSeconds = (after.takenAt - before.takenAt) / 1000;
  const apps = {};
  for (const [name, end] of Object.entries(after.apps)) {
    const cpuSeconds = end.cpuSeconds - before.apps[name].cpuSeconds;
    apps[name] = { cpuSeconds, avgCores: cpuSeconds / windowSeconds, heapMbAtEnd: end.heapMb };
  }
  if (!before.valkey || !after.valkey) {
    return { windowSeconds, apps, valkey: null };
  }
  const commands = after.valkey.commandsProcessed - before.valkey.commandsProcessed;
  const eventLoopBusyMicros = after.valkey.eventLoopBusyMicros - before.valkey.eventLoopBusyMicros;
  const eventLoopCycles = after.valkey.eventLoopCycles - before.valkey.eventLoopCycles;
  const connections = after.valkey.connectionsReceived - before.valkey.connectionsReceived;
  return {
    windowSeconds,
    apps,
    valkey: {
      cpuSeconds: after.valkey.cpuSeconds - before.valkey.cpuSeconds,
      mainThreadCpuSeconds: after.valkey.mainThreadCpuSeconds - before.valkey.mainThreadCpuSeconds,
      eventLoopBusyRatio: eventLoopBusyMicros / 1e6 / windowSeconds,
      eventLoopCommandRatio: (after.valkey.eventLoopCommandMicros - before.valkey.eventLoopCommandMicros) / 1e6 / windowSeconds,
      eventLoopAvgCycleMicros: eventLoopCycles > 0 ? eventLoopBusyMicros / eventLoopCycles : 0,
      connectionsPerSecond: connections / windowSeconds,
      connectedClientsAtEnd: after.valkey.connectedClients,
      outputBufferDisconnections: after.valkey.outputBufferDisconnections - before.valkey.outputBufferDisconnections,
      peakMemoryMb: after.valkey.peakMemoryMb,
      commandLatencyMicros: after.valkey.commandLatencyMicros,
      latencySpikes: after.valkey.latencySpikes,
      commands,
      commandsPerSecond: commands / windowSeconds,
      netInputMb: after.valkey.netInputMb - before.valkey.netInputMb,
      netOutputMb: after.valkey.netOutputMb - before.valkey.netOutputMb,
      usedMemoryMbAtEnd: after.valkey.usedMemoryMb,
      commandCalls: commandCallDeltas(before.valkey, after.valkey),
    },
  };
}
