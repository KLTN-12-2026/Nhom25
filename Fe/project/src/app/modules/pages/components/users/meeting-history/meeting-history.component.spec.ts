import { of, throwError, Subject } from 'rxjs';
import { MeetingHistoryComponent } from './meeting-history.component';

describe('Meeting history data flow', () => {
  let component: MeetingHistoryComponent;
  let participants: any;
  let user: any;
  let records: any;
  let storage: any;
  const page = { content: [{ id: 1, meeting: { id: 10, title: 'Review', code: 'room' } }],
    number: 0, totalPages: 2, totalElements: 6 };
  beforeEach(() => {
    participants = jasmine.createSpyObj('participants', ['getMyHistory']);
    participants.getMyHistory.and.returnValue(of(page));
    user = jasmine.createSpyObj('user', ['getByUserName']);
    records = jasmine.createSpyObj('records', ['addNewRecord']);
    records.addNewRecord.and.returnValue(of({}));
    storage = { upload: jasmine.createSpy('upload').and.returnValue(Promise.resolve()),
      ref: () => ({ getDownloadURL: () => of('https://storage.example.test/record.webm') }) };
    component = new MeetingHistoryComponent({} as any, records, participants,
      jasmine.createSpyObj('toast', ['error', 'success']), user, {} as any, storage, {me: () => of({})} as any);
  });
  it('loads own history without a separate profile request', () => {
    component.ngOnInit();
    expect(participants.getMyHistory).toHaveBeenCalledWith(0, 5, '');
    expect(user.getByUserName).not.toHaveBeenCalled();
    expect(component.lists.length).toBe(1);
    expect(component.totalElements).toBe(6);
    expect(component.historyLoading).toBe(false);
  });
  it('distinguishes an empty database result from an API error', () => {
    participants.getMyHistory.and.returnValue(of({ content: [], number: 0, totalPages: 0, totalElements: 0 }));
    component.loadData(0);
    expect(component.noRecord).toBe(true);
    expect(component.historyError).toBe('');
    expect(component.pageRange).toEqual([]);
  });
  it('explains an expired session instead of silently showing an empty list', () => {
    participants.getMyHistory.and.returnValue(throwError({ status: 401 }));
    component.loadData(0);
    expect(component.noRecord).toBe(false);
    expect(component.historyError).toContain('đăng nhập');
    expect(component.historyLoading).toBe(false);
  });
  it('shows connection errors and can retry', () => {
    participants.getMyHistory.and.returnValue(throwError({ status: 0 }));
    component.loadData(0);
    expect(component.historyError).toBeTruthy();
    participants.getMyHistory.and.returnValue(of(page));
    component.loadData(0);
    expect(component.historyError).toBe('');
    expect(component.lists.length).toBe(1);
  });
  it('sends a trimmed search term and requested page', () => {
    component.searchText = '  room  ';
    component.loadData(1);
    expect(participants.getMyHistory).toHaveBeenCalledWith(1, 5, 'room');
  });
  it('does not overwrite a newer search with a delayed response', () => {
    const old = new Subject<any>();
    participants.getMyHistory.and.returnValue(old);
    component.loadData(0);
    participants.getMyHistory.and.returnValue(of({ ...page, content: [] }));
    component.loadData(0);
    old.next(page);
    expect(component.lists).toEqual([]);
  });
  it('uploads the file before saving its remote URL, rather than a local fake path', async () => {
    component.meetId = 10; component.selectedFile = new File(['audio'], 'test.webm');
    await component.onSubmit();
    expect(storage.upload).toHaveBeenCalled();
    expect(records.addNewRecord).toHaveBeenCalledWith({ meetingId: 10, recordUrl: 'https://storage.example.test/record.webm' });
    expect(component.selectedFile).toBe(null); expect(component.recordSaving).toBe(false);
  });
  it('does not save invalid metadata when upload fails', async () => {
    component.meetId = 10; component.selectedFile = new File(['audio'], 'test.webm');
    storage.upload.and.returnValue(Promise.reject(new Error('denied')));
    await component.onSubmit();
    expect(records.addNewRecord).not.toHaveBeenCalled(); expect(component.recordSaving).toBe(false);
  });
  it('rejects unsupported and empty recordings before upload', () => {
    component.onFileSelected({ target: { files: [new File(['bad'], 'test.exe')], value: 'test.exe' } });
    expect(component.selectedFile).toBe(null); expect(storage.upload).not.toHaveBeenCalled();
    component.onFileSelected({ target: { files: [new File([], 'test.webm')], value: 'test.webm' } });
    expect(component.selectedFile).toBe(null);
  });
});
