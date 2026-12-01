import { Injectable } from '@angular/core';
import { JwtService } from './jwt.service';
import { ActivatedRouteSnapshot, Router, RouterStateSnapshot, UrlTree } from '@angular/router';
import { Observable } from 'rxjs';
import { UserRole } from '../models/UserRole';
import { UserService } from './user.service';

@Injectable({
  providedIn: 'root'
})
export class AuthGuardService {

  constructor(private userService: UserService, private jwtService: JwtService, private router: Router) { }

  canActivate(route: ActivatedRouteSnapshot, state: RouterStateSnapshot): Observable<boolean | UrlTree> | Promise<boolean | UrlTree> | boolean | UrlTree {
    if (!this.jwtService.verifyToken()) return this.router.parseUrl('/auth/login');
    let roles: any;
    try { roles = JSON.parse(localStorage.getItem('Role_Key') || '[]'); }
    catch (_) { return this.router.parseUrl('/auth/login'); }
    if (!Array.isArray(roles)) return this.router.parseUrl('/auth/login');
    const names = roles.map(role => typeof role === 'string' ? role : role && role.authority)
      .filter(role => role === 'ADMIN' || role === 'USER');
    if (!names.length) return this.router.parseUrl('/auth/login');
    const requiredRoles: string[] = route.data.roles || [];
    return !requiredRoles.length || requiredRoles.some(role => names.includes(role))
      ? true : this.router.parseUrl('/pages/components/home-main');

  }
}
