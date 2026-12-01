import { fakeAsync, flushMicrotasks, TestBed } from '@angular/core/testing';
import { HttpClient, HttpHeaders } from '@angular/common/http';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { of, Subject, throwError } from 'rxjs';
import { LoginComponent } from '../modules/auth/login/login.component';
import { HomeMainComponent } from '../modules/pages/components/users/home-main/home-main.component';
import { JwtService } from './jwt.service';
import { UserService } from './user.service';

describe('Login and meeting creation session flow', () => {
  let jwt: JwtService;
  let router: any;
  let toast: any;
  let user: any;
  let meeting: any;
  let login: LoginComponent;
  const response = () => ({ token: 'header.' + btoa(JSON.stringify({ exp: Math.floor(Date.now() / 1000) + 3600 })) + '.signature',
    name: 'member', roles: [{ authority: 'USER' }], createdTime: '' });
  beforeEach(() => {
    router = jasmine.createSpyObj('router', ['navigateByUrl', 'navigate']);
    router.navigateByUrl.and.returnValue(Promise.resolve(true));
    router.navigate.and.returnValue(Promise.resolve(true));
    toast = jasmine.createSpyObj('toast', ['success', 'error']);
    user = jasmine.createSpyObj('user', ['login', 'getByUserName', 'logout']);
    meeting = jasmine.createSpyObj('meeting', ['createRoom']);
    jwt = new JwtService(router);
    login = new LoginComponent(toast, user, jwt, router, {} as any, { run: fn => fn() } as any);
  });
  afterEach(() => { jwt.removeToken(); jwt.removeName(); jwt.removeRoles(); jwt.removeDate(); });

  it('stores a usable session before routing, then announces success', fakeAsync(() => {
    user.login.and.returnValue(of(response()));
    login.loginSubmit();
    expect(jwt.verifyToken()).toBe(true);
    expect(jwt.getName()).toBe('member');
    expect(router.navigateByUrl).toHaveBeenCalledWith('/pages/components/home-main');
    expect(toast.success).not.toHaveBeenCalled();
    flushMicrotasks();
    expect(toast.success).toHaveBeenCalledWith('Đăng nhập thành công');
    expect(login.isLoading).toBe(false);
  }));
  it('does not announce success if navigation is rejected', fakeAsync(() => {
    router.navigateByUrl.and.returnValue(Promise.resolve(false));
    user.login.and.returnValue(of(response()));
    login.loginSubmit(); flushMicrotasks();
    expect(toast.success).not.toHaveBeenCalled();
    expect(login.isLoading).toBe(false);
  }));
  it('rejects malformed login responses and releases the loading state', fakeAsync(() => {
    user.login.and.returnValue(of({ token: null }));
    login.loginSubmit(); flushMicrotasks();
    expect(toast.error).toHaveBeenCalled();
    expect(router.navigateByUrl).not.toHaveBeenCalled();
    expect(login.isLoading).toBe(false);
  }));
  const home = () => {
    const component = new HomeMainComponent(meeting, router, toast, user, jwt, {} as any);
    component.ngOnInit();
    component.creatingForm.patchValue({ title: '  New meeting  ' });
    return component;
  };
  const signIn = () => { const res = response(); jwt.setToken(res.token); jwt.setName(res.name); jwt.setRoles(res.roles as any); };
  it('creates a meeting and enters it without clearing the login', () => {
    signIn(); user.getByUserName.and.returnValue(of({ id: 7 }));
    meeting.createRoom.and.returnValue(of({ code: 'room' }));
    const component = home(); component.createRoom();
    expect(meeting.createRoom).toHaveBeenCalledWith(7, 'New meeting');
    expect(router.navigate).toHaveBeenCalledWith(['/pages/components/meeting-room/room']);
    expect(jwt.verifyToken()).toBe(true);
    expect(user.logout).not.toHaveBeenCalled();
    expect(component.creating).toBe(false);
  });
  it('keeps a locally valid session on an API 401 and prevents duplicate submissions', () => {
    signIn(); const profile = new Subject<any>(); user.getByUserName.and.returnValue(profile);
    const component = home(); component.createRoom(); component.createRoom();
    expect(user.getByUserName).toHaveBeenCalledTimes(1);
    profile.error({ status: 401 });
    expect(jwt.verifyToken()).toBe(true);
    expect(user.logout).not.toHaveBeenCalled();
    expect(toast.error).toHaveBeenCalled();
    expect(component.creating).toBe(false);
  });
  it('redirects an actually expired session before making any create request', () => {
    jwt.setToken('header.' + btoa(JSON.stringify({ exp: 1 })) + '.signature');
    const component = home(); component.createRoom();
    expect(user.logout).toHaveBeenCalled();
    expect(user.getByUserName).not.toHaveBeenCalled();
    expect(meeting.createRoom).not.toHaveBeenCalled();
  });
});

describe('Creator profile authentication without relying on interceptors', () => {
  it('sends the current JWT directly on the profile request', () => {
    TestBed.configureTestingModule({ imports: [HttpClientTestingModule] });
    const http = TestBed.inject(HttpClient);
    const requests = TestBed.inject(HttpTestingController);
    const service = new UserService(http, { getName: () => 'member+one',
      generateHeader: () => new HttpHeaders({ Authorization: 'Bearer synthetic-token' }) } as any, {} as any);
    service.getByUserName().subscribe();
    const request = requests.expectOne('/api/user/getByUserName/member%2Bone');
    expect(request.request.headers.get('Authorization')).toBe('Bearer synthetic-token');
    request.flush({ id: 7 }); requests.verify();
  });
});
