import { readFileSync } from 'node:fs';
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { createRequire } from 'node:module';
import { dirname, join } from 'node:path';

// Exercise the actual patched dependency, including an already-queued stale
// timeout callback, rather than reimplementing its waiter in the test.
test('completed prompt timers cannot drop a later long-running init waiter', async () => {
  const require = createRequire(import.meta.url);
  const source = readFileSync(join(dirname(require.resolve('unkernel-linux-react')), 'TerminalView.js'), 'utf8');
  const start = source.indexOf('const nextPrompt =');
  const end = source.indexOf('            skipRef.current', start);
  assert.ok(start >= 0 && end > start, 'upstream prompt implementation is available');
  const timers = [];
  const cancelled = [];
  const make = new Function('setTimeout', 'clearTimeout', `let waiter;
    ${source.slice(start, end)}
    return { wait: nextPrompt, pending: () => !!waiter,
      prompt(status) { const w = waiter; waiter = null; w?.(status); } };`);
  const shell = make(fn => { timers.push(fn); return timers.length; }, id => cancelled.push(id));
  const initial = shell.wait(20000);
  shell.prompt(0);
  assert.equal(await initial, 0);
  assert.deepEqual(cancelled, [1]);
  const setup = shell.wait();
  timers[0]();
  assert.equal(shell.pending(), true, 'a stale callback preserves the setup waiter');
  shell.prompt(0);
  assert.equal(await setup, 0);
});
