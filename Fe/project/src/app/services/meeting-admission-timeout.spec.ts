import { fakeAsync, TestBed, tick } from '@angular/core/testing';
import { HttpHeaders } from '@angular/common/http';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { MeetingAdmissionService } from './meeting-admission.service';
import { JwtService } from './jwt.service';

describe('Room admission transport', () => {
  it('bounds a stalled status request so later polls can recover', fakeAsync(() => {
    TestBed.configureTestingModule({ imports: [HttpClientTestingModule], providers: [
      { provide: JwtService, useValue: { generateHeader: () => new HttpHeaders({ Authorization: 'Bearer test' }) } }
    ] });
    const service = TestBed.inject(MeetingAdmissionService);
    const http = TestBed.inject(HttpTestingController);
    let error: any;
    service.status('room').subscribe(() => fail('unexpected response'), err => error = err);
    const request = http.expectOne('/api/meetings/room/join-requests/me');
    expect(request.request.headers.get('Authorization')).toBe('Bearer test');
    tick(10001);
    expect(error.name).toBe('TimeoutError');
    expect(request.cancelled).toBe(true);
    http.verify();
  }));
});
