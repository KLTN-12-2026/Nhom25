import { HttpClient, HttpParams } from '@angular/common/http';
import { Component, OnInit } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { PaymentService } from 'src/app/services/payment.service';
import { VipService } from 'src/app/services/vip.service';
import { forkJoin } from 'rxjs';

@Component({
  selector: 'app-payment',
  templateUrl: './payment.component.html',
  styleUrls: ['./payment.component.css']
})
export class PaymentComponent implements OnInit {
  success: boolean | null = null;
  url: any = null;
  plan: any;
  account: any;
  loading = false;
  busy = false;
  error = '';


  constructor(
    private paymentService: PaymentService,
    private route: ActivatedRoute,
    private http: HttpClient,
    private router: Router,
    private vip: VipService
  ) { }

  ngOnInit(): void {
    this.load();
  }
  load() {
    this.loading = true; this.error = '';
    forkJoin([this.vip.plan(), this.vip.me()]).subscribe(([plan, account]) => {
      this.plan = plan; this.account = account; this.loading = false;
    }, err => { this.loading = false; this.error = err.error?.message || 'Không tải được gói VIP. Vui lòng thử lại.'; });
  }

  payment() {
    if (this.busy || !this.plan || this.account?.legacyPermanent) return;
    this.busy = true; this.error = '';
    this.vip.checkout(this.plan.code).subscribe(next => {
      window.location.href = next.redirectUrl;
    }, err => { this.busy = false; this.error = err.error?.message || 'Không tạo được đơn thanh toán. Vui lòng thử lại.'; });
  }
}
