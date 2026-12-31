import UIKit
import WebKit
import XCTest

/// Which tones a page can still begin to send in a call that goes on, and whether an answer can come in steps from the first on, with none of the library's scripts
final class PlainPageTests: XCTestCase {
    @MainActor
    func testTones() async throws {
        for i in 0..<8 {
            let configuration = WKWebViewConfiguration()
            configuration.mediaTypesRequiringUserActionForPlayback = []
            configuration.allowsInlineMediaPlayback = true
            let web = WKWebView(frame: CGRect(x: 0, y: 0, width: 1, height: 1), configuration: configuration)
            let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
            try XCTUnwrap(scenes.first?.windows.first).insertSubview(web, at: 0)
            defer { web.removeFromSuperview() }
            web.loadHTMLString("<!doctype html><title>t</title><body><script>" + PAGE + "</script>", baseURL: URL(string: "https://localhost/"))
            var isThere = false
            for _ in 0..<100 where !isThere {
                try await Task.sleep(nanoseconds: 100_000_000)
                isThere = (try? await web.callAsyncJavaScript("return typeof askOne === 'function'", contentWorld: .page) as? Bool) ?? false
            }
            XCTAssertTrue(isThere)
            do {
                for it in try await web.callAsyncJavaScript("return await askOne(i)", arguments: ["i": i], contentWorld: .page) as? [String] ?? [] { print(it) }
            } catch { print("FAILED \(i): \(error)") }
        }
    }
}

