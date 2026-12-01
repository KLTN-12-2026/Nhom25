import { Injectable } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { Participants } from '../models/Participants';
import { JwtService } from './jwt.service';
@Injectable({
  providedIn: 'root'
})
export class ParticipantsService {
  getMyHistory(page: number, size: number, search: string = '') {
    return this.http.get<any>(this.API_CONTACT + '/me', {
      headers: this.jwt.generateHeader(), params: { page: String(page), size: String(size), search }
    });
  }
  private API_CONTACT = '/api/participants'
  constructor(private http: HttpClient, private jwt: JwtService) { }
  addParticipant(userName: string, meetingCode: string) {
    const body = new URLSearchParams();
    body.set('userName', userName);
    body.set('meetingCode', meetingCode);

    return this.http.post('/api/participants', body.toString(), {
      headers: this.jwt.generateHeader().set('Content-Type', 'application/x-www-form-urlencoded')
    });
  }

  getAllByUserId(userId: any, page: number, pageSize: number): Observable<Participants[]> {
    const list = `${this.API_CONTACT}/getAllByUserId?userId=${userId}&page=${page}&size=${pageSize}`;
    return this.http.get<Participants[]>(list, { headers: this.jwt.generateHeader() })
  }

}
