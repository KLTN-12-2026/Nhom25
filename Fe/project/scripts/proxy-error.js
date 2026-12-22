// Development proxy failures are availability errors, not expired user sessions.
module.exports = function proxyError(error, request, response) {
  if (!response || response.destroyed || response.writableEnded) return;
  if (typeof response.writeHead !== 'function') {
    // WebSocket upgrade failures provide a socket, not an HTTP response.
    if (typeof response.destroy === 'function') response.destroy();
    return;
  }
  if (response.headersSent) { response.end(); return; }
  const unavailable = error.code === 'ECONNREFUSED' || error.code === 'ENOTFOUND';
  const timedOut = error.code === 'ETIMEDOUT' || error.code === 'ESOCKETTIMEDOUT';
  const status = unavailable ? 503 : timedOut ? 504 : 502;
  response.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
  response.end(JSON.stringify({ code: unavailable ? 'BACKEND_UNAVAILABLE' : 'BACKEND_PROXY_ERROR',
    message: unavailable
      ? 'Backend chưa sẵn sàng tại cổng 8080. Hãy khởi động MeetingBeApplication, chờ khởi động thành công rồi tải lại dữ liệu.'
      : timedOut ? 'Backend phản hồi quá lâu. Hãy kiểm tra log backend rồi thử lại.'
      : 'Kết nối tới backend bị gián đoạn. Hãy kiểm tra backend rồi thử lại.' }));
};
