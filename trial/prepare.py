import sys
T='tiny-webrtc-compat/src/androidTest/java/org/webrtc/AudioTest.java'
js='''const log = (m) => console.log('SILENT ' + Math.round(performance.now()) + ' ' + m); window.pcs = new Set();
const setLocal = RTCPeerConnection.prototype.setLocalDescription; RTCPeerConnection.prototype.setLocalDescription = function (it) { pcs.add(this); return setLocal.call(this, it); };
setInterval(() => pcs.forEach((pc) => { if (pc.signalingState === 'closed') return pcs.delete(pc); real.call(pc).then((all) => { let out = ''; all.forEach((s) => { if (s.type === 'outbound-rtp') out += ' sent ' + s.packetsSent; if (s.type === 'inbound-rtp') out += ' came ' + s.packetsReceived; if (s.type === 'track' && s.remoteSource) out += ' played ' + s.totalSamplesDuration + ' level ' + s.audioLevel; });
  const mic = made.all.filter((it) => it.readyState === 'live').map((it) => loudness(it)).join(); log('context ' + made.context.state + ' mic ' + mic + out + ' elements ' + Array.from(document.querySelectorAll('audio,video')).map((it) => it.paused).join()); }); }), 1000);
'''
lit=' + '.join('"'+l.replace('\\','\\\\').replace('"','\\"')+'\\n"' for l in js.strip().split('\n'))
s=open(T,encoding='utf8').read(); a='  /** Otherwise an app would go on showing that it records */'
assert s.count(a)==1
s=s.replace(a,'''  /** Whether it's heard within 15 s */
  private boolean isHeard(Side side) throws Exception {
    for (long end = System.nanoTime() + 15_000_000_000L; System.nanoTime() < end; Thread.sleep(100)) if (side.heard()[0] > 0.1) return true;
    return false;
  }

  private void note(String what, int round, boolean isOk) {
    android.util.Log.w("ROUND", what + " " + round + (isOk ? " ok" : " STUCK [silent]") + " after 0");
  }

  private void lostAgain(String how, long waitMs) throws Exception {
    for (int round = 0; round < 8; round++) {
      Side us = new Side(), them = new Side();
      made.run('''+lit+''');
      us.connection.addTrack(track);
      negotiate(us, them);
      note(how, round, isHeard(them));
      Thread.sleep(waitMs);
      HiddenPage page = us.connection.page();
      if (how.equals("crash")) {
        android.webkit.WebView web = LostPage.webView(page);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> web.loadUrl("chrome://crash"));
      } else {
        LostPage.lose(page);
      }
      for (int i = 0; i < 600 && page.isAlive(); i++) Thread.sleep(50);
      assertFalse(page.isAlive());
      sides.clear();
    }
  }

  @Test
  public void trialLost() throws Exception { lostAgain("lost", 0); }

  @Test
  public void trialCrash() throws Exception { lostAgain("crash", 0); }

  /** One factory's connections close while another's go on */
  private void other(String how, boolean overlaps) throws Exception {
    for (int round = 0; round < 8; round++) {
      PeerConnectionFactory first = factory;
      AudioSource firstSource = source;
      Side a = new Side(), b = new Side();
      a.connection.addTrack(track);
      negotiate(a, b);
      assertTrue(isHeard(b));
      factory = PeerConnectionFactory.builder().setAudioDeviceModule(module).createPeerConnectionFactory();
      source = factory.createAudioSource(new MediaConstraints());
      track = factory.createAudioTrack("mic", source);
      if (!overlaps) { a.connection.dispose(); b.connection.dispose(); firstSource.dispose(); first.dispose(); }
      Side c = new Side(), d = new Side();
      made.run('''+lit+''');
      c.connection.addTrack(track);
      negotiate(c, d);
      boolean before = isHeard(d);
      if (overlaps) { a.connection.dispose(); b.connection.dispose(); firstSource.dispose(); first.dispose(); }
      Thread.sleep(3000);
      note(how + (before ? "" : "-never"), round, isHeard(d));
      c.connection.dispose(); d.connection.dispose();
      sides.clear();
      Thread.sleep(1500);
    }
  }

  @Test
  public void trialOther() throws Exception { other("other", true); }

  @Test
  public void trialNext() throws Exception { other("next", false); }

'''+a)
open(T,'w',encoding='utf8',newline='\n').write(s)
