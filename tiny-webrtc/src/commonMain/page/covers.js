// In the engine's page once an app encrypts, after sources.js. What the web view keeps back until it goes through what decrypts is only what comes from the sources it knew when a line started:
// with some named, it plays any other one as it is. So each line starts without any, and then the web view gets the description as the other side wrote it, as some servers only tell several people
// apart by their sources. A line that started like that plays nothing as it is, whatever is named later.
const PlainConnection = window.RTCPeerConnection;
// Whether a line that this side offered first has started like that too, whatever the answer names: so in Chrome 124, 145, 156 and 159, but not in 109, which then played sound as it was.
const startsWithOffer = Number((/Chrome\/(\d+)/.exec(navigator.userAgent) || [])[1]) >= 124;
// the text [sdp] of a description with the sources that [given] has in the same lines, where it has none
const withSources = (sdp, given) => {
  const all = given.split(/^m=/m);
  return sdp.split(/^m=/m).map((part, i) => (i && !/^a=ssrc/m.test(part) ? part + ((all[i] || '').match(/^a=ssrc.*\r?\n/gm) || []).join('') : part)).join('m=');
};
window.RTCPeerConnection = class extends PlainConnection {
  constructor(configuration) {
    super(configuration);
    // the lines that started without a named source, and whether that's for good, as a description can still be taken back until it's answered; none in a connection that doesn't encrypt
    if (configuration.encodedInsertableStreams) this.covered = new Map();
  }
  // what connection.js calls it, which begins none that can't do this
  guardAs(number) { this.number = number; }
  // What the app gave, from when WebRTC has a part of it until it has all, as the app can ask or be told at any time: candidates come meanwhile. Until WebRTC has any, it's the one before.
  get remoteDescription() {
    const it = super.remoteDescription, given = this.answered;
    if (this.toldBy && (it || {}).sdp !== this.before) return this.toldBy;
    // an offer taken back leaves the last answer
    return it && given && it.type === given.type ? { type: it.type, sdp: withSources(it.sdp, given.sdp) } : it;
  }
  // none for a line without a name, which others can have none of yet either
  lineOf(mid) { return mid && this.getTransceivers().find((t) => t.direction !== 'stopped' && t.mid === mid); }
  cover(mid) {
    const t = this.lineOf(mid);
    if (t && !this.covered.has(t)) this.covered.set(t, false);
    return t;
  }
  settle(isGood) { this.covered.forEach((is, t) => { if (isGood) this.covered.set(t, true); else if (!is) this.covered.delete(t); }); }
  // By WebRTC's own text, as the other side can write one that it reads in another way than a script. Whoever changes this: never decide from the other side's text what's safe to play.
  examine() {
    readBack({ remoteDescription: super.remoteDescription }).forEach(({ mid, isNamed }) => { if ((isNamed && !this.covered.has(this.lineOf(mid))) || !this.cover(mid)) throw uncoveredLine(mid); });
  }
  setLocalDescription(it) {
    if (this.covered && it.type === 'rollback') this.settle(false);
    return super.setLocalDescription(it).then(() => {
      if (!this.covered) return;
      if (it.type === 'answer') this.settle(true);
      if (it.type === 'offer' && startsWithOffer) this.localDescription.sdp.split(/^m=/m).forEach((part) => { if (!/^a=(sendonly|inactive)/m.test(part)) this.cover(midIn(part)); });
    });
  }
  setRemoteDescription(it) {
    if (!this.covered) return super.setRemoteDescription(it);
    const isOffer = it.type === 'offer', isBack = it.type === 'rollback', odd = !isBack && oddityOf(it.sdp);
    if (odd) return Promise.reject(new Error(odd));
    // an offer takes back one that this side made
    if (isBack || (isOffer && this.signalingState === 'have-local-offer')) this.settle(false);
    if (isBack) return super.setRemoteDescription(it);
    const sdp = withoutSources(it.sdp, (mid) => this.covered.has(this.lineOf(mid)));
    let isIn = false;
    this.before = (super.remoteDescription || {}).sdp;
    this.toldBy = it;
    return super.setRemoteDescription({ type: it.type, sdp: sdp }).then(() => {
      isIn = true;
      this.examine();
      if (isOffer && sdp !== it.sdp) return super.setRemoteDescription(it).then(() => this.examine());
      if (isOffer) return;
      // an answer can't be set twice, so WebRTC never has the sources of this one, only the app does; the next offer brings them
      this.answered = sdp !== it.sdp && it;
      this.settle(true);
    }).then(() => { this.toldBy = null; }, (e) => {
      this.toldBy = null;
      // half of it is there, which the app can't know
      if (isIn) {
        bridge.post(this.number + ' failed 0\n' + e);
        at(this.number).cut();
      }
      throw e;
    });
  }
};
