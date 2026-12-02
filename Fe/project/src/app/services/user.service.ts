
import { HttpClient, HttpHeaders, HttpParams } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { JwtService } from './jwt.service';
import { Router } from '@angular/router';
import { Observable } from 'rxjs';
import { JwtResponse } from '../models/JwtResponse';
import { LoginForm } from '../models/LoginForm';
import { Contact } from '../models/Contact';
import { UserEditDto } from '../models/DTO/UserEditDto';
import { User } from '../models/User';

@Injectable({
  providedIn: 'root'
})
export class UserService {
  requestPasswordChange(body: { currentPassword: string; newPassword: string; confirmPassword: string }): Observable<any> {
    return this.httpClient.post(this.API_URL + 'change-password/otp', body, { headers: this.jwtService.generateHeader() });
  }
  resendPasswordChange(requestId: string): Observable<any> {
    return this.httpClient.post(this.API_URL + 'change-password/resend', { requestId }, { headers: this.jwtService.generateHeader() });
  }
  confirmPasswordChange(requestId: string, otp: string): Observable<any> {
    return this.httpClient.post(this.API_URL + 'change-password/confirm', { requestId, otp }, { headers: this.jwtService.generateHeader() });
  }
  private API_URL = '/api/user/';


  private httpOptions: any;
  constructor(private httpClient: HttpClient, private jwtService: JwtService, private router: Router) {
    this.httpOptions = {
      headers: new HttpHeaders({
        'Content-Type': 'application/json'
      })
    };
  }

  getMonthlyUserRegistrations(year: number): Observable<any> {
    return this.httpClient.get(this.API_URL + 'monthly-registrations/' + year);
  }

  getUserByName():Observable<any>{
    const userName = this.jwtService.getName();
    return this.httpClient.get(this.API_URL+ 'getByUserName/' + userName);
  }

  register(user: any): Observable<any> {
    return this.httpClient.post<any>(this.API_URL + "register", user, this.httpOptions);
  }

  login(formLogin: LoginForm): Observable<JwtResponse> {
    return this.httpClient.post<JwtResponse>(this.API_URL + "login", formLogin);
  }

  logout() {
    this.jwtService.removeDate();
    this.jwtService.removeName();
    this.jwtService.removeRoles();
    this.jwtService.removeToken();
    this.router.navigateByUrl("/auth/login");
  }

  getByUserName(): Observable<UserEditDto> {
    let name = this.jwtService.getName();
    return this.httpClient.get(this.API_URL + 'getByUserName/' + encodeURIComponent(name),
      { headers: this.jwtService.generateHeader() });
  }

  editUser(id: number, userForm: any): Observable<UserEditDto> {
    return this.httpClient.put<UserEditDto>(this.API_URL + 'updateProfile/' + id, userForm);
  }

  countTotalUsers(year: number): Observable<any> {
    return this.httpClient.get(this.API_URL + 'count?year=' + year);
  }

  forgotPassword(email:string):Observable<string>{
    return this.httpClient.post(this.API_URL + "forgot-password?email=" + encodeURIComponent(email), {},
      {responseType: 'text'}
    );
  }

  verifyOtp(email: string, otp: string): Observable<any> {
    return this.httpClient.post<any>(
      `${this.API_URL}verify-otp`,
      { email, otp }
    );
  }

  resetPassword(email: string, password: string): Observable<any>{
    return this.httpClient.put<any>(
      `${this.API_URL}resetPassword`,
      { email, password, resetToken: sessionStorage.getItem('password-reset-token') }
    );
  }

  searchUserByUserName(username: string) {
    const user = `${this.API_URL}getByUserName/${encodeURIComponent(username)}`;
  return this.httpClient.get<any>(user);
}

  getAllUser(page: number, pageSize: number): Observable<any> {
    const users = `${this.API_URL}getPageUser?page=${page}&size=${pageSize}`;
    return this.httpClient.get<any>(users)
  }

  getUserStatusTrue(page: number, pageSize: number): Observable<any> {
    const users = `${this.API_URL}getUserStatusTrue?page=${page}&size=${pageSize}`;
              console.log("true: " + users)

    return this.httpClient.get<any>(users)
  }

  getUserStatusFalse(page: number, pageSize: number): Observable<any> {
    const users = `${this.API_URL}getUserStatusFalse?page=${page}&size=${pageSize}`;
                  console.log("false: " + users)

    return this.httpClient.get<any>(users)
  }
  updateStatusUser(id: number): Observable<any> {
    console.log(`${this.API_URL}delete?id=`,id)
    return this.httpClient.put(`${this.API_URL}delete?id=${id}`, {})
  }

}
