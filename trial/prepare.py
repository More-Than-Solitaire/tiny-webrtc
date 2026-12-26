import shutil,sys
shutil.copy('trial/TwoCallsTrial.kt','loopback/src/androidDeviceTest/kotlin/org/morethansolitaire/tinywebrtc/loopback/TwoCallsTrial.kt')
p='tiny-webrtc/src/commonMain/page/audio.js'; s=open(p,encoding='utf8').read()
if 'fix' in sys.argv[1]:
    s+="""
const say = (m) => console.log('OUTPUT ' + Math.round(performance.now()) + ' ' + m), output = new BroadcastChannel('output');
const again = () => { say('again'); const now = Array.from(voices.values()).filter((it) => !it.audio.paused).map((it) => { const stream = it.audio.srcObject; it.audio.srcObject = null; return [it, stream]; });
  later(200).then(() => now.forEach(([it, stream]) => { if (Array.from(voices.values()).indexOf(it) < 0) return; it.audio.srcObject = stream; it.audio.play().catch((e) => say(e)); })); };
output.onmessage = again;
setInterval(() => { let dead = false; voices.forEach((it) => { const now = it.audio.paused ? null : it.audio.currentTime; if (now !== null && now === it.time) dead = true; it.time = now; }); if (dead) { output.postMessage(''); again(); } }, 1000);
"""
else:
    s+="""
setInterval(() => voices.forEach((it) => console.log('OUTPUT ' + Math.round(performance.now()) + ' paused ' + it.audio.paused + ' time ' + it.audio.currentTime)), 1000);
"""
open(p,'w',encoding='utf8',newline='\n').write(s)
