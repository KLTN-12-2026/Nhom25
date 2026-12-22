import { of, throwError } from 'rxjs';
import { AccountPasswordComponent } from './account-password.component';

describe('AccountPasswordComponent', () => {
  let component: AccountPasswordComponent;
  let users: any;
  let toast: any;
  beforeEach(() => {
    users = jasmine.createSpyObj('users', ['requestPasswordChange', 'resendPasswordChange', 'confirmPasswordChange', 'logout']);
    toast = jasmine.createSpyObj('toast', ['success']);
    users.requestPasswordChange.and.returnValue(of({ requestId: 'request', maskedEmail: 'a***@example.test', retryAfterSeconds: 60, expiresInSeconds: 300 }));
    users.resendPasswordChange.and.returnValue(of({ requestId: 'resend', maskedEmail: 'a***@example.test', retryAfterSeconds: 60, expiresInSeconds: 300 }));
    users.confirmPasswordChange.and.returnValue(of({ message: 'Đổi mật khẩu thành công' }));
    component = new AccountPasswordComponent(users, toast);
    component.form.setValue({ currentPassword: 'Current123!', newPassword: 'New12345!', confirmPassword: 'New12345!' });
  });
  afterEach(() => component.ngOnDestroy());
  it('does not send mismatched passwords or an oversized UTF-8 password', () => {
    component.form.patchValue({ confirmPassword: 'different' }); component.send();
    expect(users.requestPasswordChange).not.toHaveBeenCalled();
    component.form.patchValue({ newPassword: 'ế'.repeat(25), confirmPassword: 'ế'.repeat(25) }); component.send();
    expect(users.requestPasswordChange).not.toHaveBeenCalled();
  });
  it('clears password inputs after sending OTP and enforces resend cooldown', () => {
    component.send(); expect(component.requestId).toBe('request');
    expect(component.form.value.newPassword).toBeNull(); component.resend();
    expect(users.resendPasswordChange).not.toHaveBeenCalled();
    component.resendAt = Date.now() - 1; component.resend();
    expect(users.resendPasswordChange).toHaveBeenCalledWith('request');
    expect(component.requestId).toBe('resend');
  });
  it('requires a six-digit OTP and logs out only after success', () => {
    component.send(); component.otp.setValue('123'); component.confirm();
    expect(users.confirmPasswordChange).not.toHaveBeenCalled();
    users.confirmPasswordChange.and.returnValue(throwError({ error: { message: 'OTP không đúng' } }));
    component.otp.setValue('123456'); component.confirm(); expect(users.logout).not.toHaveBeenCalled();
    expect(component.error).toBe('OTP không đúng');
    users.confirmPasswordChange.and.returnValue(of({})); component.confirm();
    expect(toast.success).toHaveBeenCalledWith('Đổi mật khẩu thành công'); expect(users.logout).toHaveBeenCalled();
  });
  it('prevents submission after the OTP deadline', () => {
    component.send(); component.otp.setValue('123456'); component.expiresAt = Date.now() - 1;
    component.confirm(); expect(users.confirmPasswordChange).not.toHaveBeenCalled();
  });
  it('uses the current clock for resend even before the next display timer tick', () => {
    const clock = spyOn(Date, 'now').and.returnValue(1000000);
    component.send();
    clock.and.returnValue(component.resendAt + 1);
    component.resend();
    expect(users.resendPasswordChange).toHaveBeenCalledWith('request');
  });
  it('rejects an expired OTP even when the displayed clock is stale', () => {
    const clock = spyOn(Date, 'now').and.returnValue(1000000);
    component.send(); component.otp.setValue('123456');
    clock.and.returnValue(component.expiresAt + 1);
    component.confirm();
    expect(users.confirmPasswordChange).not.toHaveBeenCalled();
  });
});
