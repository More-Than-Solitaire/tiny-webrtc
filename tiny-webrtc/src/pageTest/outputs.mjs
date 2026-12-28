// A sound output for the tests of the page's scripts, whose clock behaves as those of Chrome do.

/** An AudioContext, for tests to add what they need; one that has no output says that it runs all the same, as in Chrome before 125 */
export class FakeOutput {
  state = 'running';
  /** How often the clock can still go on, each time that somebody looks */
  left = Infinity;
  /** How often it did */
  steps = 0;
  /** The modules it has */
  modules = [];
  audioWorklet = {
    addModule: async (url) => {
      this.modules.push(url);
      // Chrome stops the output and starts it again, and Android refuses that now and then: it takes one more step
      if (this.state === 'running') this.left = Math.min(this.left, 1);
    },
  };

  get currentTime() {
    if (this.state === 'running' && this.left > 0) {
      this.left--;
      this.steps++;
    }
    return this.steps;
  }

  /** Whether the clock still goes on, and not only for one more step */
  get isRunning() { return [1, 2, 3].map(() => this.currentTime).every((it, i, all) => !i || it > all[i - 1]); }

  async suspend() { if (this.state === 'running') this.state = 'suspended'; }
  async resume() { if (this.state === 'suspended') this.state = 'running'; }
  async close() { this.state = 'closed'; }
}
