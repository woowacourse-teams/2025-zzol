import { WebSocket } from 'k6/websockets';

const NULL_BYTE = '\u0000';

function sockJsWebSocketUrl(baseUrl) {
  const serverId = String(Math.floor(Math.random() * 1000)).padStart(3, '0');
  const sessionId = Math.random().toString(36).slice(2, 10);
  return `${baseUrl.replace(/^http/, 'ws')}/ws/${serverId}/${sessionId}/websocket`;
}

function parseStompFrame(raw) {
  const frame = raw.endsWith(NULL_BYTE) ? raw.slice(0, -1) : raw;
  const headerEnd = frame.indexOf('\n\n');
  const [command, ...headerLines] = frame.slice(0, headerEnd).split('\n');
  const headers = {};
  for (const line of headerLines) {
    const colon = line.indexOf(':');
    headers[line.slice(0, colon)] = line.slice(colon + 1);
  }
  return { command, headers, body: frame.slice(headerEnd + 2) };
}

export function openStomp({ baseUrl, connectHeaders, onConnected, onStompError, onSocketError, onClose }) {
  const socket = new WebSocket(sockJsWebSocketUrl(baseUrl));
  const handlersBySubscription = new Map();
  let subscriptionCount = 0;

  const transmit = (command, headers, body = '') => {
    const headerLines = Object.entries(headers).map(([name, value]) => `${name}:${value}`);
    socket.send(JSON.stringify([`${command}\n${headerLines.join('\n')}\n\n${body}${NULL_BYTE}`]));
  };

  const client = {
    subscribe(destination, handler) {
      const id = `sub-${subscriptionCount++}`;
      handlersBySubscription.set(id, handler);
      transmit('SUBSCRIBE', { id, destination });
    },
    send(destination, payload) {
      const body = payload === undefined ? '' : JSON.stringify(payload);
      transmit('SEND', { destination, 'content-type': 'application/json' }, body);
    },
    close() {
      socket.close();
    },
  };

  const handleStompFrame = (raw) => {
    if (raw.trim() === '') {
      return;
    }
    const { command, headers, body } = parseStompFrame(raw);
    if (command === 'CONNECTED') {
      onConnected(client);
    } else if (command === 'MESSAGE') {
      const handler = handlersBySubscription.get(headers.subscription);
      if (handler) {
        handler(JSON.parse(body), headers.destination);
      }
    } else if (command === 'ERROR') {
      onStompError(headers.message, body);
    }
  };

  socket.onmessage = (event) => {
    const sockJsFrame = event.data;
    if (sockJsFrame === 'o') {
      transmit('CONNECT', { 'accept-version': '1.2', 'heart-beat': '0,0', ...connectHeaders });
    } else if (sockJsFrame.startsWith('a')) {
      JSON.parse(sockJsFrame.slice(1)).forEach(handleStompFrame);
    } else if (sockJsFrame.startsWith('c')) {
      socket.close();
    }
  };
  socket.onerror = (event) => onSocketError(event.error);
  socket.onclose = () => onClose();

  return client;
}
