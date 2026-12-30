// Lets the tests in an emulator (CallServerTest.kt) use Janus and LiveKit on this computer, whose protocols they don't speak: they send a line of
// JSON for each thing to do, get one when it's done, and one for each offer and candidate of the server. Run with `node servers/bridge.mjs`.
import { createServer } from 'node:net';
import { chrome, SENDER, servers } from './people.mjs';

const PORT = 8100;

createServer((socket) => {
  const send = (it) => socket.write(JSON.stringify(it) + '\n');
  let senders, server, listener, withData, text = '';
  const clients = {};
  /** Each gets the request, and gives what's in the answer to it */
  const actions = {
    async start({ kind, data }) {
      withData = data;
      senders = await chrome();
      await senders.run(SENDER + '; 0');
      server = await servers[kind](senders);
    },
    join: ({ name, number, simulcast }) => server.join(name, number, { simulcast, data: withData }),
    leave: ({ name }) => (clients[name] ? clients[name].close() : server.leave(name)),
    async listen() {
      listener = await server.listen(async (sdp) => send({ offer: sdp }), (candidate) => send({ candidate }));
    },
    update: () => listener.update(),
    hangUp: () => listener.close(),
    note: ({ text: note }) => console.log('NOTE', note),
    answer: ({ sdp }) => listener.answer(sdp),
    whose: ({ mid, streamId }) => ({ name: listener.whose(mid, streamId) ?? null }),
    publish: async ({ name, sdp, isEncrypted }) => ({ sdp: await server.publish(name, sdp, (own) => send({ own }), isEncrypted) }),
    joinEncrypting: async ({ name, number, secret, codec }) => { clients[name] = await server.joinEncrypting(name, number, { secret, codec }); },
    sees: ({ name, who }) => clients[name].sees(who),
    echo: async ({ sdp }) => ({ sdp: await server.echo(sdp) }),
    size: ({ name, number }) => (name ? listener.size(name, number) : server.size(number)),
  };
  let last = Promise.resolve();
  socket.on('data', (data) => {
    text += data;
    const lines = text.split('\n');
    text = lines.pop();
    for (const line of lines) {
      const it = JSON.parse(line);
      if (!['whose', 'note', 'sees'].includes(it.do)) console.log('>', line.slice(0, 160));
      const run = async () => {
        try { send({ done: it.id, ...await actions[it.do](it) }); } catch (e) { console.log(e.stack); send({ done: it.id, error: String(e.message ?? e) }); }
      };
      // an answer mustn't wait for what has the server make the offer
      if (['answer', 'whose', 'sees'].includes(it.do)) run(); else last = last.then(run);
    }
  });
  const end = () => { Object.values(clients).forEach((it) => it.close()); listener?.close(); server?.close(); senders?.close(); };
  socket.on('close', end);
  socket.on('error', () => {});
// for this computer only, which an emulator calls 10.0.2.2: whoever gets here can use the servers
}).listen(PORT, '127.0.0.1', () => console.log(`Waiting for tests at ${PORT}`));
process.on('unhandledRejection', (e) => console.log('LOST', e?.stack ?? e));
