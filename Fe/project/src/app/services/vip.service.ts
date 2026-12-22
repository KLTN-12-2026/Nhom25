import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
@Injectable({providedIn: 'root'})
export class VipService {
  constructor(private http: HttpClient) {}
  plan() { return this.http.get<any>('/api/vip/plan'); }
  me() { return this.http.get<any>('/api/vip/me'); }
  checkout(code: string) { return this.http.post<any>('/api/payment/checkout', {planCode: code}); }
  status(reference: string) { return this.http.get<any>('/api/payment/status', {params: {reference}}); }
}
