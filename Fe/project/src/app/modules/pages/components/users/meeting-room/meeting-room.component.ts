import { Component, OnInit, OnDestroy, ViewChild, ElementRef, ChangeDetectorRef, HostListener } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { HttpClient } from '@angular/common/http';
import RecordRTC from 'recordrtc';
import { avatarColor, avatarInitial } from '../participant-avatar';
import { JwtService } from 'src/app/services/jwt.service';
import { MeetingNoteEntry, MeetingService } from 'src/app/services/meeting.service';
import { MeetingRolesDto, MeetingRoleCommand, MeetingMediaState } from 'src/app/models/DTO/MeetingRolesDto';
import { LobbyMedia } from './lobby-media';
import { RemoteMedia } from './remote-media';
import { MediaProgress } from './media-progress';
import { hasTurnServer, MediaRoute, probeTurnAllocation, selectedMediaRoute } from './media-connectivity';
import { ToastrService } from 'ngx-toastr';
import { ParticipantsService } from 'src/app/services/participants.service';
import { MeetingAiService, AiChatMessage } from 'src/app/services/meeting-ai.service';
import { Subscription } from 'rxjs';
import { VipService } from 'src/app/services/vip.service';
import { PeerNegotiation } from './peer-negotiation';
import { Admission, MeetingAdmissionService } from 'src/app/services/meeting-admission.service';

declare global {
  interface MediaDevices {
    getDisplayMedia(constraints: MediaStreamConstraints): Promise<MediaStream>;
  }
}

export interface FloatingReaction {
  id: number;
  emoji: string;
  senderName: string;
  leftPercent: number;
}

@Component({
  selector: 'app-meeting-room',
  templateUrl: './meeting-room.component.html',
  styleUrls: [
    './meeting-room.component.css',
    './meeting-chat-controls.css',
    './meeting-panels.css',
    './meeting-ai-vip.css',
    './meeting-room-features.css',
    './meeting-toolbar.css',
    './meeting-gallery.css',
    './meeting-prejoin.css',
    './meeting-network.css'
  ]
})
export class MeetingRoomComponent implements OnInit, OnDestroy {
  iceStatus: 'loading' | 'stun-only' | 'configured' | 'error' = 'loading';
  iceConfigError = '';
  iceRefreshing = false;
  turnProbeBusy = false;
  turnProbeMessage = '';
  peerRoutes = new Map<string, MediaRoute>();
  private routeTimers = new Map<string, any>();
  private retryingPeers = new Set<string>();
  private iceRefreshJob: Promise<boolean> | null = null;
  private turnProbeAbort: AbortController | null = null;

  get iceStatusLabel(): string {
    return this.iceStatus === 'loading' ? 'Đang tải cấu hình kết nối video…'
      : this.iceStatus === 'configured' ? 'Đã cấu hình chuyển tiếp video (TURN)'
      : this.iceStatus === 'stun-only' ? 'Chưa có máy chủ chuyển tiếp video (TURN)'
      : 'Chưa tải được cấu hình kết nối video';
  }
  refreshIceConfiguration(): Promise<boolean> {
    if (this.iceRefreshJob) return this.iceRefreshJob;
    if (this.leaving) return Promise.resolve(false);
    this.iceRefreshing = true;
    this.iceRefreshJob = this.meetingService.getIceConfig().toPromise().then(config => {
      if (this.leaving) return false;
      if (!config || !Array.isArray(config.iceServers)) throw new Error('Invalid ICE configuration');
      this.iceConfig = { iceServers: config.iceServers };
      this.iceStatus = hasTurnServer(this.iceConfig) ? 'configured' : 'stun-only';
      this.iceConfigError = '';
      return true;
    }).catch(err => {
      if (!this.leaving) {
        this.iceStatus = 'error';
        this.iceConfigError = err.error?.message || 'Chưa tải được cấu hình từ backend'
          + (typeof err.status === 'number' ? ` (HTTP ${err.status}).` : '.');
      }
      return false;
    }).then(result => {
      this.iceRefreshing = false; this.iceRefreshJob = null;
      if (!this.leaving) this.cdr.detectChanges();
      return result;
    });
    return this.iceRefreshJob;
  }
  async checkTurn(): Promise<void> {
    if (this.turnProbeBusy || this.leaving) return;
    this.turnProbeBusy = true; this.turnProbeMessage = 'Đang kiểm tra cấp địa chỉ chuyển tiếp, tối đa 12 giây…';
    const abort = new AbortController(); this.turnProbeAbort = abort;
    try {
      if (!await this.refreshIceConfiguration()) { this.turnProbeMessage = 'Không kiểm tra được vì chưa tải được cấu hình.'; return; }
      if (!hasTurnServer(this.iceConfig)) { this.turnProbeMessage = 'Backend chỉ cung cấp STUN. Cần cấu hình TURN trước khi kiểm tra.'; return; }
      const available = await probeTurnAllocation(this.iceConfig, abort.signal);
      if (!this.leaving) this.turnProbeMessage = available
        ? 'Đã nhận được địa chỉ relay từ TURN trên máy này. Cần kiểm tra camera giữa các máy để xác nhận truyền video.'
        : 'Chưa nhận được địa chỉ relay. Kiểm tra máy chủ TURN, thông tin xác thực và đường mạng.';
    } catch (_) {
      if (!this.leaving) this.turnProbeMessage = 'Trình duyệt chưa hoàn tất phép kiểm tra TURN. Hãy thử lại.';
    } finally {
      this.turnProbeBusy = false; if (this.turnProbeAbort === abort) this.turnProbeAbort = null;
      if (!this.leaving) this.cdr.detectChanges();
    }
  }
  private async updatePeerRoute(peerId: string, pc: RTCPeerConnection): Promise<void> {
    if (typeof pc.getStats !== 'function') return;
    try {
      const stats = await pc.getStats();
      if (!this.leaving && this.peerConnections.get(peerId) === pc && pc.connectionState === 'connected') {
        this.peerRoutes.set(peerId, selectedMediaRoute(stats)); this.cdr.detectChanges();
      }
    } catch (_) { /* Route diagnostics must never interrupt media. */ }
  }
  preview: LobbyMedia;
  joinRequested = false;
  showDeviceSettings = false;
  cameraRequest = '';
  memberMedia: { [name: string]: MeetingMediaState } = {};
  @ViewChild('lobbyVideo') lobbyVideo?: ElementRef<HTMLVideoElement>;

  get previewDisabled(): boolean {
    return this.preview.busy || ['REJECTED', 'EXPIRED'].includes(this.admission?.status);
  }
  get isJoiningRoom(): boolean { return this.connecting; }
  async joinMeeting(): Promise<void> {
    if (this.admission?.status !== 'APPROVED' || this.leaving) return;
    this.joinRequested = true;
    await this.connectWebSocket();
  }
  async toggleLobbyCamera(): Promise<void> { await this.preview.setEnabled('video', !this.preview.videoOn); }
  async toggleLobbyMic(): Promise<void> { await this.preview.setEnabled('audio', !this.preview.audioOn); }
  @HostListener('window:pagehide')
  stopWaitingPreview(): void { if (!this.admitted) this.preview.stop(); }

  private onLocalMediaChange(): void {
    if (this.leaving) return;
    this.videoEnabled = this.preview.videoOn;
    this.micEnabled = this.preview.audioOn;
    if (this.admitted) {
      this.localStream = this.preview.ensureStream();
      void this.updateLocalSenders();
      this.sendStatusUpdate();
    }
    this.cdr.detectChanges();
    if (!this.admitted && this.preview.videoOn) this.lobbyVideo?.nativeElement.play().catch(() => {});
    if (this.admitted && this.videoEnabled) (document.getElementById('localVideo') as HTMLVideoElement)?.play().catch(() => {});
  }
  private async updateLocalSenders(): Promise<void> {
    for (const pc of this.peerConnections.values()) {
      if (typeof pc.getTransceivers !== 'function') continue;
      for (const kind of ['audio', 'video']) {
        const track = kind === 'video' && this.isScreenSharing ? this.screenStream?.getVideoTracks()[0]
          : this.localStream?.getTracks().find(t => t.kind === kind && t.readyState === 'live');
        const sender = pc.getTransceivers().find(t => t.receiver.track.kind === kind)?.sender;
        if (sender && sender.track !== (track || null)) {
          try { await sender.replaceTrack(track || null); }
          catch (_) { if (!this.leaving) this.errorMessage = 'Chưa cập nhật được thiết bị trong cuộc họp. Hãy thử tắt/bật lại.'; }
        }
      }
    }
    this.syncRecordingAudio();
  }
  private updateMemberMedia(name: string, value: any): void {
    if (!name || !value) return;
    const state: MeetingMediaState = {};
    for (const key of ['micEnabled', 'videoEnabled', 'handRaised'])
      if (typeof value[key] === 'boolean') state[key] = value[key];
    this.memberMedia = { ...this.memberMedia, [name]: state };
  }
  async acceptCameraRequest(): Promise<void> {
    this.cameraRequest = '';
    if (!this.videoEnabled) await this.toggleVideo();
  }
  isMobileLayout = false;
  portraitLayout = true;
  isMoreOpen = false;
  focusedTileId: string | null = null;
  private galleryPageIndex = 0;
  private galleryTouch: { x: number; y: number } | null = null;
  private suppressTileClickUntil = 0;
  private galleryStageWidth = 0;
  private galleryStageHeight = 0;
  private galleryStageElement: HTMLElement | null = null;
  private galleryStageObserver: { observe(element: Element): void; disconnect(): void } | null = null;
  private galleryMeasureFrame: number | null = null;

  @ViewChild('meetingStage')
  set meetingStage(ref: ElementRef<HTMLElement> | undefined) {
    this.galleryStageObserver?.disconnect();
    this.galleryStageObserver = null;
    if (this.galleryMeasureFrame !== null) cancelAnimationFrame(this.galleryMeasureFrame);
    this.galleryStageElement = ref?.nativeElement || null;
    if (!this.galleryStageElement) return;
    const Observer = (window as any).ResizeObserver;
    if (Observer) {
      this.galleryStageObserver = new Observer(() => this.measureGalleryStage());
      this.galleryStageObserver.observe(this.galleryStageElement);
    }
    this.galleryMeasureFrame = requestAnimationFrame(() => {
      this.galleryMeasureFrame = null;
      this.measureGalleryStage();
    });
  }

