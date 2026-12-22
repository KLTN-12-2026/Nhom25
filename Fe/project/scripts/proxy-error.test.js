const assert = require('assert');
const handler = require('./proxy-error');
function run(code) {
  let status, headers, payload;
  handler({ code, message: 'private-upstream-details' }, {}, {
    writeHead(value, fields) { status = value; headers = fields; },
    end(body) { payload = JSON.parse(body); }
  });
  assert.strictEqual(headers['Cache-Control'], 'no-store');
  assert(!JSON.stringify(payload).includes('private-upstream-details'));
  return { status, payload };
}
assert.strictEqual(run('ECONNREFUSED').status, 503);
assert.strictEqual(run('ECONNREFUSED').payload.code, 'BACKEND_UNAVAILABLE');
assert.strictEqual(run('ETIMEDOUT').status, 504);
assert.strictEqual(run('ECONNRESET').status, 502);
let destroyed = false;
handler({ code: 'ECONNREFUSED' }, {}, { destroy() { destroyed = true; } });
assert(destroyed);
handler({ code: 'ECONNREFUSED' }, {}, { destroyed: true });
console.log('Proxy failure cases passed: unavailable, timeout, reset and WebSocket.');

// Exercise the actual middleware version used by Angular, not only response stubs.
async function integration() {
  const http = require('http');
  const proxy = require('http-proxy-middleware');
  const listen = server => new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const close = server => new Promise(resolve => server.close(resolve));
  const upstream = http.createServer();
  await listen(upstream);
  const unavailablePort = upstream.address().port;
  await close(upstream);
  const options = Object.assign({}, require('../proxy.conf')[0], {
    target: 'http://127.0.0.1:' + unavailablePort, logLevel: 'silent'
  });
  const frontend = http.createServer(proxy('/api', options));
  await listen(frontend);
  try {
    const response = await new Promise((resolve, reject) => {
      http.get('http://127.0.0.1:' + frontend.address().port + '/api/rewards/admin/rules', res => {
        let body = '';
        res.on('data', chunk => body += chunk);
        res.on('end', () => resolve({ status: res.statusCode, body }));
      }).on('error', reject);
    });
    assert.strictEqual(response.status, 503);
    assert.strictEqual(JSON.parse(response.body).code, 'BACKEND_UNAVAILABLE');
    console.log('Real proxy integration passed: stopped backend returns JSON 503.');
  } finally { await close(frontend); }
}
integration().catch(error => { console.error(error); process.exitCode = 1; });
