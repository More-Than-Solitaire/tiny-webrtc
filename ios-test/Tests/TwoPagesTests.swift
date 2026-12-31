import UIKit
import WebKit
import XCTest

/// What the sound of a page does while another page of the app has some too, with none of the library's scripts. It prints that, and only fails if a page doesn't work
final class TwoPagesTests: XCTestCase {
    @MainActor
    private func open() async throws -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.mediaTypesRequiringUserActionForPlayback = []
        configuration.allowsInlineMediaPlayback = true
        let web = WKWebView(frame: CGRect(x: 0, y: 0, width: 1, height: 1), configuration: configuration)
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        try XCTUnwrap(scenes.first?.windows.first).insertSubview(web, at: 0)
        web.loadHTMLString("<!doctype html><title>t</title><body><script>" + PAGE + "</script>", baseURL: URL(string: "https://localhost/"))
        for _ in 0..<100 {
            try await Task.sleep(nanoseconds: 100_000_000)
            if let isThere = try? await web.callAsyncJavaScript("return typeof look === 'function'", contentWorld: .page) as? Bool, isThere { return web }
        }
        XCTFail("The page doesn't load")
        return web
    }

    @MainActor
    private func ask(_ web: WKWebView, _ script: String, _ arguments: [String: Any] = [:]) async throws -> String {
        try await web.callAsyncJavaScript(script, arguments: arguments, contentWorld: .page) as? String ?? "nothing"
    }

    /// Has `web` play a tone that `sender` sends it through WebRTC
    @MainActor
    private func call(_ sender: WKWebView, _ web: WKWebView) async throws {
        let offer = try await ask(sender, "return await offer()")
        let answer = try await ask(web, "return await receive(it)", ["it": offer])
        _ = try await ask(sender, "await accept(it); return ''", ["it": answer])
        _ = try await ask(web, "await isUp(); return ''")
    }

    /// Whether a page with a call goes on being heard, and its samples go on, as another page begins, pauses and is gone
    @MainActor
    func testTwoPages() async throws {
        for round in 1...2 {
            for collects in [false, true] {
                for what in ["call", "clip", "muted clip", "context", "samples", "same page"] {
                    for type in what == "call" ? ["", "ambient"] : [""] {
                        let sender = try await open(), first = try await open()
                        let second = what == "same page" ? first : try await open()
                        let name = "PAGES round \(round), \(collects ? "with samples" : "without samples"), \(what)\(type.isEmpty ? "" : ", " + type)"
                        func tell(_ when: String) async throws {
                            var says = "first " + (try await ask(first, "return await look()"))
                            if second !== first, second.superview != nil { says += " || second " + (try await ask(second, "return await look()")) }
                            print("\(name) | \(when) | \(says)")
                        }
                        if !type.isEmpty {
                            for web in [first, second] { _ = try await ask(web, "if (navigator.audioSession) navigator.audioSession.type = it; return ''", ["it": type]) }
                        }
                        try await call(sender, first)
                        if collects { _ = try await ask(first, "await collect(); return ''") }
                        try await tell("alone")
                        if what == "call" || what == "same page" || what == "samples" { try await call(sender, second) }
                        if what == "samples" { _ = try await ask(second, "await collect(); mute(); return ''") }
                        if what == "clip" || what == "muted clip" { _ = try await ask(second, "await clip(it); return ''", ["it": what == "muted clip"]) }
                        if what == "context" { _ = try await ask(second, "await hum(); return ''") }
                        try await tell("another began")
                        if second !== first {
                            _ = try await ask(second, "stop(); return ''")
                            try await tell("the other paused")
                            try await Task.sleep(nanoseconds: 4_000_000_000)
                            try await tell("4 s later")
                            _ = try await ask(second, "again(); return ''")
                            try await tell("the other goes on")
                            if collects {
                                _ = try await ask(first, "contexts.forEach((it) => it.resume().catch(() => {})); return ''")
                                try await tell("only the samples asked to go on")
                            }
                            second.removeFromSuperview()
                            _ = try? await ask(second, "location.href = 'about:blank'; return ''")
                            try await Task.sleep(nanoseconds: 1_000_000_000)
                            try await tell("the other is gone")
                            _ = try await ask(first, "again(); return ''")
                            try await tell("asked to go on")
                        }
                        first.removeFromSuperview()
                        sender.removeFromSuperview()
                    }
                }
            }
        }
    }
}

