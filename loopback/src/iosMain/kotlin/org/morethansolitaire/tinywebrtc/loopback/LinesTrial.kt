package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** Has a plain page end lines in several ways, and prints what it says of each */
@Throws(Exception::class)
suspend fun iosTriesLines(page: WebPage) {
    page.run("$LINES;''")
    while (true) {
        val isOver = page.run("String(isOver)") == "true"
        val said = page.run("said.splice(0).join('\\n')")
        if (said.isNotEmpty()) println(said.prependIndent("TRY "))
        if (isOver) return
        delay(500.milliseconds)
    }
}

private val LINES =
    """
    window.said = [];
    window.isOver = false;
    (() => {
      const say = (it) => said.push(it), wait = (ms) => new Promise((done) => setTimeout(done, ms));
      const code = 'const n = {}; onrtctransform = (e) => { const t = e.transformer, line = t.options; t.readable.pipeTo(new WritableStream({ write() { n[line] = (n[line] || 0) + 1; postMessage([line, n[line]]); } })).catch(() => {}); };';
      const worker = new Worker(URL.createObjectURL(new Blob([code], { type: 'text/javascript' }))), came = {};
      worker.onmessage = (e) => { came[e.data[0]] = e.data[1]; };
      const canvas = document.createElement('canvas'), pen = canvas.getContext('2d');
      canvas.width = 160; canvas.height = 120;
      let turn = 0;
      setInterval(() => { turn += 9; pen.fillStyle = 'rgb(' + turn % 255 + ',90,160)'; pen.fillRect(0, 0, 160, 120); }, 33);
      const picture = canvas.captureStream(30).getVideoTracks()[0], sounds = new (window.AudioContext || window.webkitAudioContext)(), tone = sounds.createOscillator(), out = sounds.createMediaStreamDestination();
      sounds.resume().catch(() => {});
      tone.connect(out);
      tone.start();
      const track = (kind) => (kind === 'video' ? picture : out.stream.getAudioTracks()[0]).clone();
      let pairs = 0;
      const hold = (pair) => pair.b.getTransceivers().forEach((t) => {
        if (t.stopped || t.mid === null || t.receiver.transform) return;
        t.receiver.transform = new RTCRtpScriptTransform(worker, pair.id + '/' + t.mid);
      });
      const portZero = (sdp, mids) => sdp.replace(/^a=group:BUNDLE.*/m, (line) => line.split(' ').filter((mid) => mids.indexOf(mid) < 0).join(' '))
        .split(/^(?=m=)/m).map((part) => (mids.indexOf((/^a=mid:(\S+)/m.exec(part) || [])[1]) < 0 ? part : part.replace(/^(m=\S+) \d+/, '$1 0'))).join('');
      const ports = (sdp) => sdp.split(/^(?=m=)/m).slice(1).map((part) => (/^a=mid:(\S+)/m.exec(part) || [])[1] + (/^m=\S+ 0 /.test(part) ? 'off' : 'on')).join(' ');
      const look = async (pair) => {
        (await pair.b.getStats()).forEach((it) => {
          if (it.type !== 'inbound-rtp') return;
          const key = it.mid + ' ' + it.ssrc, one = pair.seen[key] = pair.seen[key] || { mid: it.mid, kind: it.kind, got: 0, packets: 0 };
          one.got = Math.max(one.got, (it.kind === 'video' ? it.framesDecoded : it.jitterBufferEmittedCount) || 0);
          one.packets = Math.max(one.packets, it.packetsReceived || 0);
        });
      };
      const watch = async (pair) => { while (!pair.isOver) { await look(pair).catch(() => {}); await wait(4); } };
      const sum = (pair, mid, what) => Object.values(pair.seen).filter((it) => it.mid === mid).reduce((all, it) => all + it[what], 0);
      const answers = async (pair, make) => {
        await pair.a.setLocalDescription(await pair.a.createOffer());
        await pair.b.setRemoteDescription(pair.a.localDescription);
        hold(pair);
        const sdp = await make();
        await pair.b.setLocalDescription({ type: 'answer', sdp: sdp });
        pair.text = ports(pair.b.localDescription.sdp);
        await pair.a.setRemoteDescription({ type: 'answer', sdp: sdp });
        hold(pair);
      };
      const usual = (pair) => answers(pair, async () => (await pair.b.createAnswer()).sdp);
      const open = async () => {
        const pair = { id: ++pairs, a: new RTCPeerConnection(), b: new RTCPeerConnection(), seen: {}, text: '' };
        [[pair.a, pair.b], [pair.b, pair.a]].forEach(([one, other]) => { one.onicecandidate = (e) => { if (e.candidate) other.addIceCandidate(e.candidate).catch(() => {}); }; });
        ['video', 'audio', 'video', 'audio'].forEach((kind) => pair.a.addTransceiver(track(kind), { direction: 'sendonly' }));
        await usual(pair);
        watch(pair);
        for (let i = 0; i < 400 && !['2', '3'].every((mid) => sum(pair, mid, 'packets') > 5 && came[pair.id + '/' + mid] > 2); i++) await wait(25);
        pair.ends = pair.b.getTransceivers().filter((t) => t.mid === '2' || t.mid === '3');
        pair.before = [sum(pair, '2', 'got'), sum(pair, '3', 'got')];
        pair.came = [came[pair.id + '/2'] || 0, came[pair.id + '/3'] || 0];
        return pair;
      };
      const states = (pair) => pair.ends.map((t) => t.mid + ' ' + t.direction + ' ' + t.currentDirection).join(', ');
      const off = ['2', '3'], stop = (pair) => pair.ends.forEach((t) => t.stop());
      const own = async (pair, change, told) => {
        const offer = (await pair.b.createOffer()).sdp, sdp = change(offer);
        await pair.b.setLocalDescription({ type: 'offer', sdp: sdp });
        pair.text = ports(pair.b.localDescription.sdp);
        pair.between = states(pair);
        await wait(400);
        pair.open = [sum(pair, '2', 'got'), sum(pair, '3', 'got')].join('+');
        await pair.a.setRemoteDescription({ type: 'offer', sdp: told ? offer : sdp });
        await pair.a.setLocalDescription(await pair.a.createAnswer());
        await pair.b.setRemoteDescription(pair.a.localDescription);
      };
      const ways = {
        'stop, wait, answer': async (pair) => { stop(pair); await wait(400); await usual(pair); },
        'stop just before the answer is made': (pair) => answers(pair, async () => { stop(pair); return (await pair.b.createAnswer()).sdp; }),
        'answer made, stop, answer set': (pair) => answers(pair, async () => { const sdp = (await pair.b.createAnswer()).sdp; stop(pair); return portZero(sdp, off); }),
        'answer with port 0, then stop': async (pair) => { await answers(pair, async () => portZero((await pair.b.createAnswer()).sdp, off)); pair.between = states(pair); await wait(400); stop(pair); },
        'offer with port 0, then stop': async (pair) => { await own(pair, (sdp) => portZero(sdp, off), false); await wait(400); stop(pair); },
        'offer with port 0, answered as if on': async (pair) => { await own(pair, (sdp) => portZero(sdp, off), true); await wait(400); stop(pair); },
        'answer inactive, then stop, answer': async (pair) => { pair.ends.forEach((t) => { t.direction = 'inactive'; }); await usual(pair); pair.between = states(pair); await wait(300); stop(pair); await wait(300); await usual(pair); },
        'offer inactive, then stop, answer': async (pair) => { pair.ends.forEach((t) => { t.direction = 'inactive'; }); await own(pair, (sdp) => sdp, false); await wait(300); stop(pair); await wait(300); await usual(pair); },
        'answer with port 0, new lines there, then stop': async (pair) => {
          await answers(pair, async () => portZero((await pair.b.createAnswer()).sdp, off));
          pair.between = states(pair);
          await wait(200);
          ['video', 'audio'].forEach((kind) => pair.a.addTransceiver(track(kind), { direction: 'sendonly' }));
          await usual(pair);
          await wait(700);
          stop(pair);
          await wait(300);
          pair.fresh = pair.b.getTransceivers().filter((t) => pair.ends.indexOf(t) < 0).slice(2).map((t) => t.mid + ' ' + t.currentDirection + ' came ' + (came[pair.id + '/' + t.mid] || 0) + ' got ' + sum(pair, t.mid, 'got')).join(', ');
        },
      };
      (async () => {
        say(navigator.userAgent);
        for (const name in ways) {
          let some = 0, tries = 0, refused = 0;
          for (let i = 0; i < 12; i++) {
            const pair = await open();
            let error = '';
            await Promise.race([ways[name](pair), wait(8000).then(() => { throw new Error('It takes too long'); })]).catch((e) => { error = String(e); });
            pair.end = states(pair);
            await wait(400);
            pair.isOver = true;
            const got = [sum(pair, '2', 'got') - pair.before[0], sum(pair, '3', 'got') - pair.before[1]], rest = sum(pair, '0', 'got') + sum(pair, '1', 'got');
            tries++;
            if (got[0] || got[1]) some++;
            if (error) refused++;
            say(name + ' #' + i + ': pictures ' + got[0] + ', samples ' + got[1] + '; before ' + pair.before.join('+') + ', others ' + rest + ', worker ' + pair.came.join('+') + '>' + (came[pair.id + '/2'] || 0) + '+' + (came[pair.id + '/3'] || 0) + '; text ' + pair.text + (pair.open ? '; while open ' + pair.open : '') + (pair.between ? '; once set ' + pair.between : '') + '; end ' + pair.end + (pair.fresh ? '; new ' + pair.fresh : '') + (error ? '; ' + error : ''));
            pair.a.close();
            pair.b.close();
          }
          say('SUM ' + name + ': ' + some + ' of ' + tries + ', refused ' + refused);
        }
      })().catch((e) => say('It broke: ' + e)).then(() => { window.isOver = true; });
    })();
    """.trimIndent()