  private measureGalleryStage(): void {
    if (this.leaving || !this.galleryStageElement) return;
    this.setGalleryStageSize(this.galleryStageElement.clientWidth, this.galleryStageElement.clientHeight);
  }
  private setGalleryStageSize(width: number, height: number): void {
    width = Math.round(width); height = Math.round(height);
    if (width === this.galleryStageWidth && height === this.galleryStageHeight) return;
    const firstVisibleIndex = this.focusedTileId
      ? Math.max(0, this.galleryTiles.indexOf(this.focusedTileId)) : this.galleryPage * this.galleryPageSize;
    this.galleryStageWidth = width;
    this.galleryStageHeight = height;
    this.galleryPageIndex = Math.floor(firstVisibleIndex / this.galleryPageSize);
    if (!this.leaving) this.cdr.detectChanges();
  }

  private get galleryTiles(): string[] {
    return ['self', ...(this.isScreenSharing ? ['screen'] : []), ...this.peers.map(p => 'peer:' + p.id)];
  }
  get galleryPageSize(): number {
    if (this.isMobileLayout) return this.portraitLayout ? 4 : 6;
    const width = this.galleryStageWidth || window.innerWidth;
    const height = this.galleryStageHeight || Math.max(1, window.innerHeight - 180);
    if (width < 800 || height < 360) return 4;
    if (width < 1250 || height < 640) return 6;
    if (width < 1700 || height < 780) return 9;
    return 12;
  }
  get galleryPageCount(): number { return Math.max(1, Math.ceil(this.galleryTiles.length / this.galleryPageSize)); }
  get galleryPage(): number { return Math.min(this.galleryPageIndex, this.galleryPageCount - 1); }
  get galleryVisibleTiles(): string[] {
    if (this.focusedTileId && this.galleryTiles.includes(this.focusedTileId)) return [this.focusedTileId];
    return this.galleryTiles.slice(this.galleryPage * this.galleryPageSize, (this.galleryPage + 1) * this.galleryPageSize);
  }
  get galleryColumns(): number {
    const count = this.galleryVisibleTiles.length;
    if (count <= 1) return 1;
    if (this.isMobileLayout && this.portraitLayout) return count === 2 ? 1 : 2;
    return count === 4 ? 2 : Math.min(4, Math.ceil(Math.sqrt(count)) + (count === 3 ? 1 : 0));
  }
  get galleryRows(): number { return Math.max(1, Math.ceil(this.galleryVisibleTiles.length / this.galleryColumns)); }
  get centerLastTile(): boolean {
    return !this.focusedTileId && this.galleryColumns > 1 && this.galleryVisibleTiles.length > this.galleryColumns
      && this.galleryVisibleTiles.length % this.galleryColumns === 1;
  }
  tileVisible(id: string): boolean { return this.galleryVisibleTiles.includes(id); }
  isLastGalleryTile(id: string): boolean { const tiles = this.galleryVisibleTiles; return tiles[tiles.length - 1] === id; }

  focusVideo(id: string): void {
    if (Date.now() < this.suppressTileClickUntil || !this.galleryTiles.includes(id)) return;
    this.focusedTileId = this.focusedTileId === id ? null : id;
    this.isMoreOpen = false;
  }
  returnToGallery(): void { this.focusedTileId = null; }
  changeGalleryPage(delta: number): void {
    this.focusedTileId = null;
    this.galleryPageIndex = Math.max(0, Math.min(this.galleryPageCount - 1, this.galleryPage + delta));
  }
  galleryTouchStart(event: TouchEvent): void {
    this.galleryTouch = null;
    if (this.focusedTileId || this.galleryPageCount < 2 || event.touches.length !== 1) return;
    const target = event.target as HTMLElement;
    if (target.closest('button') && !target.closest('.tile-focus-trigger')) return;
    const touch = event.touches[0];
    if (touch.clientX > 24) this.galleryTouch = { x: touch.clientX, y: touch.clientY };
  }
  galleryTouchEnd(event: TouchEvent): void {
    const start = this.galleryTouch;
    this.galleryTouch = null;
    if (!start || !event.changedTouches.length) return;
    const dx = event.changedTouches[0].clientX - start.x;
    const dy = event.changedTouches[0].clientY - start.y;
    if (Math.abs(dx) > 60 && Math.abs(dx) > Math.abs(dy) * 2) {
      this.suppressTileClickUntil = Date.now() + 350;
      this.changeGalleryPage(dx < 0 ? 1 : -1);
    }
  }

  @HostListener('window:resize')
  updateGalleryViewport(): void {
    this.isMobileLayout = window.innerWidth <= 900 || (window.innerHeight <= 500 && window.innerWidth <= 1100);
    this.portraitLayout = window.innerHeight >= window.innerWidth;
    this.isMoreOpen = false;
    this.isReactionPickerOpen = false;
    if (this.galleryStageElement) this.measureGalleryStage();
  }
  @HostListener('document:keydown.escape')
  closeGalleryPanels(): void {
    if (this.vipDialog?.nativeElement.open) return;
    this.isMoreOpen = false;
    this.isReactionPickerOpen = false;
    this.returnToGallery();
  }
  closeMoreAfterAction(event: MouseEvent): void {
    if ((event.target as HTMLElement).closest('button')) this.isMoreOpen = false;
  }
  toggleReactions(): void {
    this.isReactionPickerOpen = !this.isReactionPickerOpen;
    this.isMoreOpen = false;
  }
  admitted = false;
  admission: Admission = null;
  waitingPeople: Admission[] = [];
  admissionBusy = false;
  admissionError = '';
  waitingListError = '';
  private admissionTransportError = '';
  private waitingListPolling = false;
  roomPasscode = '';
  newPasscode = '';
  showSecurity = false;
  securityBusy = false;
  private admissionTimer: any;
  private admissionPolling = false;
  private connecting = false;

  get canReviewWaiting(): boolean {
    const role = this.roleLabel(this.participantId);
    return role === 'Host' || role === 'Co-Host';
  }
  get admissionLabel(): string {
    const labels = { PENDING: 'Đang chờ Host hoặc Co-Host chấp nhận.',
      REJECTED: 'Yêu cầu đã bị từ chối. Bạn có thể thử lại sau một phút.',
      EXPIRED: 'Yêu cầu đã hết thời gian chờ. Hãy gửi lại yêu cầu.',
      APPROVED: 'Bạn đã được chấp nhận. Kiểm tra thiết bị rồi bấm Vào cuộc họp.', CANCELLED: 'Sẵn sàng gửi yêu cầu tham gia.' };
    return labels[this.admission && this.admission.status] || 'Xác nhận để gửi yêu cầu tham gia cuộc họp.';
  }
  private admissionFailure(err: any, transport = false) {
    const status = err.name === 'TimeoutError' ? 504 : err.status;
    const messages = {
      0: 'Mất kết nối đến máy chủ. Đang thử kết nối lại.',
      401: 'Máy chủ không chấp nhận phiên đăng nhập. Vui lòng đăng nhập lại.',
      403: 'Bạn chưa được phép vào phòng hoặc quyền truy cập đã thay đổi.',
      404: 'Không tìm thấy phòng hoặc API phòng chờ trên backend đang chạy.',
      409: 'Trạng thái phòng đã thay đổi. Vui lòng vào lại phòng.',
      500: 'Máy chủ gặp lỗi khi xử lý phòng chờ.',
      502: 'Proxy chưa kết nối được backend.',
      503: 'Máy chủ phòng chờ tạm thời chưa sẵn sàng.',
      504: 'Máy chủ phòng chờ phản hồi quá lâu.'
    };
    const detail = typeof err.error?.message === 'string' ? err.error.message : '';
    this.admissionError = detail || messages[status] || 'Không xử lý được yêu cầu phòng chờ. Vui lòng thử lại.';
    if (typeof status === 'number') this.admissionError += ` (HTTP ${status})`;
    if (transport) this.admissionTransportError = this.admissionError;
  }

  private clearAdmissionTransportError(): void {
    if (this.admissionError === this.admissionTransportError) this.admissionError = '';
    this.admissionTransportError = '';
  }

  retryAdmissionConnection(): void {
    if (!this.admitted && this.admission?.status === 'APPROVED') { this.joinMeeting(); return; }
    this.pollAdmission();
  }

  reloadMeeting(): void { window.location.reload(); }
  requestAdmission() {
    if (this.admissionBusy || this.leaving) return;
    this.admissionBusy = true;
    this.joinRequested = true;
    this.admissionError = '';
    this.admissionApi.request(this.roomId, this.roomPasscode).subscribe(value => {
      this.admissionBusy = false;
      this.roomPasscode = '';
      this.admission = value;
      if (value.status === 'APPROVED') this.connectWebSocket();
    }, err => { this.admissionBusy = false; this.joinRequested = false; this.admissionFailure(err); });
  }
  private pollAdmission() {
    if (this.leaving || this.admissionPolling) return;
    this.admissionPolling = true;
    this.admissionApi.status(this.roomId).subscribe(value => {
      this.admissionPolling = false;
      if (this.leaving) return;
      const previousStatus = this.admission?.status;
      this.admission = value;
      this.clearAdmissionTransportError();
      if (!this.admitted && ['PENDING', 'APPROVED'].includes(previousStatus)
          && ['REJECTED', 'EXPIRED', 'CANCELLED'].includes(value.status)) {
        this.joinRequested = false; this.preview.stop();
      }
      if (!this.admitted && this.joinRequested && value.status === 'APPROVED') this.connectWebSocket();
      if (this.admitted && this.canReviewWaiting && !this.waitingListPolling) {
        this.waitingListPolling = true;
        this.admissionApi.pending(this.roomId).subscribe(list => {
          this.waitingListPolling = false;
          if (this.leaving) return;
          this.waitingPeople = list;
          this.waitingListError = '';
        }, err => {
          this.waitingListPolling = false;
          if (!this.leaving) this.waitingListError = 'Chưa tải được danh sách người chờ' +
            (typeof err.status === 'number' ? ` (HTTP ${err.status}).` : '.');
        });
      }
    }, err => {
      this.admissionPolling = false;
      this.admissionFailure(err, true);
      if (!this.admitted && [401, 403, 404, 409].includes(err.status)) {
        this.joinRequested = false;
        this.preview.stop();
      }
      if (this.admitted && [401, 403, 404, 409].includes(err.status)) {
        this.toast.error(this.admissionError);
        this.finishExit();
      }
    });
  }
  cancelAdmission() {
    if (this.admissionBusy) return;
    this.preview.stop();
    this.joinRequested = false;
    if (!this.admission || !['PENDING', 'APPROVED'].includes(this.admission.status)) {
      this.finishExit(); return;
    }
    this.admissionBusy = true;
    this.admissionApi.cancel(this.roomId).subscribe(() => this.finishExit(), err => {
      this.admissionBusy = false; this.admissionFailure(err);
      if ([401, 403, 404, 409].includes(err.status)) this.finishExit();
    });
  }
  reviewWaiting(person: Admission, approve: boolean) {
    if (this.securityBusy) return;
    this.securityBusy = true;
    this.admissionApi.review(this.roomId, person.id, approve).subscribe(() => {
      this.securityBusy = false; this.pollAdmission();
    }, err => { this.securityBusy = false; this.admissionFailure(err); this.pollAdmission(); });
  }
  updateSecurity(waiting: boolean, locked: boolean, passcode?: string) {
    if (this.securityBusy) return;
    this.securityBusy = true;
    this.admissionError = '';
    this.admissionApi.settings(this.roomId, waiting, locked, passcode).subscribe(value => {
      this.admission = value; this.newPasscode = ''; this.securityBusy = false;
      this.toast.success('Đã cập nhật bảo mật phòng.');
    }, err => { this.securityBusy = false; this.admissionFailure(err); });
  }
  vipAccount: any;
  vipPlan: any;
  vipPlanError = false;
  showAiHelp = false;
  @ViewChild('vipDialog') vipDialog?: ElementRef<HTMLDialogElement>;
  private vipRefresh?: Subscription;
  private planRequest?: Subscription;

