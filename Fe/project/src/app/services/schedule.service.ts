import { HttpClient, HttpHeaders } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Router } from '@angular/router';
import { Observable } from 'rxjs';

@Injectable({
  providedIn: 'root'
})
export class ScheduleService {
  private API_URL = '/api/schedule/';
  private httpOptions: any;
    constructor(private httpClient: HttpClient, private router: Router) {
      this.httpOptions = {
        headers: new HttpHeaders({
          'Content-Type': 'application/json'
        })
      };
    }

  submit(schedule: any): Observable<any> {
      return this.httpClient.post<any>(this.API_URL + "submit", schedule, this.httpOptions);
  }
}
