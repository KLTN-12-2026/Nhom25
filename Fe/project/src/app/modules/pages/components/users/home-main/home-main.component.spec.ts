import { ComponentTestModule } from 'src/testing/component-test.module';
import { async, ComponentFixture, TestBed } from '@angular/core/testing';

import { HomeMainComponent } from './home-main.component';
import { Subject, of, throwError } from 'rxjs';

describe('HomeMainComponent', () => {
  let component: HomeMainComponent;
  let fixture: ComponentFixture<HomeMainComponent>;

  beforeEach(async(() => {
    TestBed.configureTestingModule({
      imports: [ComponentTestModule],
      declarations: [ HomeMainComponent ]
    })
    .compileComponents();
  }));

  beforeEach(() => {
    fixture = TestBed.createComponent(HomeMainComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });
});

describe('Home meeting submission flows', () => {
  let component: HomeMainComponent;
  let router: any, toast: any, meetings: any, schedules: any;
  beforeEach(() => {
    router = {navigate: jasmine.createSpy('navigate'), navigateByUrl: jasmine.createSpy('navigateByUrl')};
    toast = {error: jasmine.createSpy('error'), success: jasmine.createSpy('success')};
    meetings = {createRoom: jasmine.createSpy('createRoom')};
    schedules = {submit: jasmine.createSpy('submit')};
    component = new HomeMainComponent(meetings, router, toast,
      {getByUserName: () => of({id: 1})} as any,
      {verifyToken: () => true, getToken: () => 'test-token'} as any, schedules);
    component.ngOnInit();
  });
  function fillSchedule() {
    component.scheduleForm.setValue({title: 'Sprint review', email: 'test@example.test',
      createAt: new Date(Date.now() + 86400000).toISOString().slice(0, 19)});
  }
  it('routes a room code and a public invitation to the local admission route', () => {
    component.meetingCode = ' d11ecbcf-730 ';
    component.joinMeeting();
    expect(router.navigate).toHaveBeenCalledWith(['/pages/components/meeting-room', 'd11ecbcf-730']);
    component.meetingCode = 'https://public.example.test/pages/components/meeting-room/abcd1234-567';
    component.joinMeeting();
    expect(router.navigate).toHaveBeenCalledWith(['/pages/components/meeting-room', 'abcd1234-567']);
  });
  it('rejects unrelated URLs and executable protocols', () => {
    ['javascript:alert(1)', 'https://example.test/auth/login', ''].forEach(value => {
      component.meetingCode = value; component.joinMeeting();
    });
    expect(router.navigate).not.toHaveBeenCalled();
  });
  it('rejects a title longer than 50 characters before calling the server', () => {
    component.creatingForm.setValue({title: 'x'.repeat(51)});
    component.createRoom();
    expect(meetings.createRoom).not.toHaveBeenCalled();
    expect(component.creatingForm.get('title').touched).toBe(true);
  });
  it('preserves the title when room creation fails', () => {
    meetings.createRoom.and.returnValue(throwError({status: 503}));
    component.creatingForm.setValue({title: 'My meeting'});
    component.createRoom();
    expect(component.creatingForm.value.title).toBe('My meeting');
    expect(component.creating).toBe(false);
    expect(router.navigate).not.toHaveBeenCalled();
  });
  it('blocks duplicate scheduling and reuses the request ID after a failed response', () => {
    fillSchedule();
    const pending = new Subject<any>();
    schedules.submit.and.returnValue(pending);
    component.submitSchedule(); component.submitSchedule();
    expect(schedules.submit).toHaveBeenCalledTimes(1);
    const first = schedules.submit.calls.mostRecent().args[0];
    pending.error({status: 0});
    expect(component.scheduling).toBe(false);
    expect(component.scheduleForm.value.title).toBe('Sprint review');
    schedules.submit.and.returnValue(of({message: 'OK'}));
    component.submitSchedule();
    expect(schedules.submit.calls.mostRecent().args[0].requestId).toBe(first.requestId);
    expect(component.scheduleForm.value.title).toBe(null);
  });
  it('rejects malformed email and past dates without an API call', () => {
    fillSchedule();
    component.scheduleForm.patchValue({email: 'invalid'}); component.submitSchedule();
    fillSchedule();
    component.scheduleForm.patchValue({createAt: '2020-01-01T10:00'}); component.submitSchedule();
    expect(schedules.submit).not.toHaveBeenCalled();
  });
});
