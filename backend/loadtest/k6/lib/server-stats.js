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

function parseInfo(text) {
  const fields = {};
  const commandCalls = {};
  for (const line of text.split('\r\n')) {
    const colon = line.indexOf(':');
    if (colon < 0) {
      continue;
    }
    const key = line.slice(0, colon);
    const value = line.slice(colon + 1);
    if (key.startsWith('cmdstat_')) {
      commandCalls[key.slice('cmdstat_'.length)] = Number(/calls=(\d+)/.exec(value)[1]);
    } else {
      fields[key] = value;
    }
  }
  return { fields, commandCalls };
}

export function connectValkey(address) {
  return address ? new redis.Client(`redis://${address}`) : null;
}

export async function readValkey(client) {
  if (!client) {
    return null;
  }
  const { fields, commandCalls } = parseInfo(await client.sendCommand('INFO', 'everything'));
  return {
    cpuSeconds: Number(fields.used_cpu_sys) + Number(fields.used_cpu_user),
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
  return {
    windowSeconds,
    apps,
    valkey: {
      cpuSeconds: after.valkey.cpuSeconds - before.valkey.cpuSeconds,
      commands,
      commandsPerSecond: commands / windowSeconds,
      netInputMb: after.valkey.netInputMb - before.valkey.netInputMb,
      netOutputMb: after.valkey.netOutputMb - before.valkey.netOutputMb,
      usedMemoryMbAtEnd: after.valkey.usedMemoryMb,
      commandCalls: commandCallDeltas(before.valkey, after.valkey),
    },
  };
}
