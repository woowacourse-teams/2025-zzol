import http from 'k6/http';

const JSON_HEADERS = { 'Content-Type': 'application/json' };

function enterBody(playerName) {
  return JSON.stringify({ playerName });
}

export function createRoom(baseUrl, hostName) {
  const res = http.post(`${baseUrl}/rooms`, enterBody(hostName), {
    headers: JSON_HEADERS,
    tags: { name: 'POST /rooms' },
  });
  if (res.status !== 200) {
    throw new Error(`create room on ${baseUrl} failed: ${res.status} ${res.body}`);
  }
  return res.json();
}

export function joinRoom(baseUrl, joinCode, guestNames) {
  const responses = http.batch(
    guestNames.map((name) => ({
      method: 'POST',
      url: `${baseUrl}/rooms/${joinCode}`,
      body: enterBody(name),
      params: { headers: JSON_HEADERS, tags: { name: 'POST /rooms/{joinCode}' } },
    })),
  );
  return responses.map((res, i) => {
    if (res.status !== 200) {
      console.error(`join ${guestNames[i]} to ${joinCode} failed: ${res.status} ${res.body}`);
      return null;
    }
    return { name: guestNames[i], token: res.json('roomSessionToken') };
  });
}
