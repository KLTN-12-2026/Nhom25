// The public browser calls only its own origin. Angular forwards requests locally.
// Keep Spring's existing localhost origin checks; do not expose port 8080 separately.
module.exports = [
  {
    context: ['/api', '/signaling', '/ws'],
    target: 'http://127.0.0.1:8080',
    changeOrigin: true,
    ws: true,
    headers: { origin: 'http://localhost:4200' },
    logLevel: 'warn',
    onError: require('./scripts/proxy-error')
  }
];
