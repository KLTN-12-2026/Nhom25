import { Component, OnInit } from '@angular/core';
import { FormControl, FormGroup, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { ToastrService } from 'ngx-toastr';
import { ScheduleDto } from 'src/app/models/DTO/ScheduleDto';
import { JwtService } from 'src/app/services/jwt.service';
import { MeetingService } from 'src/app/services/meeting.service';
import { ScheduleService } from 'src/app/services/schedule.service';
import { UserService } from 'src/app/services/user.service';
import { finalize, switchMap } from 'rxjs/operators';

@Component({
  selector: 'app-home-main',
  templateUrl: './home-main.component.html',
  styleUrls: ['./home-main.component.css']
})
export class HomeMainComponent {
  meetingCode: string = '';
  hostId: any
  creating = false;
  scheduling = false;
  private scheduleRequest: { payload: string, id: string };
  scheduleForm: FormGroup;
  creatingForm: FormGroup
  scheduleDto: ScheduleDto = null;
  constructor(
    private meetingService: MeetingService,
    private router: Router,
    private toastr: ToastrService,
    private userSer: UserService,
    private jwtService: JwtService,
    private scheduleService: ScheduleService
  ) {
    this.scheduleForm = new FormGroup({
      title: new FormControl('',[Validators.required, Validators.maxLength(50)]),
      email: new FormControl('',[Validators.required, Validators.email]),
      createAt: new FormControl('',[Validators.required])
    })
   }

   validation_messages = {
    title:[
      { type: 'required', message: 'Vui lòng nhập tiều đề cuộc họp.' }
    ],
    email: [
      { type: 'required', message: 'Vui lòng nhập email.' }
    ],
    createAt:[
      { type: 'required', message: 'Vui lòng chọn ngày tháng.' }
    ] 
  }

  ngOnInit() {
    this.Load();

    this.creatingForm = new FormGroup({
      title: new FormControl('', [Validators.required, Validators.maxLength(50)]),
    })
  }

  private handleCreateError(error: any) {
    if (error.status === 401) {
      if (!this.jwtService.verifyToken()) {
        this.toastr.error('Phiên đăng nhập không còn hợp lệ. Vui lòng đăng nhập lại.');
        this.userSer.logout();
      } else {
        this.toastr.error('Máy chủ từ chối xác thực khi tạo phòng. Phiên trên trình duyệt chưa hết hạn; hãy đăng nhập lại nếu lỗi tiếp diễn.');
      }
      return;
    }
    this.toastr.error(error.error?.message || error.error?.detail || error.error?.reason ||
      (error.status === 0 ? 'Không kết nối được backend.' : 'Không thể tạo phòng họp. Vui lòng thử lại.'));
  }

  private closeModal(id: string) {
    const modal = (window as any).bootstrap?.Modal;
    const element = document.getElementById(id);
    if (modal && element) modal.getInstance(element)?.hide();
  }

  createRoom() {
  if (this.creating) return;
  if (!this.jwtService.verifyToken()) {
    this.handleCreateError({status: 401});
    return;
  }
  if (this.creatingForm.invalid || !this.creatingForm.get('title')?.value?.trim()) {
    this.creatingForm.markAllAsTouched();
    this.toastr.error('Tiêu đề cuộc họp phải có từ 1 đến 50 ký tự.');
    return;
  }
  const token = this.jwtService.getToken();
  const title = this.creatingForm.get('title').value.trim();
  this.creating = true;
  this.userSer.getByUserName().pipe(
    switchMap(user => {
      this.hostId = user.id;
      return this.meetingService.createRoom(user.id, title);
    }),
    finalize(() => this.creating = false)
  ).subscribe(meeting => {
    this.closeModal('createMeetingModal');
    this.router.navigate([`/pages/components/meeting-room/${meeting.code}`]);
  }, error => {
    // A late response from an older session must not clear a newer login.
    if (this.jwtService.getToken() === token) this.handleCreateError(error);
  });
}


  joinMeeting() {
    try {
      const value = this.meetingCode.trim();
      let code = value;
      if (!/^[a-zA-Z0-9]+(?:-[a-zA-Z0-9]+)*$/.test(value)) {
        const url = new URL(value);
        if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password) throw new Error();
        const match = url.pathname.match(/^\/pages\/components\/meeting-room\/([a-zA-Z0-9]+(?:-[a-zA-Z0-9]+)*)\/?$/);
        if (!match) throw new Error();
        code = match[1];
      }
      if (code.length > 64) throw new Error();
      this.closeModal('joinMeetingModal');
      this.router.navigate(['/pages/components/meeting-room', code]);
    } catch (err) {
      this.toastr.error('Đường link phòng không tồn tại!', 'Error');
    }
  }

  Load() {
    if (this.jwtService.verifyToken()) {
      this.router.navigateByUrl("/pages/components/home-main");
    }
  }

  submitSchedule(){
    if (this.scheduling) return;
    const value = this.scheduleForm.value;
    const date = new Date(value.createAt).getTime();
    if (this.scheduleForm.invalid || !value.title?.trim() || !isFinite(date) || date <= Date.now()) {
      this.scheduleForm.markAllAsTouched();
      this.toastr.error('Nhập tiêu đề tối đa 50 ký tự, email hợp lệ và thời điểm trong tương lai.');
      return;
    }
    const payload = JSON.stringify({title: value.title.trim(), email: value.email.trim(), createAt: value.createAt});
    if (!this.scheduleRequest || this.scheduleRequest.payload !== payload) {
      const bytes = new Uint8Array(16);
      window.crypto.getRandomValues(bytes);
      this.scheduleRequest = {payload, id: Array.from(bytes).map(b => b.toString(16).padStart(2, '0')).join('')};
    }
    this.scheduleDto = {...JSON.parse(payload), requestId: this.scheduleRequest.id};
    this.scheduleDto.userName = localStorage.getItem("Name_key") || '';
    this.scheduling = true;
    this.scheduleService.submit(this.scheduleDto).pipe(finalize(() => this.scheduling = false)).subscribe(
      next => {
        this.toastr.success(next.message);
        this.scheduleForm.reset();
        this.scheduleRequest = null;
        this.closeModal('scheduleMeetingModal');
      }, error => this.toastr.error(error.error?.message || error.error?.detail ||
        'Không thể lên lịch cuộc họp. Dữ liệu đã được giữ lại; vui lòng thử lại.')
    )
  }

}
