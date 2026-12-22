import { Component, OnInit } from '@angular/core';
import { MeetingService } from 'src/app/services/meeting.service';
import { ParticipantsService } from 'src/app/services/participants.service';
import { UserService } from '../../../../../services/user.service';
import { FormControl, FormGroup } from '@angular/forms';
import { MeetingRecordService } from 'src/app/services/meeting-record.service';
import { ToastrService } from 'ngx-toastr';
import * as RecordRTC from 'recordrtc';
import { Meeting } from '../../../../../models/Meeting';
import { AngularFireStorage } from '@angular/fire/storage';
import { MeetingSummariesService, MeetingAISummary } from 'src/app/services/meeting-summaries.service';
import { VipService } from 'src/app/services/vip.service';

@Component({
  selector: 'app-meeting-history',
  templateUrl: './meeting-history.component.html',
  styleUrls: ['./meeting-history.component.css']
})
export class MeetingHistoryComponent implements OnInit {
  currentPage = 0;
  totalPages = 0; totalElements = 0;
  pageSize = 5;
  noRecord = false;
  historyLoading = false;
  historyError = '';
  searchText = '';
  private historyRequest = 0;
  userId: any
  lists: any[] = [];
  pageRange: number[] = [];
  date: string;
  name: string;
  firstTimeSearch = false;
  pages: boolean = false;
  form: FormGroup;
  formRecord: FormGroup;
  recordUpdate: any;
  selectedFile: File | null = null;
  meetId: any;
  aiResult: MeetingAISummary | null = null;
  aiLoading = false;
  aiReading = false;
  recordSaving = false;
  aiError = '';
  vipAccount: any;
  exportingSummary = false;
  exportSummary(format: 'txt' | 'docx') {
    if (!this.aiResult || this.exportingSummary || !this.vipAccount?.canExportSummary) return;
    this.exportingSummary = true;
    this.summaries.exportSummary(this.meetId, format).subscribe(blob => {
      const url = URL.createObjectURL(blob); const a = document.createElement('a');
      a.href = url; a.download = `DTU-Meet-summary-${this.meetId}.${format}`; a.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000); this.exportingSummary = false;
    }, err => {
      this.exportingSummary = false;
      this.toast.error(err.status === 403 ? 'VIP đã hết hạn hoặc chưa có quyền xuất. Vui lòng kiểm tra gói VIP.' : 'Không xuất được tóm tắt. Vui lòng thử lại.');
    });
  }
  meetFile: any=null;
  private recorder: RecordRTC | null = null;



  downloadingMeetingText = false;
  showDownloadFormats = false;

  downloadMeetingText(format: 'txt' | 'docx'): void {
    const roomCode = this.recordUpdate?.meeting?.code;
    if (!roomCode || this.downloadingMeetingText) {
      return;
    }
    this.showDownloadFormats = false;
    this.downloadingMeetingText = true;
    this.meetingService.downloadMeetingText(roomCode, format).subscribe(() => {
      this.downloadingMeetingText = false;
    }, error => {
      this.downloadingMeetingText = false;
      this.toast.error(error instanceof Error ? error.message : 'Không tải được tệp ghi chú và chat.');
    });
  }

  constructor(
    private meetingService: MeetingService,
    private recordSer: MeetingRecordService,
    private service: ParticipantsService,
    private toast: ToastrService,
    private userService: UserService,
    private summaries: MeetingSummariesService,
    private storage: AngularFireStorage,
    private vip: VipService,
  ) {
    this.form = new FormGroup({
      joinAt: new FormControl(''),
      leftAt: new FormControl(''),
      meeting: new FormControl(''),
    })

    this.formRecord = new FormGroup({
      recordUrl: new FormControl(''),
      meetingId: new FormControl(''),
    })


  }

  ngOnInit(): void {
    this.loadData(0);
  }

  getIdBlog(item) {
    this.vip.me().subscribe(value => this.vipAccount = value, () => this.vipAccount = null);
    this.showDownloadFormats = false;
    this.selectedFile = null;
    this.aiResult = null;
    this.aiError = '';
    this.recordUpdate = item
    this.meetId = item.meeting.id;
    const summaryMeetingId = this.meetId;
    this.aiReading = true;
    this.summaries.getSummary(summaryMeetingId).subscribe(result => {
      if (this.meetId === summaryMeetingId) {
        this.aiResult = result;
        this.aiReading = false;
      }
    }, err => {
      if (this.meetId === summaryMeetingId) {
        this.aiReading = false;
        this.aiError = err.error?.message || 'Không tải được bản tóm tắt đã lưu.';
      }
    });
    this.meetFile = null;
    this.form.patchValue({
      joinAt: this.recordUpdate.joinAt,
      leftAt: this.recordUpdate.leftAt,
      meeting: this.recordUpdate.meeting,
    })
    this.formRecord.patchValue({
      meetingId: this.recordUpdate.meeting.id,
    })
    this.recordSer.findByMeetingId(this.meetId).subscribe((data: any) => {
      if (this.meetId === summaryMeetingId && !this.selectedFile && data?.recordUrl != null) {
        this.meetFile = data.recordUrl;
      }
    }, () => {
      if (this.meetId === summaryMeetingId && !this.selectedFile) this.meetFile = null;
    })
  }


  onFileSelected(event: any): void {
    const file: File = event.target.files[0];
    if (file && (!/\.(mp3|wav|webm|ogg|flac|m4a|mp4)$/i.test(file.name)
        || file.size === 0 || file.size > 14 * 1024 * 1024)) {
      this.toast.error('Chọn bản ghi MP3/WAV/WEBM/OGG/FLAC/M4A/MP4 có dữ liệu, tối đa 14 MB.');
      this.selectedFile = null;
      event.target.value = ''; return;
    }
    if (file) {
      this.selectedFile = file;
      this.meetFile = file.name;
    }
  }

  async onSubmit(): Promise<void> {
    if (!this.selectedFile || this.recordSaving) return;
    this.recordSaving = true;
    const meetingId = this.meetId;
    const path = `meeting-recordings/${meetingId}/${Date.now()}-${encodeURIComponent(this.selectedFile.name)}`;
    try {
      await this.storage.upload(path, this.selectedFile);
      const recordUrl = await this.storage.ref(path).getDownloadURL().toPromise();
      await this.recordSer.addNewRecord({ meetingId, recordUrl }).toPromise();
      if (this.meetId === meetingId) { this.meetFile = recordUrl; this.selectedFile = null; }
      this.toast.success('Đã lưu bản ghi thành công.');
    } catch (_) {
      this.toast.error('Không lưu được bản ghi. Hãy kiểm tra kết nối và quyền Firebase Storage.');
    } finally { this.recordSaving = false; }
  }


  downloadFile() {
    if (this.selectedFile) {
      const url = URL.createObjectURL(this.selectedFile);
      const link = document.createElement('a'); link.href = url; link.download = this.selectedFile.name;
      link.click(); setTimeout(() => URL.revokeObjectURL(url), 1000); return;
    }
    if (this.meetFile) {
      const link = document.createElement('a');
      link.href = this.meetFile;
      link.download = ''; // Tên file sẽ được lấy từ URL hoặc bạn có thể chỉ định tên
      document.body.appendChild(link);
      link.click();
      document.body.removeChild(link);
    } else {
      console.error('Không có file để tải');
    }
  }


  summarizeByAI(): void {
    if (this.aiLoading || this.aiReading) return;
    if (!this.selectedFile) {
      this.toast.error('Hãy chọn file bản ghi để tóm tắt.');
      return;
    }
    if (this.selectedFile.size === 0 || this.selectedFile.size > 14 * 1024 * 1024) {
      this.toast.error('Chọn bản ghi có dữ liệu, tối đa 14 MB.');
      return;
    }
    const meetingId = this.meetId;
    this.aiLoading = true;
    this.aiError = '';
    this.summaries.summarize(meetingId, this.selectedFile).subscribe(result => {
      this.aiLoading = false;
      if (this.meetId === meetingId) this.aiResult = result;
      this.toast.success('Đã tạo và lưu bản tóm tắt AI.');
      this.vip.me().subscribe(value => this.vipAccount = value, () => {});
    }, err => {
      this.aiLoading = false;
      if (this.meetId === meetingId) {
        this.aiError = err.error?.message || 'Không xử lý được bản ghi. Vui lòng thử lại.';
        this.toast.error(this.aiError);
      }
    });
  }




  loadData(page: number): void {
    const request = ++this.historyRequest;
    this.historyLoading = true;
    this.historyError = '';
    this.service.getMyHistory(page, this.pageSize, this.searchText.trim()).subscribe((response: any) => {
      if (request !== this.historyRequest) return;
      this.historyLoading = false;
      this.lists = response.content || [];
      this.currentPage = response.number != null ? response.number : page;
      this.totalPages = response.totalPages;
      this.totalElements = response.totalElements;
      this.pages = this.totalPages > 1;
      this.countPageCanShow();
      this.noRecord = this.lists.length === 0;
    }, error => {
      if (request !== this.historyRequest) return;
      this.historyLoading = false;
      this.noRecord = false;
      this.historyError = error.status === 401 ? 'Phiên đăng nhập hết hạn. Vui lòng đăng nhập lại.'
        : error.status === 403 ? 'Tài khoản không có quyền xem lịch sử.'
        : error.error?.message || 'Không tải được lịch sử cuộc họp. Hãy kiểm tra kết nối và thử lại.';
      this.lists = [];
      this.pageRange = [];
      this.totalElements = this.totalPages = 0;
      this.pages = false;
    });
  }

  previousPage(): void {
    if (this.currentPage > 0) {
      this.loadData(this.currentPage - 1);
    }
  }

  nextPage(): void {
    if (this.currentPage < this.totalPages - 1) {
      this.loadData(this.currentPage + 1);
    }
  }

  goToPage(page: number): void {
    if (page >= 0 && page < this.totalPages) {
      this.loadData(page);
    }
  }

  countPageCanShow(): void {
    const rangeStart = Math.max(0, this.currentPage - 2);
    const rangeEnd = Math.min(this.totalPages - 1, this.currentPage + 2);
    this.pageRange = Array.from({ length: rangeEnd - rangeStart + 1 }, (_, i) => i + rangeStart);
  }
}

