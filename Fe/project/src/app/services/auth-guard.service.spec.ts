import { AuthGuardService } from './auth-guard.service';
import { DefaultUrlSerializer, UrlTree } from '@angular/router';
describe('Route authorization', () => {
  let guard: AuthGuardService;
  let valid: boolean;
  beforeEach(() => {
    valid = true;
    guard = new AuthGuardService({} as any, { verifyToken: () => valid } as any,
      { parseUrl: (url: string) => new DefaultUrlSerializer().parse(url) } as any);
  });
  afterEach(() => localStorage.removeItem('Role_Key'));
  const route = (roles: string[]) => ({ data: { roles } } as any);
  it('redirects expired sessions to login', () => {
    valid = false;
    expect((guard.canActivate(route(['USER']), {} as any) as UrlTree).toString()).toBe('/auth/login');
  });
  it('handles malformed role storage without throwing', () => {
    localStorage.setItem('Role_Key', 'not-json');
    expect((guard.canActivate(route(['USER']), {} as any) as UrlTree).toString()).toBe('/auth/login');
  });
  it('does not treat an unknown authority as USER', () => {
    localStorage.setItem('Role_Key', JSON.stringify([{ authority: 'UNKNOWN' }]));
    expect((guard.canActivate(route(['USER']), {} as any) as UrlTree).toString()).toBe('/auth/login');
  });
  it('blocks a regular user from administrative routes', () => {
    localStorage.setItem('Role_Key', JSON.stringify([{ authority: 'USER' }]));
    expect((guard.canActivate(route(['ADMIN']), {} as any) as UrlTree).toString()).toBe('/pages/components/home-main');
  });
  it('allows matching ADMIN and USER routes', () => {
    localStorage.setItem('Role_Key', JSON.stringify([{ authority: 'ADMIN' }]));
    expect(guard.canActivate(route(['ADMIN']), {} as any)).toBe(true);
    localStorage.setItem('Role_Key', JSON.stringify([{ authority: 'USER' }]));
    expect(guard.canActivate(route(['USER']), {} as any)).toBe(true);
  });
});
