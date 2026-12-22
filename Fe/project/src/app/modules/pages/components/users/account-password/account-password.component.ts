import { Component, OnDestroy } from '@angular/core';
import { FormControl, FormGroup, Validators } from '@angular/forms';
import { UserService } from 'src/app/services/user.service';
import { ToastrService } from 'ngx-toastr';
import { Subscription } from 'rxjs';

@Component({
  selector: 'app-account-password',
  templateUrl: './account-password.component.html',
  styleUrls: ['./account-password.component.css']
})
export class AccountPasswordComponent implements OnDestroy {
  form = new FormGroup({
    currentPassword: new FormControl('', [Validators.required, Validators.maxLength(128)]),
    newPassword: new FormControl('', [Validators.required, Validators.minLength(8), Validators.maxLength(64)]),
    confirmPassword: new FormControl('', [Validators.required, Validators.maxLength(64)])
  });
  otp = new FormControl('', [Validators.required, Validators.pattern(/^[0-9]{6}$/)]);
  requestId = '';
  maskedEmail = '';
  error = '';
  notice = '';
  busy = false;
  visible = false;
  resendAt = 0;
  expiresAt = 0;
  now = Date.now();
  private request: Subscription;
  private timer = setInterval(() => this.now = Date.now(), 1000);
  constructor(private users: UserService, private toast: ToastrService) {}
  get remaining(): number { return Math.max(0, Math.ceil((this.resendAt - this.now) / 1000)); }
  get expired(): boolean { return !!this.expiresAt && this.now >= this.expiresAt; }
  get mismatch(): boolean { return this.form.value.newPassword !== this.form.value.confirmPassword; }
  send(): void {
    if (this.busy) return;
    this.form.markAllAsTouched(); this.error = ''; this.notice = '';
    if (this.form.invalid) return;
    if (this.mismatch) { this.error = 'Xác nhận mật khẩu mới không khớp.'; return; }
    if (new TextEncoder().encode(this.form.value.newPassword).length > 72) {
      this.error = 'Mật khẩu mới vượt quá 72 byte UTF-8. Hãy dùng mật khẩu ngắn hơn.'; return;
    }
    this.busy = true;
    this.request = this.users.requestPasswordChange(this.form.value).subscribe(
      result => { this.accept(result); this.form.reset(); }, err => this.failure(err));
  }
  private accept(result: any): void {
    this.busy = false; this.visible = false; this.requestId = result.requestId; this.maskedEmail = result.maskedEmail;
    this.now = Date.now(); this.resendAt = this.now + result.retryAfterSeconds * 1000;
    this.expiresAt = this.now + result.expiresInSeconds * 1000; this.otp.reset();
    this.error = ''; this.notice = 'OTP đã được gửi. Mã có hiệu lực 5 phút, tối đa 5 lần nhập sai.';
  }
  resend(): void {
    this.now = Date.now();
    if (this.busy || this.remaining || this.expired) return;
    this.busy = true; this.error = '';
    this.request = this.users.resendPasswordChange(this.requestId).subscribe(
      value => this.accept(value), err => this.failure(err));
  }
  confirm(): void {
    this.now = Date.now();
    if (this.busy || this.expired) return;
    this.otp.markAsTouched(); if (this.otp.invalid) return;
    this.busy = true; this.error = '';
    this.request = this.users.confirmPasswordChange(this.requestId, this.otp.value).subscribe(() => {
      this.busy = false; this.otp.reset(); this.requestId = '';
      this.toast.success('Đổi mật khẩu thành công');
      this.users.logout();
    }, err => this.failure(err));
  }
  restart(): void {
    if (this.busy) return;
    this.requestId = ''; this.expiresAt = 0; this.otp.reset(); this.form.reset(); this.error = ''; this.notice = '';
  }
  private failure(err: any): void {
    this.busy = false; this.notice = '';
    const detail = err.error?.message;
    const messages = {
      0: 'Không kết nối được API. Hãy kiểm tra backend và đường dẫn public port.',
      400: 'Dữ liệu chưa hợp lệ. Hãy kiểm tra mật khẩu hoặc mã OTP (HTTP 400).',
      401: 'Phiên đăng nhập không hợp lệ. Vui lòng đăng nhập lại (HTTP 401).',
      403: 'Máy chủ từ chối quyền đổi mật khẩu. Hãy đăng nhập lại và kiểm tra backend (HTTP 403).',
      404: 'API đổi mật khẩu chưa khả dụng. Hãy khởi động lại backend bằng source mới và kiểm tra proxy (HTTP 404).',
      429: 'Đã vượt giới hạn yêu cầu. Hãy chờ trước khi thử lại (HTTP 429).',
      500: 'Máy chủ gặp lỗi khi đổi mật khẩu. Cần kiểm tra log backend và cấu trúc database (HTTP 500).',
      502: 'Proxy không nhận được phản hồi hợp lệ từ backend (HTTP 502).',
      503: 'Dịch vụ tạm thời không khả dụng. Hãy kiểm tra backend và cấu hình gửi email (HTTP 503).',
      504: 'Yêu cầu hết thời gian chờ. Hãy kiểm tra backend và kết nối dịch vụ (HTTP 504).'
    };
    this.error = typeof detail === 'string' && detail.trim() ? detail
      : messages[err.status] || `Không xử lý được yêu cầu${err.status ? ' (HTTP ' + err.status + ')' : ''}. Vui lòng thử lại.`;
  }
  ngOnDestroy(): void { clearInterval(this.timer); this.request?.unsubscribe(); this.form.reset(); this.otp.reset(); }
}