  openVip(): void {
    const dialog = this.vipDialog?.nativeElement;
    if (!dialog || dialog.open) return;
    dialog.showModal();
    this.refreshVip();
    this.loadVipPlan();
  }

  loadVipPlan(): void {
    this.planRequest?.unsubscribe();
    this.vipPlanError = false;
    this.vipPlan = null;
    this.planRequest = this.vip.plan().subscribe(plan => this.vipPlan = plan, () => this.vipPlanError = true);
  }

  @HostListener('window:focus')
  @HostListener('document:visibilitychange')
  refreshVisibleVip(): void {
    if (!document.hidden && this.admitted && (this.isAiOpen || this.vipDialog?.nativeElement.open)) this.refreshVip();
  }

  @HostListener('window:storage', ['$event'])
  onVipUpdate(event: StorageEvent): void {
    if (event.key === 'dtu.vip.updated' && this.admitted) this.refreshVip();
  }

  refreshVip() {
    if (this.leaving) return;
    this.vipRefresh?.unsubscribe();
    this.vipRefresh = this.vip.me().subscribe(value => { if (!this.leaving) this.vipAccount = value; }, () => {});
  }
  isAiOpen = false;
  aiInput = '';
  aiLoading = false;
  aiReady = false;
  aiJoining = false;
  aiError = '';
  aiMessages: AiChatMessage[] = [];
  private aiRequest: Subscription;
  @ViewChild('aiMessagesContainer') aiMessagesContainer: ElementRef;

  toggleAi() {
    this.isAiOpen = !this.isAiOpen;
    if (this.isAiOpen) { this.isChatOpen = false; this.refreshVip(); }
    this.scrollAi();
  }

  private scrollAi() {
    setTimeout(() => {
      if (this.aiMessagesContainer) {
        const element = this.aiMessagesContainer.nativeElement;
        element.scrollTop = element.scrollHeight;
      }
    }, 0);
  }

  sendAiQuestion() {
    const question = this.aiInput.trim();
    if (!question || question.length > 2000 || this.aiLoading || !this.aiReady) { return; }
    if (!this.ws || this.ws.readyState !== WebSocket.OPEN) {
      this.aiReady = false;
      this.aiError = 'Kết nối phòng đang gián đoạn. Hãy bấm Thử kết nối lại; câu hỏi vẫn được giữ trong ô nhập.';
      return;
    }
    let outgoing = this.aiMessages[this.aiMessages.length - 1];
    if (!outgoing || outgoing.role !== 'user' || outgoing.status !== 'failed' || outgoing.text !== question) {
      outgoing = { role: 'user', text: question, status: 'pending' };
      this.aiMessages.push(outgoing);
    } else outgoing.status = 'pending';
    this.aiInput = '';
    this.aiError = '';
    this.aiLoading = true;
    this.scrollAi();
    this.aiRequest = this.meetingAi.ask(this.roomId, question).subscribe({
      next: result => {
        outgoing.status = 'sent';
        this.aiMessages.push({ role: 'assistant', text: result.answer, sources: result.sources || [], scope: result.scope, coverage: result.coverage });
        this.aiLoading = false;
        this.refreshVip();
        this.scrollAi();
      },
      error: err => {
        this.aiLoading = false;
        this.aiInput = question;
        outgoing.status = 'failed';
        this.refreshVip();
        this.aiError = err.error && err.error.message
          ? err.error.message : err.status === 504
            ? 'AI phản hồi quá lâu. Vui lòng thử lại sau.'
            : 'Không thể kết nối trợ lý AI. Vui lòng thử lại.';
        if (err.status === 401 || err.status === 403 || err.error?.code === 'MEETING_CONNECTION_REQUIRED') {
          this.aiReady = false;
          if (err.error?.code === 'MEETING_CONNECTION_REQUIRED')
            this.aiError = 'Kết nối phòng bị gián đoạn. Bấm Thử kết nối lại, sau đó gửi lại câu hỏi; bạn không cần nhập lại.';
          if (err.error?.code === 'MEETING_CONNECTION_REQUIRED' && this.ws?.readyState === WebSocket.OPEN)
            this.ws.close();
        }
        this.scrollAi();
      }
    });
  }

  prepareAiChat() {
    if (this.aiJoining || this.leaving) { return; }
    this.aiReady = false;
    if (!this.ws || this.ws.readyState !== WebSocket.OPEN) {
      this.aiError = 'Đang kết nối lại phòng. Câu hỏi vẫn được giữ để bạn gửi lại khi kết nối sẵn sàng.';
      void this.connectWebSocket();
      return;
    }
    const socket = this.ws;
    this.aiJoining = true;
    this.aiError = '';
    this.meetingService.getRoles(this.roomId).subscribe({
      next: state => {
        if (this.leaving || this.ws !== socket || socket.readyState !== WebSocket.OPEN) return;
        this.applyRoles(state);
        if (!this.aiReady) this.aiError = 'Máy chủ chưa xác nhận bạn trong phòng. Hãy tham gia lại phòng để hỏi AI.';
      },
      error: err => {
        if (this.leaving || this.ws !== socket) return;
        this.aiReady = false;
        this.aiJoining = false;
        this.aiError = err.status === 401
          ? 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại để hỏi AI.'
          : err.status === 403 ? 'Bạn chưa được xác nhận trong phòng hoặc không còn quyền tham gia. Hãy tham gia lại phòng.'
          : 'Chưa xác nhận được kết nối phòng. Hãy bấm Thử kết nối lại.';
      }
    });
  }
  currentTime: string = '';
  private intervalId: any;

  roomId: string = '';
  roomLink: string = '';
  videoEnabled: boolean = false;
  micEnabled: boolean = false;
  isHandRaised: boolean = false;
  isReactionPickerOpen: boolean = false;
  private reactionCloseTimer: any;
  availableReactions: string[] = ['👍', '❤️', '😂', '👏', '🎉'];
  floatingReactions: FloatingReaction[] = [];
  private reactionCounter = 0;

  // --- Biến quản lý hỏi ghi hình & lưu video khi rời phòng ---
  dismissedDeadline?: string;
  showRecordStartPrompt: boolean = false;
  showSaveRecordModal: boolean = false;
  recordedBlob: Blob | null = null;
  private hasPromptedRecordOnJoin: boolean = false;
  private pendingExitAfterModal = false;

  isScreenSharing: boolean = false;
  isChatOpen: boolean = false;
  hasNewMessages: boolean = false;
  isRecording: boolean = false;
  recordingBusy = false;
  localStream: MediaStream | null = null;
  screenStream: MediaStream | null = null;
  peers: { id: string; videoEnabled: boolean; micEnabled: boolean; handRaised?: boolean }[] = [];
  ws: WebSocket | null = null;
  peerConnections: Map<string, RTCPeerConnection> = new Map();
  private negotiations = new Map<string, PeerNegotiation>();
  private recoveryTimers = new Map<string, any>();
  private recoveryAttempts = new Map<string, number>();
  private remotePlayback = new Map<string, () => void>();
  private mediaWatchers = new Map<string, any>();
  playbackBlocked = new Set<string>();
  resumeRemotePlayback(): void {
    this.remotePlayback.forEach(play => play());
  }
  mediaStates = new Map<string, string>();
  private iceConfig: RTCConfiguration = { iceServers: [{ urls: 'stun:stun.l.google.com:19302' }] };
  private iceConfigReady: Promise<void> = Promise.resolve();
  participantId: string;
  chatMessagesList: { id: number; senderId: string; message: string; timestamp: Date }[] = [];
  private chatHistoryLoaded = false;
  chatInput: string = '';
  private reconnectAttempts = 0;
  private maxReconnectAttempts = 5;
  roles: MeetingRolesDto | null = null;
  rolesError = '';
  rolesLoading = true;
  private mediaReady: Promise<void> = Promise.resolve();
  private screenRequestVersion = 0;
  private rolesRefreshTimer: any;
  isParticipantsOpen = false;
  participantsPosition: { x: number; y: number } | null = null;
  participantsDragOffset: { x: number; y: number } | null = null;
  roleBusy = false;
  unmuteRequest = '';
  private leaving = false;
  private heartbeatTimer: any;
  private reconnectTimer: any;
  private lastHeartbeat = 0;
  errorMessage: string | null = null;
  private disconnectedPeers: Set<string> = new Set();
  private recorder: RecordRTC | null = null;
  private recordingCapture: MediaStream | null = null;
  private recordingAudioContext: AudioContext | null = null;
  private recordingAudioOutput: MediaStreamAudioDestinationNode | null = null;
  private recordingAudioSources = new Map<MediaStreamTrack, MediaStreamAudioSourceNode>();
  private stoppingRecording: Promise<Blob | null> | null = null;
  @ViewChild('chatMessages') chatMessagesContainer!: ElementRef;

  constructor(
    private jwtService: JwtService,
    private route: ActivatedRoute,
    private meetingService: MeetingService,
    private toast: ToastrService,
    private participantsService: ParticipantsService,
    private meetingAi: MeetingAiService,
    private cdr: ChangeDetectorRef,
    private router: Router,
    private admissionApi: MeetingAdmissionService,
    private vip: VipService
  ) {
    this.participantId = this.jwtService.getName();
    this.preview = new LobbyMedia(() => this.onLocalMediaChange(), () => {
      if (!this.leaving && !this.admitted) this.cdr.detectChanges();
    });
    this.updateGalleryViewport();
  }