/// The page's script
private let PAGE = #"""
const wait = (ms) => new Promise((done) => setTimeout(done, ms));
const pcs = [], elements = [], contexts = [], changes = [], since = performance.now();
const said = (what) => changes.push(what + ' at ' + Math.round(performance.now() - since));
let blocks = 0, tone = null, waits = null;
const gathered = (pc) => Promise.race([wait(3000), new Promise((done) => { const see = () => { if (pc.iceGatheringState === 'complete') done(); }; pc.onicegatheringstatechange = see; see(); })]);
function output() {
  const it = new AudioContext();
  it.onstatechange = () => said('output ' + it.state);
  contexts.push(it);
  it.resume().catch(() => {});
  return it;
}
function element(name) {
  const it = new Audio();
  it.onpause = () => said(name + ' paused');
  it.onplaying = () => said(name + ' plays');
  elements.push(it);
  return it;
}
function tones(context, to) {
  const it = context.createOscillator();
  it.frequency.value = 500;
  it.connect(to);
  it.start();
}
// the sending side
async function offer() {
  if (!tone) { const context = output(), out = context.createMediaStreamDestination(); tones(context, out); tone = out.stream; }
  const pc = waits = new RTCPeerConnection();
  pcs.push(pc);
  pc.addTransceiver(tone.getAudioTracks()[0], { direction: 'sendonly', streams: [tone] });
  await pc.setLocalDescription(await pc.createOffer());
  await gathered(pc);
  return pc.localDescription.sdp;
}
const accept = (sdp) => waits.setRemoteDescription({ type: 'answer', sdp: sdp });
// the side that plays, as the library does: an element for each line, and no AudioContext
async function receive(sdp) {
  const pc = new RTCPeerConnection();
  pcs.push(pc);
  await pc.setRemoteDescription({ type: 'offer', sdp: sdp });
  await pc.setLocalDescription(await pc.createAnswer());
  const it = element('call');
  it.srcObject = new MediaStream([pc.getReceivers()[0].track]);
  it.play().catch((e) => said('refused ' + e.name));
  await gathered(pc);
  return pc.localDescription.sdp;
}
async function isUp() {
  const pc = pcs[pcs.length - 1];
  for (let i = 0; i < 100 && pc.connectionState !== 'connected'; i++) await wait(100);
  if (pc.connectionState !== 'connected') throw new Error('It is ' + pc.connectionState);
  await wait(500);
}
// collects the last call's samples, as the library does
async function collect() {
  const context = output();
  const script = "registerProcessor('tap', class extends AudioWorkletProcessor { process(inputs) { const it = inputs[0][0]; let most = 0; if (it) for (const one of it) most = Math.max(most, Math.abs(one)); this.port.postMessage(most); return true; } })";
  await context.audioWorklet.addModule(URL.createObjectURL(new Blob([script], { type: 'text/javascript' })));
  const node = new AudioWorkletNode(context, 'tap');
  node.port.onmessage = (e) => { if (e.data > 0.01) blocks++; };
  context.createMediaStreamSource(new MediaStream([pcs[pcs.length - 1].getReceivers()[0].track])).connect(node).connect(context.createMediaStreamDestination());
  await wait(500);
}
function mute() { elements.forEach((it) => { it.muted = true; }); }
// a sound file of the app's, without WebRTC
async function clip(isMuted) {
  const rate = 8000, size = rate, data = new DataView(new ArrayBuffer(44 + size * 2));
  const text = (at, it) => Array.from(it).forEach((one, i) => data.setUint8(at + i, one.charCodeAt(0)));
  text(0, 'RIFF'); data.setUint32(4, 36 + size * 2, true); text(8, 'WAVEfmt '); data.setUint32(16, 16, true); data.setUint16(20, 1, true); data.setUint16(22, 1, true);
  data.setUint32(24, rate, true); data.setUint32(28, rate * 2, true); data.setUint16(32, 2, true); data.setUint16(34, 16, true); text(36, 'data'); data.setUint32(40, size * 2, true);
  for (let i = 0; i < size; i++) data.setInt16(44 + i * 2, 8000 * Math.sin(2 * Math.PI * 440 * i / rate), true);
  const it = element('clip');
  it.loop = true;
  it.muted = isMuted;
  it.src = URL.createObjectURL(new Blob([data], { type: 'audio/wav' }));
  it.play().catch((e) => said('refused ' + e.name));
  await wait(500);
}
// a tone that an AudioContext plays aloud
async function hum() { const it = output(); tones(it, it.destination); await wait(500); }
function stop() { elements.forEach((it) => it.pause()); contexts.forEach((it) => it.suspend()); }
function again() { elements.forEach((it) => { if (it.paused) it.play().catch((e) => said('refused ' + e.name)); }); contexts.forEach((it) => it.resume().catch(() => {})); }
// what is played and collected in a second, and what changed since the last look
async function look() {
  await wait(500);
  const from = elements.map((it) => it.currentTime), was = blocks, outputs = contexts.map((it) => it.currentTime);
  await wait(1000);
  return elements.map((it, i) => (it.paused ? 'PAUSED' : 'plays') + ' +' + (it.currentTime - from[i]).toFixed(2)).join(', ')
    + contexts.map((it, i) => ' | output ' + it.state + ' +' + (it.currentTime - outputs[i]).toFixed(2)).join('') + ' | ' + (blocks - was) + ' blocks | ' + changes.splice(0).join(', ');
}
"""#
