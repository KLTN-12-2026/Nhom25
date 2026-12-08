import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import { tap, timeout } from 'rxjs/operators';
import { JwtService } from './jwt.service';
import { MeetingRolesDto, MeetingRoleCommand } from '../models/DTO/MeetingRolesDto';

export interface MeetingNoteEntry {
  id: number;
  content: string;
}
export interface MeetingIceConfig extends RTCConfiguration {
  turnConfigured?: boolean;
  credentialExpiresAt?: string;
}

@Injectable({
  providedIn: 'root'
})
export class MeetingService {
  private apiUrl = '/api';

  private paticipantApiUrl = '/api/participants';

  constructor(private http: HttpClient, private jwt: JwtService) { }

  getIceConfig(): Observable<MeetingIceConfig> {
    return this.http.get<MeetingIceConfig>(`${this.apiUrl}/meeting/ice-config`,
      { headers: this.jwt.generateHeader() }).pipe(timeout(5000));
  }

  getNotes(roomCode: string): Observable<MeetingNoteEntry[]> {
    return this.http.get<MeetingNoteEntry[]>(this.noteUrl(roomCode) + '/entries',
      { headers: this.jwt.generateHeader() });
  }

  saveNote(roomCode: string, id: number | null, content: string): Observable<MeetingNoteEntry> {
    const url = this.noteUrl(roomCode) + '/entries';
    const options = { headers: this.jwt.generateHeader() };
    return id === null
      ? this.http.post<MeetingNoteEntry>(url, { content }, options)
      : this.http.put<MeetingNoteEntry>(`${url}/${id}`, { content }, options);
  }

  downloadMeetingText(roomCode: string, format: 'txt' | 'docx'): Observable<Blob> {
    return this.http.get(this.noteUrl(roomCode) + '/export',
      { headers: this.jwt.generateHeader(), params: { format }, responseType: 'blob' }).pipe(tap(file => {
      const expectedType = format === 'docx'
        ? 'application/vnd.openxmlformats-officedocument.wordprocessingml.document'
        : 'text/plain';
      if (file.type.split(';')[0].trim().toLowerCase() !== expectedType) {
        throw new Error('Backend trả về sai định dạng. Hãy khởi động lại MeetingBeApplication rồi tải lại.');
      }
      const url = URL.createObjectURL(file);
      const link = document.createElement('a');
      link.href = url;
      link.download = 'cuoc-hop-' + roomCode.replace(/[^a-zA-Z0-9_-]/g, '_') + '.' + format;
      document.body.appendChild(link);
      link.click();
      link.remove();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    }));
  }

  private noteUrl(roomCode: string): string {
    return `${this.apiUrl}/meetings/${encodeURIComponent(roomCode)}/note`;
  }

  getRoles(roomCode: string): Observable<MeetingRolesDto> {
    return this.http.get<MeetingRolesDto>(`${this.apiUrl}/meetings/${encodeURIComponent(roomCode)}/roles`,
      { headers: this.jwt.generateHeader() });
  }

  changeRoles(roomCode: string, command: MeetingRoleCommand): Observable<MeetingRolesDto> {
    return this.http.post<MeetingRolesDto>(
      `${this.apiUrl}/meetings/${encodeURIComponent(roomCode)}/actions/${command.action}`,
      { targetUserId: command.targetUserId, version: command.version },
      { headers: this.jwt.generateHeader() });
  }

  leaveMeeting(roomCode: string): Observable<void> {
    return this.http.post<void>(`${this.apiUrl}/meetings/${encodeURIComponent(roomCode)}/leave`, {},
      { headers: this.jwt.generateHeader() });
  }

createRoom(hostId: number, title: string): Observable<any> {
  return this.http.post(`${this.apiUrl}/meetings`, { hostId, title },
    { headers: this.jwt.generateHeader() });
}


  getRoom(roomId: string): Observable<any> {
    return this.http.get(`${this.apiUrl}/${roomId}`);
  }
  

  joinRoom(roomId: string, participantId: string): Observable<any> {
    return this.http.post(`${this.apiUrl}/${roomId}/join`, { userId: participantId }, {
      headers: { 'Content-Type': 'application/json' }
    });
  }
  

  getChatHistory(roomId: string): Observable<any> {
    return this.http.get(this.noteUrl(roomId) + '/chat', { headers: this.jwt.generateHeader() });
  }

  leaveRoom(userName: string, meetingCode: string): Observable<any> {
  const body = new URLSearchParams();
  body.set('userName', userName);
  body.set('meetingCode', meetingCode);

  return this.http.put(`${this.paticipantApiUrl}/leave`, body.toString(), {
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' }
  });
}
}