  @HostListener('document:click', ['$event'])
  onDocumentClick(event: MouseEvent) {
    const target = event.target as HTMLElement;
    if (!target.closest('.reaction-wrapper')) {
      this.isReactionPickerOpen = false;
    }
    if (!target.closest('.control-bar')) this.isMoreOpen = false;
  }

  async ngOnInit() {
    this.updateTime();
    this.intervalId = setInterval(() => this.updateTime(), 60000);

    this.roomId = this.route.snapshot.paramMap.get('id') || '';
    this.roomLink = `${window.location.origin}/pages/components/meeting-room/${this.roomId}`;
    console.log('Joining room:', this.roomId, 'with participantId:', this.participantId);

    this.pollAdmission();
    this.admissionTimer = setInterval(() => this.pollAdmission(), 3000);

  }

  // --- XỬ LÝ XÁC NHẬN GHI HÌNH ĐẦU BUỔI HỌP ---
  acceptAutoRecord() {
    this.showRecordStartPrompt = false;
    this.startRecording();
  }

  declineAutoRecord() {
    this.showRecordStartPrompt = false;
    this.cdr.detectChanges();
  }

  // --- TÍNH NĂNG GIƠ TAY & THẢ BIỂU CẢM (ĐỒNG BỘ REAL-TIME QUA STATUS-UPDATE) ---
  toggleHandRaise() {
    this.isHandRaised = !this.isHandRaised;
    this.sendStatusUpdate();
    if (this.isHandRaised) {
      this.toast.info('Bạn đã giơ tay phát biểu ✋', '', { timeOut: 2000 });
    }
    this.cdr.detectChanges();
  }

  onReactionMouseEnter() {
    clearTimeout(this.reactionCloseTimer);
    this.isReactionPickerOpen = true;
  }

  onReactionMouseLeave() {
    this.reactionCloseTimer = setTimeout(() => {
      this.isReactionPickerOpen = false;
      this.cdr.detectChanges();
    }, 180);
  }

  sendReaction(emoji: string) {
    this.isReactionPickerOpen = false;
    clearTimeout(this.reactionCloseTimer);
    this.spawnFloatingReaction(emoji, 'Bạn');

    if (this.ws && this.ws.readyState === WebSocket.OPEN) {
      this.ws.send(
        JSON.stringify({
          roomId: this.roomId,
          senderId: this.participantId,
          type: 'status-update',
          status: {
            videoEnabled: this.videoEnabled,
            micEnabled: this.micEnabled,
            handRaised: this.isHandRaised,
            reaction: {
              emoji: emoji,
              nonce: Date.now() + Math.random()
            }
          },
        })
      );
    }
  }

  private spawnFloatingReaction(emoji: string, senderName: string) {
    const id = ++this.reactionCounter;
    const leftPercent = 15 + Math.floor(Math.random() * 70);
    this.floatingReactions = [...this.floatingReactions, { id, emoji, senderName, leftPercent }];
    this.cdr.detectChanges();

    setTimeout(() => {
      this.floatingReactions = this.floatingReactions.filter(r => r.id !== id);
      this.cdr.detectChanges();
    }, 3200);
  }

  get raisedHandUsers(): string[] {
    const list: string[] = [];
    if (this.isHandRaised) list.push('Bạn');
    this.peers.forEach(p => {
      if (p.handRaised) list.push(p.id);
    });
    return list;
  }

  loadChatHistory() {
    this.meetingService.getChatHistory(this.roomId).subscribe({
      next: (messages: any[]) => {
        const history = messages.map(msg => ({ ...msg, timestamp: new Date(msg.timestamp) }));
        const messagesById = new Map(history.concat(this.chatMessagesList).map(msg => [msg.id, msg]));
        this.chatMessagesList = Array.from(messagesById.values()).sort((a, b) =>
          a.timestamp.getTime() - b.timestamp.getTime() || a.id - b.id);
        this.cdr.detectChanges();
        this.scrollChatToBottom();
      },
      error: (err) => {
        this.chatHistoryLoaded = false;
        console.error('Error loading chat history:', err);
        this.errorMessage = 'Không thể tải lịch sử chat. Vui lòng thử lại.';
        this.cdr.detectChanges();
      }
    });
  }

  scrollChatToBottom() {
    setTimeout(() => {
      if (this.chatMessagesContainer) {
        const container = this.chatMessagesContainer.nativeElement;
        container.scrollTop = container.scrollHeight;
      }
    }, 0);
  }

  async startWebRTC() {
    const stream = await this.preview.enterRoom();
    if (this.leaving) { stream.getTracks().forEach(t => t.stop()); return; }
    this.localStream = stream;
    this.videoEnabled = this.preview.videoOn;
    this.micEnabled = this.preview.audioOn;
    const video = document.getElementById('localVideo') as HTMLVideoElement;
    if (video) {
      video.srcObject = stream;
      if (stream.getVideoTracks().length) void video.play().catch(() => {});
    }
    this.syncRecordingAudio();
  }

  async toggleScreenShare() {
    if (this.isScreenSharing) {
      this.stopScreenShare();
    } else {
      try {
        const requestVersion = ++this.screenRequestVersion;
        const stream = await navigator.mediaDevices.getDisplayMedia({
          video: true,
          audio: true,
        });
        if (this.leaving || requestVersion !== this.screenRequestVersion) {
          stream.getTracks().forEach(track => track.stop());
          return;
        }
        this.screenStream = stream;
        this.isScreenSharing = true;
        this.focusedTileId = 'screen';
        console.log('Screen stream initialized with tracks:', this.screenStream.getTracks());

        this.cdr.detectChanges();
        setTimeout(() => {
          const localScreen = document.getElementById('localScreen') as HTMLVideoElement;
          if (localScreen && this.screenStream) {
            localScreen.srcObject = this.screenStream;
            localScreen.play().catch((err) => console.error('Error playing local screen:', err));
            console.log('Assigned screen stream to localScreen element');
          } else {
            console.error('localScreen element or screenStream not found');
          }
        }, 100);

        const screenTrack = this.screenStream.getVideoTracks()[0];
        this.peerConnections.forEach((peerConnection, peerId) => {
          const videoSender = peerConnection.getSenders().find(sender => sender.track?.kind === 'video');
          if (videoSender && screenTrack) {
            videoSender.replaceTrack(screenTrack).then(() => {
              console.log('Replaced video track with screen track for peer:', peerId);
            }).catch(err => console.error('Error replacing track:', err));
          } else if (screenTrack) {
            peerConnection.addTrack(screenTrack, this.screenStream!);
            console.log('Added screen track to peer:', peerId);
          }
        });

        screenTrack.onended = () => {
          console.log('Screen sharing ended by user');
          this.stopScreenShare();
        };

        this.cdr.detectChanges();
      } catch (error) {
        if (this.leaving) return;
        console.error('Error accessing display media:', error);
        this.errorMessage = (error as Error).name === 'NotAllowedError'
          ? 'Quyền chia sẻ màn hình bị từ chối. Vui lòng cấp quyền.'
          : 'Không thể chia sẻ màn hình. Vui lòng thử lại.';
        this.isScreenSharing = false;
        this.screenStream = null;
        this.cdr.detectChanges();
      }
    }
  }

  stopScreenShare() {
    if (this.focusedTileId === 'screen') this.returnToGallery();
    this.screenRequestVersion++;
    if (this.screenStream) {
      this.screenStream.getTracks().forEach(track => track.stop());
      this.screenStream = null;
      this.isScreenSharing = false;
      console.log('Stopped screen sharing');

      const localScreen = document.getElementById('localScreen') as HTMLVideoElement;
      if (localScreen) {
        localScreen.srcObject = null;
        console.log('Cleared localScreen srcObject');
      }

      if (this.localStream) {
        const videoTrack = this.localStream.getVideoTracks()[0];
        if (videoTrack) {
          this.peerConnections.forEach((peerConnection, peerId) => {
            const videoSender = peerConnection.getSenders().find(sender => sender.track?.kind === 'video');
            if (videoSender) {
              videoSender.replaceTrack(videoTrack).then(() => {
                console.log('Restored camera video track for peer:', peerId);
              }).catch(err => console.error('Error restoring track:', err));
            }
          });
        }
      }

      this.cdr.detectChanges();
    }
  }

  async startRecording(): Promise<void> {
    if (this.leaving || this.recordingBusy || this.recorder || this.showSaveRecordModal) return;
    if (!navigator.mediaDevices?.getDisplayMedia) {
      this.errorMessage = 'Trình duyệt không hỗ trợ quay cửa sổ cuộc họp.';
      this.cdr.detectChanges();
      return;
    }

    this.recordingBusy = true;
    this.errorMessage = null;
    try {
      const capture = await navigator.mediaDevices.getDisplayMedia({ video: true, audio: false });
      if (this.leaving) {
        capture.getTracks().forEach(track => track.stop());
        return;
      }
      this.recordingCapture = capture;
      const videoTrack = capture.getVideoTracks()[0];
      if (!videoTrack) {
        throw new Error('No live display video track');
      }
      const settings = videoTrack.getSettings() as MediaTrackSettings & { displaySurface?: string };
      if (settings.displaySurface === 'monitor') {
        this.errorMessage = 'Hãy chọn cửa sổ hoặc tab cuộc họp để ghi.';
        this.releaseRecordingCapture();
        return;
      }

      const audioContext = new AudioContext();
      this.recordingAudioContext = audioContext;
      const audioOutput = audioContext.createMediaStreamDestination();
      this.recordingAudioOutput = audioOutput;
      this.syncRecordingAudio();
      await audioContext.resume();
      if (this.leaving) {
        this.releaseRecordingCapture();
        return;
      }
      if (videoTrack.readyState === 'ended') {
        throw new Error('Display capture ended before recording started');
      }

      const stream = new MediaStream([videoTrack, ...audioOutput.stream.getAudioTracks()]);
      const recorder = new RecordRTC(stream, {
        type: 'video',
        mimeType: 'video/webm;codecs=vp8,opus',
        timeSlice: 1000,
        videoBitsPerSecond: 2500000,
        audioBitsPerSecond: 128000,
      });
      recorder.startRecording();
      this.recorder = recorder;
      videoTrack.onended = () => this.stopRecording();
      this.isRecording = true;
      this.toast.info('Đang ghi hình cuộc họp.');
    } catch (err) {
      this.releaseRecordingCapture();
      if (!this.leaving && err.name !== 'NotAllowedError' && err.name !== 'AbortError') {
        console.error('Error starting meeting recording:', err);
        this.errorMessage = 'Không thể ghi cửa sổ cuộc họp. Vui lòng thử lại.';
      }
    } finally {
      this.recordingBusy = false;
      if (!this.leaving) this.cdr.detectChanges();
    }
  }

