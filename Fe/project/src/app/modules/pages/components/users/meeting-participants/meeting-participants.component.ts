import { Component, ElementRef, EventEmitter, HostListener, Input, Output } from '@angular/core';
import { avatarColor, avatarInitial } from '../participant-avatar';
import { MeetingAction, MeetingParticipant, MeetingRoleCommand, MeetingRolesDto, MeetingMediaState } from 'src/app/models/DTO/MeetingRolesDto';

@Component({
  selector: 'app-meeting-participants',
  templateUrl: './meeting-participants.component.html',
  styleUrls: ['./meeting-participants.component.css', './meeting-participants-layout.css']
})
export class MeetingParticipantsComponent {
  @Input() state: MeetingRolesDto | null = null;
  @Input() myName = '';
  @Input() busy = false;
  @Input() loading = false;
  @Input() error = '';
  @Input() media: { [name: string]: MeetingMediaState } = {};
  @Input() deviceBusy = false;
  @Output() retry = new EventEmitter<void>();
  @Output() command = new EventEmitter<MeetingRoleCommand>();
  @Output() toggleSelfMic = new EventEmitter<void>();
  @Output() toggleSelfVideo = new EventEmitter<void>();
  @Output() invite = new EventEmitter<void>();
  query = '';
  pending: MeetingRoleCommand | null = null;
  confirmation = '';
  openMenuId: number | null = null;
  readonly avatarColor = avatarColor;
  readonly avatarInitial = avatarInitial;

  constructor(private element: ElementRef) {}

  private normalize(value: string): string {
    return (value || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/đ/gi, 'd').toLowerCase();
  }
  get visibleMembers(): MeetingParticipant[] {
    const query = this.normalize(this.query.trim());
    const rank = { HOST: 0, CO_HOST: 1, PARTICIPANT: 2 };
    return (this.state?.participants || []).filter(m => this.normalize(m.displayName + ' ' + m.userName).includes(query))
      .slice().sort((a, b) => Number(!!this.device(b).handRaised) - Number(!!this.device(a).handRaised)
        || rank[a.role] - rank[b.role] || a.userName.localeCompare(b.userName));
  }
  device(member: MeetingParticipant): MeetingMediaState { return this.media[member.userName] || {}; }
  micAction(member: MeetingParticipant): void {
    if (member.userName === this.myName) { if (!this.deviceBusy) this.toggleSelfMic.emit(); }
    else if (!this.busy && this.canManage(member)) this.ask(this.device(member).micEnabled ? 'MUTE' : 'REQUEST_UNMUTE', member);
  }
  cameraAction(member: MeetingParticipant): void {
    if (member.userName === this.myName) { if (!this.deviceBusy) this.toggleSelfVideo.emit(); }
    else if (!this.busy && this.canManage(member)) this.ask('REQUEST_VIDEO', member);
  }

  toggleMenu(member: MeetingParticipant): void {
    if (this.busy || !this.canManage(member)) return;
    this.openMenuId = this.openMenuId === member.userId ? null : member.userId;
  }

  @HostListener('document:click', ['$event'])
  closeOutside(event: MouseEvent): void {
    if (!this.element.nativeElement.contains(event.target)) this.closeMenu();
  }

  @HostListener('keydown.escape', ['$event'])
  onEscape(event: KeyboardEvent): void {
    if (this.pending) {
      this.pending = null;
      event.stopPropagation();
    } else if (this.openMenuId !== null) {
      this.closeMenu();
      event.stopPropagation();
    }
  }

  closeMenu(): void {
    this.openMenuId = null;
  }

  get isHost(): boolean {
    return !!this.state && this.state.participants.some(p => p.userName === this.myName && p.role === 'HOST');
  }

  get isCoHost(): boolean {
    return !!this.state && this.state.participants.some(p => p.userName === this.myName && p.role === 'CO_HOST');
  }

  canManage(member: MeetingParticipant): boolean {
    return member.userName !== this.myName && member.role !== 'HOST'
      && (this.isHost || (this.isCoHost && member.role === 'PARTICIPANT'));
  }

  roleName(role: string): string {
    return role === 'HOST' ? 'Host' : role === 'CO_HOST' ? 'Co-Host' : 'Người tham gia';
  }

  ask(action: MeetingAction, member?: MeetingParticipant): void {
    if (!this.state) return;
    this.closeMenu();
    const labels = {
      TRANSFER_HOST: 'Chuyển quyền Host cho', SET_CO_HOST: 'Bổ nhiệm Co-Host cho',
      REVOKE_CO_HOST: 'Thu hồi quyền Co-Host của', REMOVE: 'Xóa khỏi phòng',
      MUTE: 'Tắt micro của', REQUEST_UNMUTE: 'Gửi yêu cầu bật micro cho',
      REQUEST_VIDEO: 'Gửi yêu cầu bật camera cho',
      STOP_SCREEN: 'Dừng chia sẻ màn hình của', END: 'Kết thúc cuộc họp cho tất cả mọi người'
    };
    this.confirmation = labels[action] + (member ? ' ' + member.displayName : '') + '?';
    if (action === 'TRANSFER_HOST') this.confirmation += ' Bạn sẽ trở thành người tham gia.';
    this.pending = { action, targetUserId: member ? member.userId : null, version: this.state.version };
  }

  confirm(): void {
    if (!this.pending || this.busy) return;
    const command = this.pending;
    this.pending = null;
    this.command.emit(command);
  }
}
