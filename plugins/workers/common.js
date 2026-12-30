// The same for every language. Output goes to the app as it comes, at most a million characters.
function serve(run) {
  self.onmessage = async e => {
    const LIMIT = 1000000;
    let sent = 0, parts = [], held = 0, count = 0, last = 0, cut = false;
    const flush = () => { if (parts.length) { postMessage({ parts }); parts = []; held = 0; last = performance.now(); } };
    const put = (kind, value) => {
      let text = String(value ?? '');
      if (!text || cut) return;
      if (sent + text.length > LIMIT) { text = text.slice(0, LIMIT - sent); cut = true; }
      sent += text.length; held += text.length; parts.push([kind, text]);
      if (cut || ++count < 200 || held > 8192 || performance.now() - last > 50) flush();
      if (cut) postMessage({ cut: true });
    };
    let start = performance.now(), failed = false;
    try {
      failed = await run(e.data, s => put(0, s), s => put(1, s), () => { postMessage({ ready: true }); start = performance.now(); }) === true;
    } catch (x) {
      failed = true;
      put(1, String(x?.message || x) + '\n');
    }
    flush();
    postMessage({ done: true, failed, ms: Math.round(performance.now() - start) });
  };
}
const here = name => new URL(name, import.meta.url).href;