  private syncRecordingAudio(): void {
    const context = this.recordingAudioContext;
    const output = this.recordingAudioOutput;
    if (!context || !output) return;

    const tracks = new Set(this.localStream?.getAudioTracks() || []);
    this.peerConnections.forEach(connection => {
      connection.getReceivers().forEach(({ track }) => {
        if (track?.kind === 'audio') tracks.add(track);
      });
    });

    this.recordingAudioSources.forEach((source, track) => {
      if (!tracks.has(track) || track.readyState === 'ended') {
        source.disconnect();
        this.recordingAudioSources.delete(track);
      }
    });
    tracks.forEach(track => {
      if (track.readyState !== 'live' || this.recordingAudioSources.has(track)) return;
      const source = context.createMediaStreamSource(new MediaStream([track]));
      source.connect(output);
      this.recordingAudioSources.set(track, source);
    });
  }

  private releaseRecordingCapture(): void {
    this.recordingCapture?.getTracks().forEach(track => {
      track.onended = null;
      track.stop();
    });
    this.recordingCapture = null;
    this.recordingAudioSources.forEach(source => source.disconnect());
    this.recordingAudioSources.clear();
    this.recordingAudioOutput?.stream.getTracks().forEach(track => track.stop());
    this.recordingAudioOutput = null;
    this.recordingAudioContext?.close().catch(err => console.error('Error closing recording audio:', err));
    this.recordingAudioContext = null;
  }

  stopRecording(askToSave: boolean = true): Promise<Blob | null> {
    if (this.stoppingRecording) return this.stoppingRecording;
    const recorder = this.recorder;
    if (!recorder || !this.isRecording) return Promise.resolve(this.recordedBlob);

    this.isRecording = false;
    this.recordingBusy = true;
    const completion = new Promise<Blob | null>(resolve => {
      try {
        recorder.stopRecording(() => {
          try {
            const blob = recorder.getBlob();
            resolve(blob && blob.size ? blob : null);
          } catch (err) {
            console.error('Cannot read meeting recording:', err);
            resolve(null);
          }
        });
      } catch (err) {
        console.error('Cannot finalize meeting recording:', err);
        resolve(null);
      }
    });
    this.stoppingRecording = completion.then(blob => {
      this.recorder = null;
      this.releaseRecordingCapture();
      this.recordedBlob = blob;
      this.recordingBusy = false;
      this.stoppingRecording = null;
      if (!this.leaving) {
        if (!blob) this.errorMessage = 'Không thể hoàn tất bản ghi cuộc họp.';
        if (askToSave && blob) this.showSaveRecordModal = true;
        this.cdr.detectChanges();
      }
      return blob;
    });
    return this.stoppingRecording;
  }

  toggleRecording(): void {
    if (this.isRecording) {
      void this.stopRecording();
    } else {
      void this.startRecording();
    }
  }

