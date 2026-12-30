// The page has no window for the user. It takes one program from the app and starts it in a worker of the plugin.
self.onmessage = first => {
  const port = first.ports[0];
  const say = data => port.postMessage(JSON.stringify(data));
  port.onmessage = message => {
    const job = JSON.parse(message.data);
    const worker = new Worker('/' + job.plugin + '/worker.js', { type: 'module' });
    worker.onmessage = e => say(e.data);
    worker.onerror = e => { e.preventDefault(); say({ parts: [[1, (e.message || 'The plugin could not start.') + '\n']] }); say({ done: true, failed: true, ms: 0 }); };
    worker.postMessage(job);
  };
};