/// The page's script
private let PAGE = #"""
window.main = (() => {
// Which tones a page can still begin to send in a call that goes on, and whether an answer can come in two steps from the very first on.
const wait = (ms) => new Promise((done) => setTimeout(done, ms));
const worker = new Worker(URL.createObjectURL(new Blob(['onrtctransform = (e) => e.transformer.readable.pipeTo(e.transformer.writable).catch(() => {});'])));
async function tones(isAmbient, isThrough) {
  if (isAmbient && navigator.audioSession) navigator.audioSession.type = 'ambient';
  const context = new (window.AudioContext || window.webkitAudioContext)(), quiet = new (window.AudioContext || window.webkitAudioContext)(), seen = [];
  await Promise.race([context.resume(), wait(2000)]);
  quiet.suspend().catch(() => {});
  const silence = quiet.createMediaStreamDestination().stream.getAudioTracks()[0];
  const tone = () => { const it = context.createOscillator(), out = context.createMediaStreamDestination(); it.frequency.value = 700; it.connect(out); it.start(); return { it, track: out.stream.getAudioTracks()[0] }; };
  const first = tone(), early = [tone(), tone(), tone()];
  const mine = new RTCPeerConnection(), theirs = new RTCPeerConnection();
  mine.onicecandidate = (e) => e.candidate && theirs.addIceCandidate(e.candidate).catch(() => {});
  theirs.onicecandidate = (e) => e.candidate && mine.addIceCandidate(e.candidate).catch(() => {});
  const elements = [];
  theirs.ontrack = (e) => { const it = document.createElement('audio'); it.srcObject = new MediaStream([e.track]); it.play().catch(() => {}); elements.push(it); };
  const agree = async () => { await mine.setLocalDescription(await mine.createOffer()); await theirs.setRemoteDescription(mine.localDescription); await theirs.setLocalDescription(await theirs.createAnswer()); await mine.setRemoteDescription(theirs.localDescription); };
  mine.addTransceiver(first.track, { direction: 'sendonly' });
  await agree();
  await wait(4000);
  const kinds = {
    'the same track': () => first.track,
    'a clone of it': () => first.track.clone(),
    'a tone from before': () => early.pop().track,
    'a new end of the same tone': () => { const out = context.createMediaStreamDestination(); first.it.connect(out); return out.stream.getAudioTracks()[0]; },
    'a new tone': () => tone().track,
  };
  for (const way of ['given at once', 'given instead of silence', 'given after the answer']) for (const kind of Object.keys(kinds)) {
    const t = mine.addTransceiver(way === 'given at once' ? kinds[kind]() : 'audio', { direction: 'sendonly' });
    if (isThrough) t.sender.transform = new RTCRtpScriptTransform(worker, {});
    if (way !== 'given at once') await t.sender.replaceTrack(silence);
    if (way === 'given instead of silence') await t.sender.replaceTrack(kinds[kind]());
    await agree();
    if (way === 'given after the answer') { await wait(300); await t.sender.replaceTrack(kinds[kind]()); }
    await wait(1500);
    let packets = 0, energy = 0, old = 0;
    (await t.sender.getStats()).forEach((s) => { if (s.type === 'outbound-rtp') packets += s.packetsSent; });
    (await theirs.getStats()).forEach((s) => { if (s.type === 'inbound-rtp' && s.mid === t.mid) energy += s.totalAudioEnergy || 0; });
    (await mine.getTransceivers()[0].sender.getStats()).forEach((s) => { if (s.type === 'outbound-rtp') old += s.packetsSent; });
    seen.push(`TONES ${isAmbient ? 'ambient' : 'as usual'}${isThrough ? ', through a script' : ''} | ${kind}, ${way}: ${packets} packets, energy ${energy.toFixed(2)} | the first line ${old} packets, ${context.state}, ${mine.connectionState}, muted ${t.sender.track && t.sender.track.muted}`);
  }
  mine.close(); theirs.close(); elements.forEach((it) => { it.srcObject = null; }); context.close(); quiet.close();
  return seen;
}
async function steps(count, isNamed) {
  const context = new (window.AudioContext || window.webkitAudioContext)(), said = [];
  await Promise.race([context.resume(), wait(2000)]);
  const tone = context.createOscillator(), out = context.createMediaStreamDestination();
  tone.connect(out); tone.start();
  const mine = new RTCPeerConnection(), theirs = new RTCPeerConnection(), early = [];
  mine.onicecandidate = (e) => { said.push('candidate'); e.candidate && theirs.addIceCandidate(e.candidate).catch(() => {}); };
  let isThere = false;
  theirs.onicecandidate = (e) => { if (!e.candidate) return; if (isThere) mine.addIceCandidate(e.candidate).catch(() => {}); else early.push(e.candidate); };
  const lines = Array.from({ length: count }, () => mine.addTransceiver('audio', { direction: 'recvonly' }));
  const element = document.createElement('audio');
  element.srcObject = new MediaStream(lines.map((t) => t.receiver.track));
  element.play().catch(() => {});
  const offer = (await mine.createOffer()).sdp;
  await mine.setLocalDescription({ type: 'offer', sdp: offer });
  await theirs.setRemoteDescription({ type: 'offer', sdp: offer });
  // packets that don't say which line they're for
  const bare = (sdp) => (isNamed ? sdp : sdp.replace(/^a=extmap:.*sdes:mid.*\r\n/gm, ''));
  if (!isNamed) { theirs.close(); }
  const other = isNamed ? theirs : new RTCPeerConnection();
  if (!isNamed) { other.onicecandidate = theirs.onicecandidate; mine.onicecandidate = (e) => { said.push('candidate'); e.candidate && other.addIceCandidate(e.candidate).catch(() => {}); }; await other.setRemoteDescription({ type: 'offer', sdp: bare(offer) }); }
  for (const t of other.getTransceivers()) { t.direction = 'sendonly'; await t.sender.replaceTrack(out.stream.getAudioTracks()[0]); }
  const made = await other.createAnswer();
  await other.setLocalDescription(made);
  const line = (/^a=extmap:.*sdes:mid.*\r\n/m.exec(offer) || [''])[0], sdp = isNamed ? made.sdp : made.sdp.replace(/^a=mid:.*\r\n/gm, (it) => it + line), from = performance.now();
  let failure = '';
  try {
    await mine.setRemoteDescription({ type: 'answer', sdp: sdp.replace(/^a=ssrc.*\r\n/gm, '') });
    await mine.setLocalDescription({ type: 'offer', sdp: offer });
    await mine.setRemoteDescription({ type: 'answer', sdp });
  } catch (e) { failure = String(e); }
  const ms = Math.round(performance.now() - from);
  isThere = true;
  early.forEach((it) => mine.addIceCandidate(it).catch(() => {}));
  for (let i = 0; i < 100 && mine.connectionState !== 'connected'; i++) await wait(100);
  await wait(1500);
  const energy = [];
  (await mine.getStats()).forEach((s) => { if (s.type === 'inbound-rtp') energy.push((s.totalAudioEnergy || 0).toFixed(2)); });
  const result = `STEPS from the first answer on, ${count} lines, packets ${isNamed ? 'say' : "don't say"} which: ${ms} ms ${failure} ${mine.connectionState}, energy ${energy.join(', ')} | ${said.length} candidates`;
  mine.close(); other.close(); theirs.close(); element.srcObject = null; context.close();
  return [result];
}
const KINDS = [['tones', false], ['tones', true], ['tones', false, true], ['tones', true, true], ['steps', 1, true], ['steps', 3, true], ['steps', 1, false], ['steps', 3, false]];
const ask = (i) => (KINDS[i][0] === 'tones' ? tones : steps)(...KINDS[i].slice(1));
async function main() { const all = []; for (let i = 0; i < KINDS.length; i++) all.push(...await ask(i)); return all; }
window.askCount = KINDS.length; window.askOne = ask;
return main;
})();
"""#
