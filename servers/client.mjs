// Somebody in a call on LiveKit with LiveKit's own client in a headless Chrome, who encrypts what they send and can only play what's encrypted with the
// same secret. LIVEKIT_CLIENT is the folder with the files of the npm package livekit-client.
import { readFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { join } from 'node:path';
import { chrome, SENDER, token, until } from './people.mjs';

/** Joins `room` as `name`, whose number makes the pictures and the voice as in people.mjs, with the codec for the pictures */
export async function encryptingClient(url, room, name, number, { secret, codec }) {
  const file = (it) => readFileSync(join(process.env.LIVEKIT_CLIENT, 'dist', it));
  const files = { '/client.js': file('livekit-client.umd.js'), '/worker.js': file('livekit-client.e2ee.worker.js') };
  // a page needs an address to encrypt, and this computer's own is good enough for browsers
  const web = createServer((request, response) => {
    const it = files[request.url];
    response.writeHead(200, { 'content-type': it ? 'text/javascript' : 'text/html' }).end(it ?? '<!doctype html><script src="/client.js"></script>');
  });
  await new Promise((done) => web.listen(0, '127.0.0.1', done));
  const page = await chrome('', `http://127.0.0.1:${web.address().port}/`);
  await until("LiveKit's client", () => page.run('!!window.LivekitClient'));
  await page.run(SENDER + '; 0');
  await page.run(`(async () => {
    window.failures = [];
    window.elements = {};
    const { Room, RoomEvent, ExternalE2EEKeyProvider } = LivekitClient, keyProvider = new ExternalE2EEKeyProvider();
    await keyProvider.setKey(${JSON.stringify(secret)});
    window.room = new Room({ encryption: { keyProvider, worker: new Worker('/worker.js') } });
    room.on(RoomEvent.EncryptionError, (e, participant) => failures.push((participant ? participant.identity : e.participantIdentity || 'nobody') + ': ' + e));
    room.on(RoomEvent.TrackSubscribed, (track, publication, participant) => {
      const it = track.attach();
      it.muted = track.kind === 'video';
      document.body.appendChild(it);
      elements[participant.identity + ' ' + track.kind] = { it, track, isEncrypted: () => publication.isEncrypted };
    });
    await room.setE2EEEnabled(true);
    await room.connect(${JSON.stringify(url)}, ${JSON.stringify(token(name, room))});
    const video = drawn(${number}), audio = voice(0.1 * (${number} + 1));
    await room.localParticipant.publishTrack(video, { source: 'camera', simulcast: false, videoCodec: ${JSON.stringify(codec)}, scalabilityMode: 'L1T1', backupCodec: false });
    await room.localParticipant.publishTrack(audio, { source: 'microphone', dtx: false, red: false });
  })()`);
  return {
    /** What this client has of `who`: the size of their pictures, how many it decoded, how loud they are, and what it says about encrypting */
    sees: (who) => page.run(`(async () => {
      const video = elements['${who} video'], audio = elements['${who} audio'], all = { failures: Array.from(new Set(failures)).join() };
      if (video) Object.assign(all, { size: video.it.videoWidth + 'x' + video.it.videoHeight, videoIsEncrypted: video.isEncrypted() });
      if (audio) all.audioIsEncrypted = audio.isEncrypted();
      for (const [kind, it] of [['video', video], ['audio', audio]]) {
        if (it) (await it.track.receiver.getStats()).forEach((s) => { if (s.type === 'inbound-rtp') { if (kind === 'video') all.pictures = s.framesDecoded; else all.level = s.audioLevel; } });
      }
      return all;
    })()`),
    close: () => { page.close(); web.close(); },
  };
}
