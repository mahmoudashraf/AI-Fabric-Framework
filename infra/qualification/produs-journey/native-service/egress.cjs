const http = require('node:http');
const net = require('node:net');

// A native response can take 45s with no bytes on the wire. The worker
// must own that deadline; this is only a guard against abandoned tunnels.
const idleMs = 55_000;
const server = http.createServer((req, res) => res.writeHead(403).end());
server.on('connect', (req, client, head) => {
  if (req.url !== 'api.openai.com:443' || head.length) return client.destroy();
  const remote = net.connect({host: 'api.openai.com', port: 443, family: 4}, () => {
    client.write('HTTP/1.1 200 Connection established\r\n\r\n');
    client.pipe(remote).pipe(client);
  });
  const close = () => {
    client.destroy();
    remote.destroy();
  };
  for (const socket of [remote, client]) {
    socket.setTimeout(idleMs, () => {
      if (!socket.destroyed) console.warn('Review provider tunnel idle timeout');
      close();
    });
    socket.on('error', () => {
      if (!client.destroyed || !remote.destroyed) console.warn('Review provider tunnel transport error');
      close();
    });
    socket.on('close', close);
  }
});
server.listen(3144, '0.0.0.0');
