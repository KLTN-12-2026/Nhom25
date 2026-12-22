import { Component, OnInit, OnDestroy } from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import { VipService } from 'src/app/services/vip.service';
import { Subject, timer } from 'rxjs';
import { exhaustMap, take, takeWhile, takeUntil, finalize, timeout } from 'rxjs/operators';

@Component({
  selector: 'app-result-pay',
  templateUrl: './result-pay.component.html',
  styleUrls: ['./result-pay.component.css']
})
export class ResultPayComponent implements OnInit, OnDestroy {
  result: boolean = null;
  loading = false;
  message = '';
  private destroyed = new Subject<void>();
  constructor(
      private route: ActivatedRoute,
      private vip: VipService) { }

  ngOnInit(): void {
    this.check();
  }
  check(): void {
    if (this.loading) return;
    const params = this.route.snapshot.queryParams;
    if (!params.vnp_TxnRef) { this.message = 'Thiếu mã đơn thanh toán. Vui lòng mở trang VIP để tạo giao dịch.'; return; }
    this.result = null;
    this.loading = true; this.message = 'Đang xác minh kết quả thanh toán…';
    timer(0, 2000).pipe(
        take(31), exhaustMap(() => this.vip.status(params.vnp_TxnRef).pipe(timeout(10000))),
        takeWhile(value => value.state === 'PENDING', true),
        takeUntil(this.destroyed), finalize(() => this.loading = false))
      .subscribe(value => {
        this.result = value.state === 'PENDING' ? null : value.state === 'SUCCESS';
        if (this.result) {
          // Notify other tabs to re-fetch their own server-authorized entitlements.
          try { localStorage.setItem('dtu.vip.updated', String(Date.now())); }
          catch { /* The meeting also refreshes when it regains focus. */ }
        }
        this.message = value.state === 'SUCCESS' ? 'Quyền VIP đã được cập nhật. Mua thêm được cộng tiếp ngày.'
          : value.state === 'CANCELLED' ? 'Bạn đã hủy thanh toán; quyền VIP hiện có được giữ nguyên.'
          : value.state === 'EXPIRED' ? 'Đơn đã hết hạn. Vui lòng tạo giao dịch mới.'
          : value.state === 'PENDING' ? 'Đang chờ xác nhận từ VNPay. Bạn có thể kiểm tra lại sau.'
          : 'Giao dịch không thành công; quyền VIP hiện có được giữ nguyên.';
      }, err => { this.message = err.status === 401 ? 'Vui lòng đăng nhập lại để xem kết quả đơn.' : 'Chưa xác minh được kết quả. Vui lòng kiểm tra lại.'; });
  }
  ngOnDestroy() { this.destroyed.next(); this.destroyed.complete(); }
}
