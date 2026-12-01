import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { JwtService } from './jwt.service';
import { timeout } from 'rxjs/operators';

export interface Admission {
  id: number; userId: number; displayName: string; status: string;
  requestedAt: string; expiresAt: string;
  waitingRoomEnabled: boolean; locked: boolean; passcodeRequired: boolean;
}
@Injectable({ providedIn: 'root' })
export class MeetingAdmissionService {
  constructor(private http: HttpClient, private jwt: JwtService) {}
  private url(code: string) { return `/api/meetings/${encodeURIComponent(code)}`; }
  private options() { return { headers: this.jwt.generateHeader() }; }
  status(code: string) { return this.http.get<Admission>(this.url(code) + '/join-requests/me', this.options()).pipe(timeout(10000)); }
  request(code: string, passcode: string) {
    return this.http.post<Admission>(this.url(code) + '/join-requests', { passcode }, this.options());
  }
  cancel(code: string) { return this.http.delete(this.url(code) + '/join-requests/me', this.options()); }
  pending(code: string) { return this.http.get<Admission[]>(this.url(code) + '/join-requests', this.options()).pipe(timeout(10000)); }
  review(code: string, id: number, approve: boolean) {
    return this.http.post<Admission>(`${this.url(code)}/join-requests/${id}/${approve ? 'approve' : 'reject'}`, {}, this.options());
  }
  ticket(code: string) {
    return this.http.post<{ ticket: string }>(this.url(code) + '/connection-ticket', {}, this.options()).pipe(timeout(10000));
  }
  settings(code: string, waitingRoomEnabled: boolean, locked: boolean, passcode?: string) {
    return this.http.patch<Admission>(this.url(code) + '/security', { waitingRoomEnabled, locked, passcode }, this.options());
  }
}
