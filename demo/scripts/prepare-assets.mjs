import { createRequire } from 'node:module';
import { mkdir, copyFile, writeFile } from 'node:fs/promises';
const require = createRequire(import.meta.url);
const publicDir = new URL('../public/', import.meta.url);
await mkdir(new URL('distros/', publicDir), { recursive: true });
await copyFile(require.resolve('unkernel-linux-react/vm-sw.js'), new URL('vm-sw.js', publicDir));
const version = require('unkernel/package.json').version;
for (const name of ['alpine.erofs', 'distros.json']) {
  const url = `https://github.com/pithings/unkernel/releases/download/v${version}/${name}`;
  const response = await fetch(url);
  if (!response.ok) throw new Error(`${url}: ${response.status}`);
  await writeFile(new URL(`distros/${name}`, publicDir), Buffer.from(await response.arrayBuffer()));
  console.log(`Downloaded ${name} (${version})`);
}
