// In the engine's page once an app encrypts, after sources.js. What the web view keeps back until it goes through what decrypts is only what comes from the sources it knew when a line started:
// with some named, it plays any other one as it is. So each line starts without any, and then the web view gets the description as the other side wrote it, as some servers only tell several people
// apart by their sources. A line that started like that plays nothing as it is, whatever is named later, and so does one that this side offered first. That was tried with Chrome 156 and 159.
const PlainConnection = window.RTCPeerConnection;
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
    const it = super.remoteDescription;
    return this.toldBy && (it || {}).sdp !== this.before ? this.toldBy : it;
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
      if (it.type === 'offer') this.localDescription.sdp.split(/^m=/m).forEach((part) => { if (!/^a=(sendonly|inactive)/m.test(part)) this.cover(midIn(part)); });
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
      // an answer can't be set twice, and has no lines but those that this side offered
      if (isOffer && sdp !== it.sdp) return super.setRemoteDescription(it).then(() => this.examine());
      if (!isOffer) this.settle(true);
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
