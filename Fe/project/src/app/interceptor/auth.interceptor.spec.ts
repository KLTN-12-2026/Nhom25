import { TestBed } from '@angular/core/testing';
import { HttpClient, HTTP_INTERCEPTORS, HttpHeaders } from '@angular/common/http';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { AuthInterceptor } from './auth.interceptor';
import { JwtService } from '../services/jwt.service';

describe('API authentication interceptor', () => {
  let http: HttpClient;
  let requests: HttpTestingController;
  let token: string;
  beforeEach(() => {
    token = 'test-token';
    TestBed.configureTestingModule({ imports: [HttpClientTestingModule], providers: [
      { provide: JwtService, useValue: { getToken: () => token } },
      { provide: HTTP_INTERCEPTORS, useClass: AuthInterceptor, multi: true }
    ] });
    http = TestBed.inject(HttpClient); requests = TestBed.inject(HttpTestingController);
  });
  afterEach(() => requests.verify());
  it('attaches the login token to history and other own API calls', () => {
    http.get('/api/participants/me').subscribe();
    const req = requests.expectOne('/api/participants/me');
    expect(req.request.headers.get('Authorization')).toBe('Bearer test-token'); req.flush({});
  });
  it('does not leak tokens to external storage or another origin', () => {
    http.get('https://storage.example.test/file').subscribe();
    const req = requests.expectOne('https://storage.example.test/file');
    expect(req.request.headers.has('Authorization')).toBe(false); req.flush({});
  });
  it('does not send Bearer null when signed out', () => {
    token = null; http.post('/api/user/login', {}).subscribe();
    const req = requests.expectOne('/api/user/login');
    expect(req.request.headers.has('Authorization')).toBe(false); req.flush({});
  });
  it('preserves an explicit authorization header', () => {
    http.get('/api/meetings/room/roles', { headers: new HttpHeaders({ Authorization: 'Bearer explicit' }) }).subscribe();
    const req = requests.expectOne('/api/meetings/room/roles');
    expect(req.request.headers.get('Authorization')).toBe('Bearer explicit'); req.flush({});
  });
});
