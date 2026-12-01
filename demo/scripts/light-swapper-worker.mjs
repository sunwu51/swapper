// The released UI hardcodes Monaco's dark theme. Adapt just its entry bundle
// at the playground's mapped port, leaving the downloaded release untouched.
export function lightSwapperWorker(source) {
  function replace(before, after) {
    if (!source.includes(before)) throw new Error("Unkernel service worker changed; review the Swapper theme patch");
    source = source.replace(before, () => after);
  }
  replace("    let htmlBuf = null;", String.raw`    const lightBundle = inst.startsWith("swapper-") && port === 8000 &&
      /^\/assets\/index-[\w-]+\.js(?:\?|$)/.test(path);
    let htmlBuf = null;`);
  replace("if (isHtml(respHeaders)) { htmlBuf = []; return; }",
    'if (isHtml(respHeaders) || (lightBundle && status === 200)) { htmlBuf = []; return; }');
  replace('          const tag =', String.raw`          if (lightBundle && !isHtml(respHeaders)) {
            text = text.replace(/\btheme\s*:\s*(["'])vs-dark\1/g, 'theme:"vs"');
            respHeaders.delete("etag");
            cleanup();
            resolve(new Response(text, { status, statusText, headers: respHeaders }));
            return;
          }
          const tag =`);
  replace("else if (!headed) resolve(errorPage", "else if (!headed || htmlBuf) resolve(errorPage");
  return source;
}
