import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { JwtService } from './jwt.service';
import { throwError } from 'rxjs';
import { catchError, timeout } from 'rxjs/operators';

@Injectable({ providedIn: 'root' })
export class MeetingAiService {
  constructor(private http: HttpClient, private jwt: JwtService) {}

  ask(roomCode: string, question: string) {
    return this.http.post<{ answer: string }>(
      `/api/meeting/rooms/${encodeURIComponent(roomCode)}/ai-chat`,
      { question }, { headers: this.jwt.generateHeader() }).pipe(
        timeout(40000),
        catchError(err => throwError(err.name === 'TimeoutError'
          ? { status: 504, error: { message: 'AI phản hồi quá lâu. Vui lòng thử lại sau.' } }
          : err)));
  }
}
