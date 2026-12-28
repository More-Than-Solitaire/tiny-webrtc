// Tests of page/outputs.js, which gives the other scripts a sound output that runs, with fake ones. Run with `node --test tiny-webrtc/src/pageTest/outputs.test.mjs`.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import vm from 'node:vm';
import { FakeOutput } from './outputs.mjs';
import { script } from './script.mjs';

const soon = async () => { for (let i = 0; i < 10; i++) await new Promise(setImmediate); };

/** A page with the script. `made` are the outputs it opened, each of which `each` got first, and `pass` lets the time pass that it waits. */
function opening(each = () => {}) {
  const made = [], waits = [];
  class AudioContext extends FakeOutput { constructor() { super(); made.push(this); each(this, made.length); } }
  const context = vm.createContext({ AudioContext, later: () => new Promise((done) => waits.push(done)) });
  context.window = context;
  vm.runInContext(script('outputs', 'PeerPage'), context);
  return { made, open: (isOver, load) => context.openOutput(isOver, () => {}, load), async pass() { waits.splice(0).forEach((it) => it()); await soon(); } };
}
const module = (it) => it.audioWorklet.addModule('module');

test('an output gets its module while it stands still, and runs afterwards', async () => {
  const page = opening();
  const it = await page.open(() => false, module);
  assert.equal(it, page.made[0]);
  assert.deepEqual(it.modules, ['module']);
  assert.ok(it.isRunning);
  assert.equal(page.made.length, 1);
});

test('one that needs no module runs at once', async () => {
  const page = opening((it) => { it.suspend = () => assert.fail('It was stopped'); });
  assert.ok((await page.open(() => false)).isRunning);
});

test('one whose clock stands still after its module is closed, and another one is taken', async () => {
  // it ran before that, so its clock isn't at 0
  const page = opening((it, number) => { if (number === 1) { it.steps = 5; it.audioWorklet.addModule = async () => { it.left = 0; }; } });
  let got = null;
  page.open(() => false, module).then((it) => { got = it; });
  await soon();
  assert.equal(got, null);
  for (let i = 0; i < 200 && !got; i++) await page.pass();
  assert.deepEqual(page.made.map((it) => it.state), ['closed', 'running']);
  assert.equal(got, page.made[1]);
  assert.deepEqual(got.modules, ['module']);
});

test('if the module fails, so does that, and nothing stays open', async () => {
  const page = opening((it) => { it.audioWorklet.addModule = async () => { throw 'No module'; }; });
  await assert.rejects(page.open(() => false, module), (e) => e === 'No module');
  assert.deepEqual(page.made.map((it) => it.state), ['closed']);
});

test('a web view that never says that it stopped gets the module after a while', async () => {
  const page = opening((it) => { it.suspend = () => { it.state = 'suspended'; return new Promise(() => {}); }; });
  let got = null;
  page.open(() => false, module).then((it) => { got = it; });
  await soon();
  assert.deepEqual(page.made[0].modules, []);
  await page.pass();
  assert.ok(got.isRunning);
});

test('if nobody waits any more while the module comes, the output is closed', async () => {
  let ready, isOver = false;
  const page = opening((it) => { it.audioWorklet.addModule = () => new Promise((done) => { ready = done; }); });
  const got = page.open(() => isOver, module);
  await soon();
  isOver = true;
  ready();
  await soon();
  await page.pass();
  assert.equal(await got, null);
  assert.deepEqual(page.made.map((it) => it.state), ['closed']);
});
