// unkernel-linux-react 0.1.0 leaves timeout callbacks alive after a prompt.
// An old callback can clear a newer waiter's reference while a long init command
// is running, permanently locking the terminal. Keep this local until upstream
// ships the fix; fail loudly if an upgrade changes the expected source.
import { createRequire } from 'node:module';
import { readFile, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
const require = createRequire(import.meta.url);
const file = join(dirname(require.resolve('unkernel-linux-react')), 'TerminalView.js');
const source = await readFile(file, 'utf8');
const marker = '// swapper: cancel completed prompt timers';
if (!source.includes(marker)) {
  const before = `            const nextPrompt = (timeoutMs) => new Promise((res) => {
                waiter = (s) => res(s);
                if (timeoutMs)
                    setTimeout(() => { if (waiter) {
                        waiter = null;
                        res(null);
                    } }, timeoutMs);
            });`;
  const after = `            ${marker}
            const nextPrompt = (timeoutMs) => new Promise((res) => {
                let timer;
                const done = (status) => {
                    clearTimeout(timer);
                    if (waiter === done) waiter = null;
                    res(status);
                };
                waiter = done;
                if (timeoutMs) timer = setTimeout(() => {
                    if (waiter === done) done(null);
                }, timeoutMs);
            });`;
  if (!source.includes(before)) throw new Error('unkernel TerminalView changed; review the prompt timer patch');
  await writeFile(file, source.replace(before, after));
  console.log('Fixed unkernel-linux-react prompt timer lifecycle');
}