  private downloadRecordedBlob() {
    if (!this.recordedBlob) return;
    const url = URL.createObjectURL(this.recordedBlob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `DTU-Meet-${this.roomId}-${new Date().toISOString().slice(0, 19).replace(/:/g, '-')}.webm`;
    a.click();
    URL.revokeObjectURL(url);
    this.recordedBlob = null;
  }

  private discardRecordedBlob() {
    this.recordedBlob = null;
    this.recorder = null;
  }

  confirmSaveRecording() {
    const isLeavingFlow = this.pendingExitAfterModal;
    this.showSaveRecordModal = false;
    this.pendingExitAfterModal = false;
    this.downloadRecordedBlob();
    this.toast.success('Đã lưu video cuộc họp về máy!');
    if (isLeavingFlow) {
      this.executeLeaveMeeting();
    }
  }

  confirmDiscardRecording() {
    const isLeavingFlow = this.pendingExitAfterModal;
    this.showSaveRecordModal = false;
    this.pendingExitAfterModal = false;
    this.discardRecordedBlob();
    this.toast.info('Đã xóa bản ghi tạm, không lưu về máy.');
    if (isLeavingFlow) {
      this.executeLeaveMeeting();
    }
  }

  async connectWebSocket() {
    if (this.leaving || this.connecting || (this.ws && this.ws.readyState < WebSocket.CLOSING)) return;
    this.connecting = true;
    try {
      const result = await this.admissionApi.ticket(this.roomId).toPromise();
      if (this.leaving) return;
      if (!result || typeof result.ticket !== 'string' || !result.ticket.trim()) {
        this.admissionError = 'Máy chủ chưa cấp vé kết nối phòng hợp lệ. Vui lòng thử kết nối lại.';
        return;
      }
      this.clearAdmissionTransportError();
      if (!this.admitted) {
        this.admitted = true;
        this.cdr.detectChanges();
        this.iceConfigReady = this.refreshIceConfiguration().then(() => {});
        this.mediaReady = Promise.all([this.startWebRTC(), this.iceConfigReady]).then(() => {
          if (!this.leaving && !this.hasPromptedRecordOnJoin && !this.isRecording) {
            this.hasPromptedRecordOnJoin = true;
            this.showRecordStartPrompt = true;
            this.cdr.detectChanges();
          }
        });
      }
      this.openWebSocket(result.ticket);
    } catch (err) {
      this.joinRequested = false;
      this.admissionFailure(err, true);
      if (this.admitted && [401, 403, 404, 409].includes(err.status)) {
        this.toast.error(this.admissionError); this.finishExit();
      }
    }
    finally { this.connecting = false; }
  }

  private openWebSocket(ticket: string) {
    if (this.leaving) return;
    this.aiReady = false;
    this.aiJoining = false;
    this.chatHistoryLoaded = false;
    const socket = new WebSocket(`${window.location.protocol === 'https:' ? 'wss:' : 'ws:'}//${window.location.host}/signaling`);
    this.ws = socket;

    this.ws.onopen = () => {
      if (this.leaving || this.ws !== socket) return;
      this.reconnectAttempts = 0;
      this.lastHeartbeat = Date.now();
      clearInterval(this.heartbeatTimer);
      this.heartbeatTimer = setInterval(() => {
        if (Date.now() - this.lastHeartbeat > 25000) {
          this.ws?.close();
        } else if (this.ws && this.ws.readyState === WebSocket.OPEN) {
          this.ws.send(JSON.stringify({ type: 'heartbeat' }));
        }
      }, 10000);
      console.log('WebSocket connected for participant:', this.participantId);
      this.reconnectAttempts = 0;
      this.ws?.send(
        JSON.stringify({
          roomId: this.roomId,
          senderId: this.participantId,
          type: 'new-participant',
          ticket,
        })
      );
      // Recover a missed initial snapshot and expose HTTP errors in the member panel.
      clearTimeout(this.rolesRefreshTimer);
      this.rolesRefreshTimer = setTimeout(() => this.refreshRoles(), 1000);
    };

    this.ws.onmessage = async (event) => {
      if (this.leaving || this.ws !== socket) return;
      try {
        const data = event.data;
        if (typeof data !== 'string' || data.trim() === '') {
          console.warn('Received empty or invalid WebSocket message:', data);
          return;
        }

        let signal;
        try {
          signal = JSON.parse(data);
        } catch (err) {
          console.error('Error parsing WebSocket message:', data, err);
          return;
        }

        console.log('Received signal:', signal);

        if (signal.type === 'meeting-error') {
          this.handleMeetingEvent(signal);
          return;
        }

        if (signal.roomId !== this.roomId) {
          console.log('Ignoring signal for different room:', signal.roomId);
          return;
        }

        if (this.handleMeetingEvent(signal)) return;

        if (signal.type === 'chat-error') {
          this.toast.error(signal.message);
          return;
        }
        if (signal.type === 'chat-message') {
          if (!this.chatMessagesList.some(message => message.id === signal.id)) {
            this.chatMessagesList.push({
              id: signal.id,
              senderId: signal.senderId,
              message: signal.message,
              timestamp: new Date(signal.timestamp)
            });
          }
          this.hasNewMessages = !this.isChatOpen && signal.senderId !== this.participantId;
          this.cdr.detectChanges();
          this.scrollChatToBottom();
          return;
        }

        // Room state and heartbeats remain responsive while media permission is pending.
        if (['offer', 'answer', 'ice-candidate', 'new-participant', 'request-offer'].includes(signal.type)) {
          await this.mediaReady;
          if (this.leaving || this.ws !== socket) return;
        }

        const peerId = signal.senderId;
        if (signal.type === 'new-participant') this.disconnectedPeers.delete(peerId);
        if (peerId === this.participantId) {
          console.log('Ignoring signal from self');
          return;
        }

        if (this.disconnectedPeers.has(peerId)) {
          console.log(`Ignoring signal from disconnected peer: ${peerId}, type: ${signal.type}`);
          return;
        }

        if (['offer', 'answer', 'ice-candidate', 'new-participant', 'request-offer'].includes(signal.type)) {
          this.ensurePeerTile(peerId);
          if (!this.peerConnections.has(peerId)) this.createPeerConnection(peerId);
          const negotiation = this.negotiations.get(peerId)!;
          if (signal.type === 'new-participant') {
            if (this.participantId < peerId) await negotiation.offer();
          } else if (signal.type === 'request-offer') {
            if (this.participantId < peerId) await this.recreatePeerConnection(peerId, true);
          } else {
            await negotiation.receive(signal);
          }
        } else if (signal.type === 'participant-left') {
          console.log('Participant left:', peerId);
          this.cleanupPeer(peerId);
        } else if (signal.type === 'status-update') {
          this.updateMemberMedia(peerId, signal.status);
          console.log('Received status update from:', peerId, signal.status);
          if (signal.status?.reaction && this.availableReactions.includes(signal.status.reaction.emoji)) {
            this.spawnFloatingReaction(signal.status.reaction.emoji, this.participantDisplayName(peerId));
          }
          this.peers = this.peers.map(peer =>
            peer.id === peerId
              ? { ...peer, videoEnabled: signal.status.videoEnabled, micEnabled: signal.status.micEnabled, handRaised: !!signal.status.handRaised }
              : peer
          );
          this.cdr.detectChanges();

        }
      } catch (err) {
        console.error('Error processing WebSocket message:', err);
        this.errorMessage = 'Lỗi xử lý tin nhắn WebSocket. Vui lòng thử lại.';
        this.cdr.detectChanges();
      }
    };

    this.ws.onerror = (err) => {
      if (this.leaving || this.ws !== socket) return;
      this.aiReady = false;
      console.error('WebSocket error:', err);
      this.errorMessage = 'Lỗi kết nối WebSocket. Vui lòng kiểm tra kết nối.';
      this.cdr.detectChanges();
    };

    this.ws.onclose = (event) => {
      if (this.ws !== socket) return;
      this.aiReady = false;
      this.aiJoining = false;
      clearInterval(this.heartbeatTimer);
      clearTimeout(this.rolesRefreshTimer);
      if (this.leaving) return;
      if (this.isAiOpen) this.aiError = 'Mất kết nối phòng. Hãy chờ kết nối lại hoặc bấm Thử kết nối lại để tiếp tục hỏi AI.';
      this.rolesError = 'Mất kết nối phòng. Đang kết nối lại…';
      this.rolesLoading = false;
      if (event.code === 1008) {
        this.finishExit();
        return;
      }
      console.log('WebSocket closed, code:', event.code, 'reason:', event.reason);
      if (this.reconnectAttempts < this.maxReconnectAttempts) {
        console.log(`Reconnecting WebSocket, attempt ${this.reconnectAttempts + 1}`);
        this.reconnectTimer = setTimeout(() => {
          this.reconnectAttempts++;
          this.connectWebSocket();
        }, 3000);
      } else {
        console.error('Max reconnect attempts reached. Please refresh the page.');
        this.errorMessage = 'Mất kết nối với server. Vui lòng làm mới trang.';
        this.cdr.detectChanges();
      }
    };
  }

  sendChatMessage() {
    if (!this.chatInput.trim()) {
      return;
    }
    if (!this.ws || this.ws.readyState !== WebSocket.OPEN) {
      this.errorMessage = 'Không thể gửi tin nhắn. Kết nối WebSocket không hoạt động.';
      this.cdr.detectChanges();
      return;
    }

    const message = this.chatInput.trim();
    const chatMessage = {
      roomId: this.roomId,
      senderId: this.participantId,
      type: 'chat-message',
      message: message
    };

    try {
      this.ws.send(JSON.stringify(chatMessage));

      this.chatInput = '';
      this.hasNewMessages = false;
      this.cdr.detectChanges();
      this.scrollChatToBottom();
    } catch (err) {
      console.error('Error sending chat message:', err);
      this.errorMessage = 'Lỗi khi gửi tin nhắn. Vui lòng thử lại.';
      this.cdr.detectChanges();
    }
  }

  isNoteOpen = false;
  noteLoaded = false;
  noteBusy = false;
  noteContent = '';
  savedNote = '';
  noteEntries: MeetingNoteEntry[] = [];
  selectedNoteId: number | null = null;
  noteStatus = '';
  downloadingMeetingText = false;
  showDownloadFormats = false;

  downloadMeetingText(format: 'txt' | 'docx'): void {
    this.showDownloadFormats = false;
    this.downloadingMeetingText = true;
    this.meetingService.downloadMeetingText(this.roomId, format).subscribe(() => {
      this.downloadingMeetingText = false;
    }, error => {
      this.downloadingMeetingText = false;
      this.noteStatus = error instanceof Error ? error.message : 'Không tải được tệp. Vui lòng thử lại.';
    });
  }

  notePosition: { x: number; y: number } | null = null;
  private noteDrag: { pointerId: number; offsetX: number; offsetY: number } | null = null;

  startNoteDrag(event: PointerEvent, panel: HTMLElement): void {
    if (!event.isPrimary || event.button !== 0) {
      return;
    }
    const handle = event.currentTarget as HTMLElement;
    const bounds = panel.getBoundingClientRect();
    this.noteDrag = {
      pointerId: event.pointerId,
      offsetX: event.clientX - bounds.left,
      offsetY: event.clientY - bounds.top
    };
    handle.setPointerCapture(event.pointerId);
  }

  moveNoteDrag(event: PointerEvent, panel: HTMLElement): void {
    const drag = this.noteDrag;
    if (drag && drag.pointerId === event.pointerId) {
      this.positionNote(panel, event.clientX - drag.offsetX, event.clientY - drag.offsetY);
    }
  }

  endNoteDrag(event: PointerEvent): void {
    if (this.noteDrag?.pointerId === event.pointerId) {
      this.noteDrag = null;
    }
  }

  moveNoteWithKeyboard(event: KeyboardEvent, panel: HTMLElement): void {
    const directions = { ArrowLeft: [-16, 0], ArrowRight: [16, 0], ArrowUp: [0, -16], ArrowDown: [0, 16] };
    const movement = directions[event.key];
    if (!Array.isArray(movement)) {
      return;
    }
    event.preventDefault();
    const bounds = panel.getBoundingClientRect();
    this.positionNote(panel, bounds.left + movement[0], bounds.top + movement[1]);
  }

  keepNoteInView(panel: HTMLElement): void {
    if (this.notePosition) {
      this.positionNote(panel, this.notePosition.x, this.notePosition.y);
    }
  }

  private positionNote(panel: HTMLElement, x: number, y: number): void {
    const bounds = panel.getBoundingClientRect();
    this.notePosition = {
      x: Math.max(0, Math.min(x, document.documentElement.clientWidth - bounds.width)),
      y: Math.max(0, Math.min(y, document.documentElement.clientHeight - bounds.height))
    };
  }

  toggleNote(): void {
    this.noteDrag = null;
    this.notePosition = null;
    this.showDownloadFormats = false;
    this.isNoteOpen = !this.isNoteOpen;
    if (this.isNoteOpen && !this.noteLoaded && !this.noteBusy) {
      this.noteBusy = true;
      this.noteStatus = 'Đang tải ghi chú…';
      this.meetingService.getNotes(this.roomId).subscribe(entries => {
        this.noteEntries = entries;
        this.selectNote(entries[0]?.id ?? null);
        this.noteLoaded = true;
        this.noteBusy = false;
        this.noteStatus = '';
      }, () => {
        this.noteBusy = false;
        this.noteStatus = 'Không tải được ghi chú. Đóng và mở lại để thử lại.';
      });
    }
  }

  selectNote(id: number | null): void {
    this.selectedNoteId = id;
    this.noteContent = this.savedNote = this.noteEntries.find(note => note.id === id)?.content ?? '';
    this.noteStatus = '';
    this.showDownloadFormats = false;
  }

  saveNote(): void {
    if (!this.noteLoaded || this.noteBusy || this.noteContent === this.savedNote
      || (this.selectedNoteId === null && !this.noteContent.trim())) {
      return;
    }
    this.noteBusy = true;
    this.noteStatus = 'Đang lưu…';
    this.meetingService.saveNote(this.roomId, this.selectedNoteId, this.noteContent).subscribe(note => {
      this.noteEntries = this.selectedNoteId === null
        ? [...this.noteEntries, note]
        : this.noteEntries.map(entry => entry.id === note.id ? note : entry);
      this.selectNote(note.id);
      this.noteBusy = false;
      this.noteStatus = 'Đã lưu ghi chú.';
    }, () => {
      this.noteBusy = false;
      this.noteStatus = 'Không lưu được. Bạn có thể thử lại.';
    });
  }

  toggleChat() {
    this.isChatOpen = !this.isChatOpen;
    if (this.isChatOpen) { this.isAiOpen = false; }
    if (this.isChatOpen) {
      this.hasNewMessages = false;
      this.scrollChatToBottom();
    }
    this.cdr.detectChanges();
  }

  private ensurePeerTile(peerId: string): void {
    if (!this.peers.some(peer => peer.id === peerId)) {
      this.peers = [...this.peers, { id: peerId, videoEnabled: true, micEnabled: true }];
      this.mediaStates.set(peerId, 'Đang kết nối video…');
      this.cdr.detectChanges();
    }
  }

  cleanupPeer(peerId: string) {
    clearInterval(this.mediaWatchers.get(peerId)); this.mediaWatchers.delete(peerId);
    this.remotePlayback.delete(peerId); this.playbackBlocked.delete(peerId);
    clearTimeout(this.routeTimers.get(peerId)); this.routeTimers.delete(peerId); this.peerRoutes.delete(peerId);
    this.retryingPeers.delete(peerId);
    const media = { ...this.memberMedia }; delete media[peerId]; this.memberMedia = media;
    if (this.focusedTileId === 'peer:' + peerId) this.returnToGallery();
    this.disconnectedPeers.add(peerId);
    clearTimeout(this.recoveryTimers.get(peerId));
    this.recoveryTimers.delete(peerId);
    this.recoveryAttempts.delete(peerId);
    this.negotiations.get(peerId)?.stop();
    this.negotiations.delete(peerId);
    const pc = this.peerConnections.get(peerId);
    this.peerConnections.delete(peerId);
    if (pc) {
      pc.onconnectionstatechange = null;
      pc.oniceconnectionstatechange = null;
      pc.ontrack = null;
      pc.onicecandidate = null;
      pc.close();
    }
    this.syncRecordingAudio();
    this.mediaStates.delete(peerId);
    this.peers = this.peers.filter(peer => peer.id !== peerId);
    this.cdr.detectChanges();
  }

  private scheduleRecovery(peerId: string, pc: RTCPeerConnection, delay: number, stalled = false): void {
    if (this.recoveryTimers.has(peerId) || this.leaving || this.peerConnections.get(peerId) !== pc) return;
    if (!stalled && pc.connectionState === 'connected' && pc.iceConnectionState === 'connected') return;
    this.mediaStates.set(peerId, delay === 20000 ? 'Đang kết nối video…' : 'Đang kết nối lại video…');
    this.cdr.detectChanges();
    this.recoveryTimers.set(peerId, setTimeout(async () => {
      this.recoveryTimers.delete(peerId);
      if (this.leaving || this.peerConnections.get(peerId) !== pc || (!stalled && pc.connectionState === 'connected')) return;
      const attempts = this.recoveryAttempts.get(peerId) || 0;
      if (attempts >= 3) {
        this.mediaStates.set(peerId, 'Chưa nhận được video. Kiểm tra kết nối mạng rồi bấm Thử lại.');
        this.cdr.detectChanges();
        return;
      }
      this.recoveryAttempts.set(peerId, attempts + 1);
      try {
        // Roll back an unanswered offer before a bounded ICE restart.
        await this.recreatePeerConnection(peerId, stalled);
      } catch (err) {
        console.warn('Peer recovery failed', peerId, (err as Error).name);
      }
      this.scheduleRecovery(peerId, pc, 12000, stalled);
    }, delay));
  }

  async retryPeer(peerId: string): Promise<void> {
    if (this.retryingPeers.has(peerId) || this.leaving) return;
    this.retryingPeers.add(peerId);
    try {
      await this.iceConfigReady;
      const pc = this.peerConnections.get(peerId);
      if (!pc || this.leaving) return;
      clearTimeout(this.recoveryTimers.get(peerId)); this.recoveryTimers.delete(peerId);
      this.recoveryAttempts.set(peerId, 0);
      this.mediaStates.set(peerId, 'Đang thử kết nối lại video…');
      await this.recreatePeerConnection(peerId, true);
      this.remotePlayback.get(peerId)?.();
      this.scheduleRecovery(peerId, pc, 12000, true);
    } finally { this.retryingPeers.delete(peerId); if (!this.leaving) this.cdr.detectChanges(); }
  }

  createPeerConnection(peerId: string): RTCPeerConnection {
    if (this.disconnectedPeers.has(peerId)) {
      console.log(`Prevented creating peer connection for disconnected peer: ${peerId}`);
      throw new Error(`Peer ${peerId} is disconnected`);
    }

    const existing = this.peerConnections.get(peerId);
    if (existing) return existing;
    const peerConnection = new RTCPeerConnection(this.iceConfig);
    this.peerConnections.set(peerId, peerConnection);
    this.negotiations.set(peerId, new PeerNegotiation(peerConnection, this.participantId > peerId, description => {
      if (this.ws?.readyState === WebSocket.OPEN && this.peerConnections.get(peerId) === peerConnection) {
        this.ws.send(JSON.stringify({ roomId: this.roomId, targetParticipantId: peerId,
          type: description.type, sdp: description }));
      }
    }));
    this.ensurePeerTile(peerId);

    if (this.localStream) {
      this.localStream.getTracks().forEach((track) => {
        peerConnection.addTrack(track, this.localStream!);
        console.log('Added track to peer:', peerId, track);
      });
    }
    // Reserve both m-lines even when joining with devices off. Later enabling
    // devices uses replaceTrack instead of rebuilding/renegotiating the room.
    if (typeof peerConnection.addTransceiver === 'function') {
      for (const kind of ['audio', 'video']) {
        if (!peerConnection.getTransceivers().some(t => t.receiver.track.kind === kind))
          peerConnection.addTransceiver(kind, { direction: 'sendrecv' });
      }
    }

    if (this.screenStream) {
      this.screenStream.getTracks().forEach((track) => {
        peerConnection.addTrack(track, this.screenStream!);
        console.log('Added screen track to peer:', peerId, track);
      });
    }

    const remoteMedia = new RemoteMedia();
    const bindRemoteVideo = () => {
      if (this.leaving || this.disconnectedPeers.has(peerId)
          || this.peerConnections.get(peerId) !== peerConnection) return;
      const video = document.getElementById(`peerVideo-${peerId}`) as HTMLVideoElement;
      if (!video) return;
      if (video.srcObject !== remoteMedia.stream) video.srcObject = remoteMedia.stream;
      video.muted = false;
      void video.play().then(() => {
        if (this.leaving || this.peerConnections.get(peerId) !== peerConnection) return;
        this.playbackBlocked.delete(peerId); this.cdr.detectChanges();
      }).catch(err => {
        if (this.leaving || this.peerConnections.get(peerId) !== peerConnection) return;
        if (err.name === 'NotAllowedError') {
          this.playbackBlocked.add(peerId);
          this.cdr.detectChanges();
        }
      });
      this.syncRecordingAudio();
    };
    this.remotePlayback.set(peerId, bindRemoteVideo);
    const progress = new MediaProgress();
    let checking = false;
    let lastRecovery = 0;
    const watch = async () => {
      if (checking || this.leaving || document.hidden || peerConnection.connectionState !== 'connected') return;
      checking = true;
      try {
        const stats = await peerConnection.getStats();
        if (this.leaving || this.peerConnections.get(peerId) !== peerConnection) return;
        const peer = this.peers.find(p => p.id === peerId);
        const stalled = progress.observe(stats, !!peer?.videoEnabled, Date.now(), !!peer?.micEnabled);
        const video = document.getElementById(`peerVideo-${peerId}`) as HTMLVideoElement;
        if (video && (video.srcObject !== remoteMedia.stream || video.paused)
            && !this.playbackBlocked.has(peerId)) bindRemoteVideo();
        const healthy = peer && (peer.videoEnabled
          ? progress.videoAdvanced && remoteMedia.stream.getVideoTracks().length > 0 && video?.readyState >= 2
          : !peer.micEnabled || progress.hasReceivedAudio);
        if (!stalled && healthy) {
          clearTimeout(this.recoveryTimers.get(peerId)); this.recoveryTimers.delete(peerId);
          this.mediaStates.delete(peerId); this.recoveryAttempts.delete(peerId);
        }
        if (stalled && Date.now() - lastRecovery >= 30000 && !this.playbackBlocked.has(peerId)) {
          lastRecovery = Date.now();
          this.scheduleRecovery(peerId, peerConnection, 1000, true);
        }
      } catch (_) { /* Unsupported stats must not interrupt a working call. */ }
      finally { checking = false; }
    };
    this.mediaWatchers.set(peerId, setInterval(watch, 4000));
    peerConnection.ontrack = event => {
      if (this.leaving || this.disconnectedPeers.has(peerId)
          || this.peerConnections.get(peerId) !== peerConnection) return;
      remoteMedia.receive(event);
      this.ensurePeerTile(peerId);
      this.cdr.detectChanges();
      // Reserved sendrecv transceivers can deliver tracks without event.streams.
      // The track unmutes when the remote camera starts sending real frames.
      if (event.track) event.track.onunmute = bindRemoteVideo;
      bindRemoteVideo();
      setTimeout(bindRemoteVideo, 500);
    };

    peerConnection.onicecandidate = (e) => {
      if (e.candidate) {
        console.log('Sending ICE candidate to:', peerId);
        this.ws?.send(
          JSON.stringify({
            roomId: this.roomId,
            senderId: this.participantId,
            targetParticipantId: peerId,
            type: 'ice-candidate',
            candidate: e.candidate,
          })
        );
      } else {
        console.log('End of ICE candidates for peer:', peerId);
      }
    };

    const updateConnection = () => {
      if (this.leaving || this.peerConnections.get(peerId) !== peerConnection) return;
      console.info('WebRTC peer state', peerId, peerConnection.connectionState,
        peerConnection.iceConnectionState, peerConnection.signalingState);
      if (peerConnection.connectionState === 'connected') {
        clearTimeout(this.routeTimers.get(peerId));
        void this.updatePeerRoute(peerId, peerConnection);
        this.routeTimers.set(peerId, setTimeout(() => this.updatePeerRoute(peerId, peerConnection), 1000));
        clearTimeout(this.recoveryTimers.get(peerId));
        this.recoveryTimers.delete(peerId);
        this.syncRecordingAudio();
    this.mediaStates.delete(peerId);
        this.sendStatusUpdate();
      } else if (peerConnection.connectionState === 'failed' || peerConnection.iceConnectionState === 'failed') {
        this.peerRoutes.delete(peerId);
        this.scheduleRecovery(peerId, peerConnection, 1000);
      } else if (peerConnection.connectionState === 'disconnected' || peerConnection.iceConnectionState === 'disconnected') {
        this.peerRoutes.delete(peerId);
        this.scheduleRecovery(peerId, peerConnection, 8000);
      }
      this.cdr.detectChanges();
    };
    peerConnection.onconnectionstatechange = updateConnection;
    peerConnection.oniceconnectionstatechange = updateConnection;
    // Also detect connections that never progress beyond 'new'/'checking'.
    this.scheduleRecovery(peerId, peerConnection, 20000);

    return peerConnection;
  }

  async recreatePeerConnection(peerId: string, force = false) {
    if (this.leaving || this.disconnectedPeers.has(peerId)) return;
    const pc = this.peerConnections.get(peerId);
    if (!pc) return;
    // Refresh expiring TURN credentials before recovery, including long meetings.
    await this.refreshIceConfiguration();
    if (this.leaving || this.peerConnections.get(peerId) !== pc) return;
    if (!force && pc.connectionState === 'connected' && pc.iceConnectionState === 'connected') return;
    pc.setConfiguration(this.iceConfig);
    // One deterministic offerer per pair prevents simultaneous recovery loops.
    if (this.participantId < peerId) await this.negotiations.get(peerId)?.offer(true);
    else if (this.ws?.readyState === WebSocket.OPEN) {
      this.ws.send(JSON.stringify({ roomId: this.roomId, type: 'request-offer', targetParticipantId: peerId }));
    }
  }

  async toggleMic(): Promise<void> { await this.preview.setEnabled('audio', !this.micEnabled); }

  roleLabel(name: string): string {
    const member = this.roles && this.roles.participants.find(p => p.userName === name);
    return member && member.role === 'HOST' ? 'Host' : member && member.role === 'CO_HOST' ? 'Co-Host' : '';
  }

  participantDisplayName(name: string): string {
    const member = this.roles?.participants.find(participant => participant.userName === name);
    return member?.displayName?.trim() || name?.trim() || '';
  }

  avatarInitial(name: string): string {
    return avatarInitial(this.participantDisplayName(name), name);
  }

  googleAvatarUrl(name: string): string | null {
    return this.roles?.participants.find(participant => participant.userName === name)?.googleAvatarUrl || null;
  }

  readonly avatarColor = avatarColor;

  refreshRoles(): void {
    if (this.leaving) return;
    const socket = this.ws;
    this.meetingService.getRoles(this.roomId).subscribe(state => {
      if (this.ws === socket && socket?.readyState === WebSocket.OPEN) this.applyRoles(state);
    }, err => {
      if (this.leaving || this.ws !== socket) return;
      if (err.status === 401 || err.status === 403) this.aiReady = false;
      this.rolesLoading = false;
      this.rolesError = err.error?.message || (err.status === 404
        ? 'API danh sách thành viên chưa sẵn sàng. Hãy kiểm tra phiên bản backend đang chạy.'
        : 'Chưa tải được danh sách thành viên. Vui lòng thử lại.');
      this.cdr.detectChanges();
    });
  }

  toggleParticipants(): void {
    this.isMoreOpen = false;
    this.isReactionPickerOpen = false;
    this.isParticipantsOpen = !this.isParticipantsOpen;
    if (this.isParticipantsOpen) this.refreshRoles();
  }

  startParticipantsDrag(event: PointerEvent, panel: HTMLElement): void {
    if (this.isMobileLayout) return;
    if (!event.isPrimary || event.button !== 0) return;
    const bounds = panel.getBoundingClientRect();
    (event.currentTarget as HTMLElement).setPointerCapture(event.pointerId);
    this.participantsDragOffset = { x: event.clientX - bounds.left, y: event.clientY - bounds.top };
  }

  moveParticipantsDrag(event: PointerEvent, panel: HTMLElement): void {
    const offset = this.participantsDragOffset;
    if (!offset || !(event.currentTarget as HTMLElement).hasPointerCapture(event.pointerId)) return;
    this.setParticipantsPosition(event.clientX - offset.x, event.clientY - offset.y, panel);
  }

  moveParticipantsWithKey(event: KeyboardEvent, panel: HTMLElement): void {
    const steps: { [key: string]: { x: number; y: number } } = {
      ArrowLeft: { x: -16, y: 0 },
      ArrowRight: { x: 16, y: 0 },
      ArrowUp: { x: 0, y: -16 },
      ArrowDown: { x: 0, y: 16 }
    };
    const step = steps[event.key];
    if (!step) return;
    event.preventDefault();
    const bounds = panel.getBoundingClientRect();
    this.setParticipantsPosition(bounds.left + step.x, bounds.top + step.y, panel);
  }

  fitParticipantsPopover(panel: HTMLElement): void {
    if (!this.participantsPosition) return;
    this.setParticipantsPosition(this.participantsPosition.x, this.participantsPosition.y, panel);
  }

  private setParticipantsPosition(x: number, y: number, panel: HTMLElement): void {
    this.participantsPosition = {
      x: Math.max(0, Math.min(x, document.documentElement.clientWidth - panel.offsetWidth)),
      y: Math.max(0, Math.min(y, document.documentElement.clientHeight - panel.offsetHeight))
    };
  }

  private applyRoles(state: MeetingRolesDto): void {
    if (this.leaving || (this.roles && state.version < this.roles.version)) return;
    const previous = this.roleLabel(this.participantId);
    // Membership comes from the server, never from the media transport state.
    const members = new Set(state.participants.map(member => member.userName));
    for (const peer of [...this.peers]) if (!members.has(peer.id)) this.cleanupPeer(peer.id);
    for (const member of state.participants) {
      if (member.userName !== this.participantId) {
        this.disconnectedPeers.delete(member.userName);
        this.ensurePeerTile(member.userName);
        const peerId = member.userName;
        this.mediaReady.then(async () => {
          if (this.leaving || !this.roles?.participants.some(p => p.userName === peerId)
              || this.ws?.readyState !== WebSocket.OPEN || this.peerConnections.has(peerId)) return;
          this.createPeerConnection(peerId);
          // Recover missed join notifications; the other side may also send an offer.
          if (this.participantId < peerId) await this.negotiations.get(peerId)?.offer();
        }).catch(err => console.warn('Cannot initialize peer', peerId, err.name));
      }
    }
    this.roles = state;
    this.rolesError = '';
    this.rolesLoading = false;
    this.aiReady = !state.ended && members.has(this.participantId) && this.ws?.readyState === WebSocket.OPEN;
    this.aiJoining = false;
    if (this.aiReady && this.aiError.includes('kết nối')) this.aiError = '';
    const current = this.roleLabel(this.participantId);
    if (previous !== current && current) this.toast.info('Vai trò hiện tại của bạn là ' + current + '.');
    if (state.ended) {
      this.toast.info(state.deadlineAt && Date.now() >= new Date(state.deadlineAt).getTime()
        ? 'Cuộc họp đã hết thời lượng của gói.' : 'Host đã kết thúc cuộc họp.');
      this.finishExit();
      return;
    }
    this.cdr.detectChanges();
  }

  changeMeetingRole(command: MeetingRoleCommand): void {
    if (this.roleBusy || this.leaving) return;
    this.roleBusy = true;
    this.meetingService.changeRoles(this.roomId, command).subscribe(state => {
      this.roleBusy = false;
      this.applyRoles(state);
      if (!state.ended) this.toast.success('Đã thực hiện thao tác.');
    }, err => {
      this.roleBusy = false;
      this.toast.error(err.error?.message || 'Không thực hiện được thao tác. Vui lòng thử lại.');
      this.refreshRoles();
    });
  }

  acceptUnmute(): void {
    this.unmuteRequest = '';
    if (!this.micEnabled) this.toggleMic();
  }

  private handleMeetingEvent(signal: any): boolean {
    if (signal.type === 'meeting-error') {
      this.toast.error(signal.message);
      this.finishExit();
      return true;
    }
    if (signal.type === 'heartbeat') {
      this.lastHeartbeat = Date.now();
      this.refreshRoles();
      return true;
    }
    if (signal.type === 'meeting-time-warning') {
      this.toast.warning('Cuộc họp còn khoảng ' + Math.max(1, Math.ceil(signal.remainingSeconds / 60)) + ' phút theo gói của người tạo.');
      return true;
    }
    if (signal.type === 'meeting-roles-updated') {
      this.applyRoles(signal.state);
      this.mediaReady.then(() => { if (!this.leaving) this.sendStatusUpdate(); });
      if (!this.chatHistoryLoaded) {
        this.chatHistoryLoaded = true;
        this.loadChatHistory();
      }
      return true;
    }
    if (signal.type !== 'meeting-command') return false;
    if (signal.action === 'REMOVE') {
      this.toast.warning('Bạn đã được quản lý phòng đưa ra khỏi cuộc họp.');
      this.finishExit();
    } else if (signal.action === 'MUTE') {
      void this.preview.setEnabled('audio', false);
      this.toast.info(signal.actorName + ' đã tắt micro của bạn.');
    } else if (signal.action === 'REQUEST_UNMUTE') {
      this.unmuteRequest = signal.actorName + ' đề nghị bạn bật micro.';
    } else if (signal.action === 'REQUEST_VIDEO') {
      this.cameraRequest = signal.actorName + ' đề nghị bạn bật camera.';
    } else if (signal.action === 'STOP_SCREEN') {
      this.stopScreenShare();
      this.toast.info(signal.actorName + ' đã dừng chia sẻ màn hình của bạn.');
    }
    return true;
  }

  async toggleVideo(): Promise<void> { await this.preview.setEnabled('video', !this.videoEnabled); }

  sendStatusUpdate() {
    this.updateMemberMedia(this.participantId, { videoEnabled: this.videoEnabled, micEnabled: this.micEnabled, handRaised: this.isHandRaised });
    if (this.ws && this.ws.readyState === WebSocket.OPEN) {
      this.ws.send(
        JSON.stringify({
          roomId: this.roomId,
          senderId: this.participantId,
          type: 'status-update',
          status: {
            videoEnabled: this.videoEnabled,
            micEnabled: this.micEnabled,
            handRaised: this.isHandRaised,
          },
        })
      );
      console.log('Sent status update:', { videoEnabled: this.videoEnabled, micEnabled: this.micEnabled });
    }
  }

  async copyLink(): Promise<void> {
    try { await navigator.clipboard.writeText(this.roomLink); this.toast.success('Đã sao chép liên kết mời tham gia.'); }
    catch (_) { this.toast.error('Chưa sao chép được liên kết. Bạn có thể sao chép địa chỉ phòng trên thanh địa chỉ.'); }
  }

  async disconnect() {
    if (this.roleBusy || this.leaving) return;

    if (this.isRecording || this.stoppingRecording) {
      await this.stopRecording(false);
    }

    if (this.recordedBlob) {
      this.pendingExitAfterModal = true;
      this.showSaveRecordModal = true;
      this.cdr.detectChanges();
      return;
    }

    this.executeLeaveMeeting();
  }

  private executeLeaveMeeting(): void {
    if (this.roleBusy || this.leaving) return;
    this.roleBusy = true;
    this.meetingService.leaveMeeting(this.roomId).subscribe(() => {
      this.finishExit();
    }, err => {
      this.roleBusy = false;
      this.toast.error(err.error?.message || 'Không thể rời phòng. Hãy kiểm tra kết nối.');
      this.refreshRoles();
    });
  }

  private finishExit(): void {
    this.cleanupRoom();
    this.router.navigate(['/pages/components/home-main']);
  }

  private cleanupRoom(): void {
    this.leaving = true;
    this.aiReady = false;
    this.aiJoining = false;
    this.turnProbeAbort?.abort(); this.turnProbeAbort = null;
    this.routeTimers.forEach(timer => clearTimeout(timer)); this.routeTimers.clear(); this.peerRoutes.clear();
    this.retryingPeers.clear();
    this.preview.destroy();
    this.memberMedia = {};
    this.galleryStageObserver?.disconnect();
    this.galleryStageObserver = null;
    if (this.galleryMeasureFrame !== null) cancelAnimationFrame(this.galleryMeasureFrame);
    this.galleryMeasureFrame = null;
    if (this.aiRequest) { this.aiRequest.unsubscribe(); }
    clearInterval(this.intervalId);
    clearInterval(this.admissionTimer);
    clearInterval(this.heartbeatTimer);
    clearTimeout(this.reconnectTimer);
    clearTimeout(this.rolesRefreshTimer);
    clearTimeout(this.reactionCloseTimer);
    const socket = this.ws;
    this.ws = null;
    if (socket) {
      socket.onclose = null;
      socket.onmessage = null;
      socket.onopen = null;
      socket.close();
    }
    if (this.isRecording || this.stoppingRecording) {
      this.stopRecording(false).then(() => this.downloadRecordedBlob());
    } else {
      this.releaseRecordingCapture();
    }
    this.stopScreenShare();
    this.localStream?.getTracks().forEach(track => track.stop());
    this.peerConnections.forEach(pc => {
      pc.onconnectionstatechange = null;
      pc.oniceconnectionstatechange = null;
      pc.close();
    });
    this.peerConnections.clear();
    this.mediaWatchers.forEach(timer => clearInterval(timer)); this.mediaWatchers.clear();
    this.remotePlayback.clear(); this.playbackBlocked.clear();
    this.peers = [];
    this.negotiations.forEach(negotiation => negotiation.stop());
    this.negotiations.clear();
    this.recoveryTimers.forEach(timer => clearTimeout(timer));
    this.recoveryTimers.clear();
    this.recoveryAttempts.clear();
    this.mediaStates.clear();
  }

  ngOnDestroy() {
    this.vipRefresh?.unsubscribe();
    this.planRequest?.unsubscribe();
    this.cleanupRoom();
  }

  trackByPeerId(index: number, peer: { id: string }): string {
    return peer.id;
  }

  updateTime() {
    const now = new Date();
    const time = now.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
    const date = now.toLocaleDateString('vi-VN', { weekday: 'short', day: '2-digit', month: '2-digit' });
    this.currentTime = `${time} • ${date}`;
  }

}
