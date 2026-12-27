import { build } from 'esbuild'
await build({
  entryPoints: ['app.jsx'],
  outfile: 'dist/swapper.mjs',
  bundle: true,
  target: 'node22',
  platform: 'node',
  format: 'esm',
  minify: true,
  define: { 'process.env.NODE_ENV': '"production"' },
  banner: { js: "import {createRequire} from 'node:module'; const require=createRequire(import.meta.url);" },
  plugins: [
    {
      name: 'omit-ink-devtools',
      setup(builder) {
        // Ink loads the optional React DevTools integration only in development.
        builder.onResolve({ filter: /^\.\/devtools\.js$/ }, (args) =>
          /[\\/]ink[\\/]build[\\/]reconciler\.js$/.test(args.importer)
            ? { path: args.path, namespace: 'empty' }
            : undefined,
        )
        builder.onLoad({ filter: /.*/, namespace: 'empty' }, () => ({ contents: 'export {}' }))
      },
    },
  ],
})
