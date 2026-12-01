// Full suite on explicit IPv4 loopback with modern Chrome headless.
module.exports = function(config) {
  require('./karma.conf.js')(config);
  config.set({ browsers: ['ChromeHeadlessModern'], port: 9878, hostname: '127.0.0.1',
    listenAddress: '127.0.0.1', singleRun: true, autoWatch: false, concurrency: 1,
    customLaunchers: { ChromeHeadlessModern: { base: 'ChromeHeadless', flags: ['--headless=new'] } },
    reporters: ['dots'], browserNoActivityTimeout: 60000, captureTimeout: 60000 });
};
