import UIKit
import WebKit
import XCTest

/// Whether WebKit takes an answer, then the same offer and the answer again, and what a page hears of that, with none of the library's scripts
final class PlainPageTests: XCTestCase {
    @MainActor
    func testTakesTheSameOfferAgain() async throws {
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
            isThere = (try? await web.callAsyncJavaScript("return typeof again === 'function'", contentWorld: .page) as? Bool) ?? false
        }
        XCTAssertTrue(isThere)
        for kind in try await web.callAsyncJavaScript("return againKinds", contentWorld: .page) as? [String] ?? [] {
            for it in try await web.callAsyncJavaScript("return await again(kind)", arguments: ["kind": kind], contentWorld: .page) as? [String] ?? [] { print(it) }
        }
    }
}

/// The page's script
private let PAGE = #"""
window.main = (() => {
// Whether an answer can be followed by the same offer and the answer again, and what a page hears of that.
const wait = (ms) => new Promise((done) => setTimeout(done, ms));
async function again(kind) {
  const context = window.sound = window.sound || new (window.AudioContext || window.webkitAudioContext)(), said = [];
  await Promise.race([context.resume(), wait(2000)]);
  const mine = new RTCPeerConnection(), theirs = new RTCPeerConnection();
  const early = [[], []], join = (from, to, i) => { from.onicecandidate = (e) => { if (from === mine) said.push(e.candidate && e.candidate.candidate ? 'candidate' : 'last candidate'); if (!e.candidate) return; if (early[i]) early[i].push(e.candidate); else to.addIceCandidate(e.candidate).catch(() => {}); }; };
  join(mine, theirs, 0); join(theirs, mine, 1);
  for (const type of ['signalingstatechange', 'negotiationneeded', 'icegatheringstatechange', 'iceconnectionstatechange', 'connectionstatechange']) {
    mine.addEventListener(type, () => said.push(type.replace('statechange', '') + (type === 'negotiationneeded' ? '' : ' ' + { s: mine.signalingState, i: type.startsWith('iceg') ? mine.iceGatheringState : mine.iceConnectionState, c: mine.connectionState }[type[0]])));
  }
  mine.ontrack = () => said.push('track');
  if (kind === 'with a channel') mine.createDataChannel('x');
  const tone = context.createOscillator(), out = context.createMediaStreamDestination();
  tone.frequency.value = 700; tone.connect(out); tone.start();
  const lines = [0, 1, 2].map(() => mine.addTransceiver('audio', { direction: 'recvonly' }));
  let offer = '';
  const agree = async (isTwice, change = (it) => it, meanwhile = () => {}, options) => {
    offer = (await mine.createOffer(options)).sdp;
    await mine.setLocalDescription({ type: 'offer', sdp: offer });
    await theirs.setRemoteDescription({ type: 'offer', sdp: offer });
    for (const t of theirs.getTransceivers()) if (t.direction !== 'stopped') { t.direction = 'sendonly'; await t.sender.replaceTrack(out.stream.getAudioTracks()[0]); }
    const made = await theirs.createAnswer();
    await theirs.setLocalDescription(made);
    const sdp = change(made.sdp), from = performance.now();
    for (let i = 0; i < (isTwice ? 2 : 0); i++) {
      await mine.setRemoteDescription({ type: 'answer', sdp: sdp.replace(/^a=ssrc.*\r\n/gm, '') });
      meanwhile();
      const gone = sdp.split(/^m=/m).slice(1).filter((part) => /^\S+ 0 /.test(part)).map((part) => /^a=mid:(\S+)/m.exec(part)[1]);
      const text = offer.replace(/^a=group:BUNDLE.*/m, (line) => line.split(' ').filter((mid) => gone.indexOf(mid) < 0).join(' ')).split(/^m=/m).map((part, i) => (i && gone.indexOf(/^a=mid:(\S+)/m.exec(part)[1]) >= 0 ? part.replace(/^(\S+) \d+/, '$1 0') : part)).join('m=');
      await mine.setLocalDescription({ type: 'offer', sdp: text });
    }
    await mine.setRemoteDescription({ type: 'answer', sdp });
    [mine, theirs].forEach((it, i) => { const all = early[1 - i]; early[1 - i] = null; (all || []).forEach((one) => it.addIceCandidate(one).catch(() => {})); });
    return Math.round(performance.now() - from);
  };
  const seen = [];
  const look = async (what, ms) => {
    for (let i = 0; i < 100 && mine.connectionState !== 'connected'; i++) await wait(100);
    const count = async () => { const all = {}; (await mine.getStats()).forEach((s) => { if (s.type === 'inbound-rtp') all[s.mid] = (all[s.mid] || 0) + (s.totalAudioEnergy || 0); }); return all; };
    const before = await count();
    await wait(1000);
    const after = await count(), direct = mine.getTransceivers().map((t) => `${t.mid} ${t.direction}/${t.currentDirection}`).join(', ');
    seen.push(`${what} (${ms} ms): ${mine.connectionState}, energy ${Object.keys(after).map((mid) => mid + ' +' + (after[mid] - (before[mid] || 0)).toFixed(2)).join(', ')} | ${direct} | ${said.splice(0).join(', ')}`);
  };
  // web views only decode what something plays
  const element = document.createElement('audio');
  element.srcObject = new MediaStream(lines.map((t) => t.receiver.track));
  element.play().catch(() => {});
  try {
    await look('at first', await agree(false));
    if (kind === 'turned down') await look('twice', await agree(true, (sdp) => sdp.split(/^m=/m).map((part, i) => (i === 3 ? part.replace(/^(\S+) \d+/, '$1 0').replace(/^a=sendonly/m, 'a=inactive') : part)).join('m=').replace(/^(a=group:BUNDLE.*) \S+$/m, '$1')));
    else if (kind === 'stopped meanwhile') { let isDone = false; await look('twice', await agree(true, undefined, () => { if (!isDone) lines[2].stop(); isDone = true; })); }
    else if (kind === 'another way') await look('twice', await agree(true, undefined, undefined, { iceRestart: true }));
    else if (kind === 'new line') { mine.addTransceiver('audio', { direction: 'recvonly' }); await look('twice', await agree(true)); }
    else if (kind === 'added meanwhile') { let isDone = false; await look('twice', await agree(true, undefined, () => { if (!isDone) mine.addTransceiver('audio', { direction: 'recvonly' }); isDone = true; })); }
    else await look('twice', await agree(true));
    await look('later', await agree(true));
    await look('at last', await agree(false));
  } catch (e) { seen.push('FAILED ' + e + ' | ' + said.join(', ')); }
  mine.close(); theirs.close(); tone.stop(); element.srcObject = null;
  return seen.map((it) => `AGAIN ${kind} | ${it}`);
}
const KINDS = ['as it is', 'with a channel', 'turned down', 'stopped meanwhile', 'another way', 'new line', 'added meanwhile'];
async function main() { const all = []; for (const kind of KINDS) all.push(...await again(kind)); return all; }
window.againKinds = KINDS; window.again = again;
return main;
})();
"""#
