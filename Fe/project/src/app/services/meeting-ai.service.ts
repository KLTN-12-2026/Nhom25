import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { JwtService } from './jwt.service';
import { throwError } from 'rxjs';
import { catchError, timeout } from 'rxjs/operators';
export interface MeetingAiSource {
  id: string; noteId: number; meetingId: number; roomCode: string; meetingTitle: string;
  meetingStartedAt: string; updatedAt: string; excerpt: string;
}
export interface MeetingAiReply {
  answer: string; sources?: MeetingAiSource[]; scope?: string; coverage?: string; generated?: boolean;
}
export interface AiChatMessage {
  role: 'user' | 'assistant'; text: string; status?: 'pending' | 'failed' | 'sent';
  sources?: MeetingAiSource[]; scope?: string; coverage?: string;
}

@Injectable({ providedIn: 'root' })
export class MeetingAiService {
  constructor(private http: HttpClient, private jwt: JwtService) {}

  ask(roomCode: string, question: string, previousQuestion?: string) {
    return this.http.post<MeetingAiReply>(
      `/api/meeting/rooms/${encodeURIComponent(roomCode)}/ai-chat`,
      { question, ...(previousQuestion ? { previousQuestion } : {}) }, { headers: this.jwt.generateHeader() }).pipe(
        timeout(40000),
        catchError(err => throwError(err.name === 'TimeoutError'
          ? { status: 504, error: { message: 'AI phản hồi quá lâu. Vui lòng thử lại sau.' } }
          : err)));
  }
}
