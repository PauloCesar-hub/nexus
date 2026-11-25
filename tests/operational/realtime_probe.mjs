// WebSocket/STOMP probe for the disposable Nexus operational lab.
import { readFileSync } from 'node:fs';
import { setTimeout as delay } from 'node:timers/promises';

const { port, token, project, title } = JSON.parse(readFileSync(0, 'utf8'));
const url = 'http://127.0.0.1:' + port;
const socket = new WebSocket(url.replace('http:', 'ws:') + '/ws', 'v12.stomp');
const notifications = [];
let started;
const ready = new Promise((resolve, reject) => {
  started = resolve;
  socket.addEventListener('error', () => reject(new Error('WebSocket transport failed')), { once: true });
});
let rejectDelivery;
const delivery = new Promise((_, reject) => { rejectDelivery = reject; });
delivery.catch(() => {});
socket.addEventListener('open', () => {
  socket.send('CONNECT\naccept-version:1.2\nhost:localhost\nheart-beat:0,0\nAuthorization:Bearer '
              + token + '\n\n\0');
});
socket.addEventListener('message', async ({ data }) => {
  const text = typeof data === 'string' ? data : await data.text();
  for (const raw of text.split('\0')) {
    const frame = raw.trimStart();
    if (frame.startsWith('CONNECTED')) {
      socket.send('SUBSCRIBE\nid:ops\ndestination:/topic/projects/' + project + '\nack:auto\n\n\0');
      started();
    } else if (frame.startsWith('MESSAGE')) {
      const start = frame.indexOf('\n\n');
      if (start >= 0) notifications.push(JSON.parse(frame.slice(start + 2)));
    } else if (frame.startsWith('ERROR')) {
      rejectDelivery(new Error('STOMP rejected the session'));
    }
  }
});

async function verify() {
  await ready;
  // The simple STOMP broker does not implement SUBSCRIBE receipts.
  await delay(250);
  const response = await fetch(url + '/issues', {
    method: 'POST',
    headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
    body: JSON.stringify({ projectId: project, title }),
    signal: AbortSignal.timeout(5000),
  });
  if (response.status !== 201) throw new Error('Issue creation returned ' + response.status);
  const issue = await response.json();
  for (let i = 0; i < 80 && !notifications.some(event => event.issueId === issue.id); i++) {
    await delay(100);
  }
  if (!notifications.some(event => event.issueId === issue.id && event.type === 'IssueCreated')) {
    throw new Error('No STOMP IssueCreated event for the saved issue');
  }
  console.log(JSON.stringify({ latency_ms: Math.round(performance.now()) }));
}

const deadline = AbortSignal.timeout(12000);
const timeout = new Promise((_, reject) => {
  deadline.addEventListener('abort', () => reject(new Error('WebSocket probe timed out')), { once: true });
});
try {
  await Promise.race([verify(), delivery, timeout]);
} finally {
  socket.close();
}
