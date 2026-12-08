import { fakeAsync, TestBed, tick } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { HttpHeaders } from '@angular/common/http';
import { MeetingAiService } from './meeting-ai.service';
import { JwtService } from './jwt.service';

describe('MeetingAiService request deadline', () => {
  let service: MeetingAiService;
  let http: HttpTestingController;
  beforeEach(() => {
    TestBed.configureTestingModule({ imports: [HttpClientTestingModule], providers: [
      { provide: JwtService, useValue: { generateHeader: () => new HttpHeaders({ Authorization: 'Bearer test' }) } }
    ] });
    service = TestBed.inject(MeetingAiService);
    http = TestBed.inject(HttpTestingController);
  });
  afterEach(() => http.verify());
  it('sends the previous question so a note-related follow-up can be resolved', () => {
    service.ask('room', 'Câu hỏi tôi hỏi có trong ghi chú', 'Ngày chốt tài liệu?').subscribe();
    const request = http.expectOne('/api/meeting/rooms/room/ai-chat');
    expect(request.request.body).toEqual({ question: 'Câu hỏi tôi hỏi có trong ghi chú', previousQuestion: 'Ngày chốt tài liệu?' });
    request.flush({ answer: 'Theo ghi chú của bạn…' });
  });
  it('cancels a stalled request and returns a clear timeout without retry', fakeAsync(() => {
    let failure: any;
    service.ask('room', 'hello').subscribe(() => fail('unexpected success'), err => failure = err);
    const request = http.expectOne('/api/meeting/rooms/room/ai-chat');
    expect(request.request.headers.get('Authorization')).toBe('Bearer test');
    tick(40001);
    expect(request.cancelled).toBe(true);
    expect(failure.status).toBe(504);
    http.expectNone('/api/meeting/rooms/room/ai-chat');
  }));
  it('preserves provider errors for the room to display', () => {
    let failure: any;
    service.ask('room', 'hello').subscribe(() => fail('unexpected success'), err => failure = err);
    http.expectOne('/api/meeting/rooms/room/ai-chat').flush({ message: 'Gemini đang quá tải' },
      { status: 503, statusText: 'Unavailable' });
    expect(failure.error.message).toBe('Gemini đang quá tải');
  });
});
