import { Component, OnInit, OnDestroy, ViewChild, ElementRef, ChangeDetectorRef, HostListener } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import RecordRTC from 'recordrtc';
import { JwtService } from 'src/app/services/jwt.service';
import { MeetingService } from 'src/app/services/meeting.service';
import { MeetingRolesDto, MeetingRoleCommand } from 'src/app/models/DTO/MeetingRolesDto';
import { ToastrService } from 'ngx-toastr';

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
  styleUrls: ['./meeting-room.component.css']
})
export class MeetingRoomComponent implements OnInit, OnDestroy {
  currentTime: string = '';
  private intervalId: any;

  roomId: string = '';
  roomLink: string = '';
  videoEnabled: boolean = true;
  micEnabled: boolean = true;
  isHandRaised: boolean = false;
  isReactionPickerOpen: boolean = false;
  private reactionCloseTimer: any;
  availableReactions: string[] = ['👍', '❤️', '😂', '👏', '🎉'];
  floatingReactions: FloatingReaction[] = [];
  private reactionCounter = 0;

  isScreenSharing: boolean = false;
  isChatOpen: boolean = false;
  hasNewMessages: boolean = false;
  isRecording: boolean = false;
  recordingBusy = false;

  // --- Biến quản lý hỏi ghi hình & lưu video khi rời phòng ---
  showRecordStartPrompt: boolean = false;
  showSaveRecordModal: boolean = false;
  recordedBlob: Blob | null = null;
  private hasPromptedRecordOnJoin: boolean = false;
  private pendingExitAfterModal = false;

  localStream: MediaStream | null = null;
  screenStream: MediaStream | null = null;
  peers: { id: string; videoEnabled: boolean; micEnabled: boolean; handRaised?: boolean }[] = [];
  ws: WebSocket | null = null;
  peerConnections: Map<string, RTCPeerConnection> = new Map();
  signalQueue: Map<string, Array<{ type: string; signal: any }>> = new Map();
  pendingIceCandidates: Map<string, RTCIceCandidate[]> = new Map();
  participantId: string;
  chatMessagesList: { senderId: string; message: string; timestamp: Date }[] = [];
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
    private cdr: ChangeDetectorRef,
    private router: Router
  ) {
    this.participantId = this.jwtService.getName();
  }

  @HostListener('document:click', ['$event'])
  onDocumentClick(event: MouseEvent) {
    const target = event.target as HTMLElement;
    if (!target.closest('.reaction-wrapper')) {
      this.isReactionPickerOpen = false;
    }
  }

  async ngOnInit() {
    this.updateTime();
    this.intervalId = setInterval(() => this.updateTime(), 60000);

    this.roomId = this.route.snapshot.paramMap.get('id') || '';
    this.roomLink = `${window.location.origin}/pages/components/meeting-room/${this.roomId}`;

    this.mediaReady = this.startWebRTC();
    this.connectWebSocket();
    this.loadChatHistory();
    await this.mediaReady;
    if (this.leaving) {
      this.localStream?.getTracks().forEach(track => track.stop());
      return;
    }

    if (!this.hasPromptedRecordOnJoin && !this.isRecording) {
      this.hasPromptedRecordOnJoin = true;
      this.showRecordStartPrompt = true;
      this.cdr.detectChanges();
    }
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
        this.chatMessagesList = messages.map(msg => ({
          senderId: msg.senderId,
          message: msg.message,
          timestamp: new Date(msg.timestamp)
        }));
        this.cdr.detectChanges();
        this.scrollChatToBottom();
      },
      error: (err) => {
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
    try {
      const permissionStatus = await navigator.permissions.query({ name: 'camera' as PermissionName });
      if (this.leaving) return;
      if (permissionStatus.state === 'denied') {
        this.errorMessage = 'Quyền truy cập camera bị từ chối. Vui lòng cấp quyền trong cài đặt trình duyệt.';
        this.cdr.detectChanges();
        return;
      }

      this.localStream = await navigator.mediaDevices.getUserMedia({
        video: true,
        audio: true,
      });
      this.localStream.getAudioTracks().forEach(track => track.enabled = this.micEnabled);
      this.localStream.getVideoTracks().forEach(track => track.enabled = this.videoEnabled);
      const localVideo = document.getElementById('localVideo') as HTMLVideoElement;
      localVideo.srcObject = this.localStream;
      this.syncRecordingAudio();
    } catch (err) {
      if (this.leaving) return;
      console.error('Error accessing media devices:', err);
      this.errorMessage = 'Không thể truy cập camera hoặc microphone. Vui lòng kiểm tra quyền truy cập.';
      this.cdr.detectChanges();
    }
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

        this.cdr.detectChanges();
        setTimeout(() => {
          const localScreen = document.getElementById('localScreen') as HTMLVideoElement;
          if (localScreen && this.screenStream) {
            localScreen.srcObject = this.screenStream;
            localScreen.play().catch((err) => console.error('Error playing local screen:', err));
          }
        }, 100);

        const screenTrack = this.screenStream.getVideoTracks()[0];
        this.peerConnections.forEach((peerConnection) => {
          const videoSender = peerConnection.getSenders().find(sender => sender.track?.kind === 'video');
          if (videoSender && screenTrack) {
            videoSender.replaceTrack(screenTrack).catch(err => console.error('Error replacing track:', err));
          } else if (screenTrack) {
            peerConnection.addTrack(screenTrack, this.screenStream!);
          }
        });

        screenTrack.onended = () => {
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
    this.screenRequestVersion++;
    if (this.screenStream) {
      this.screenStream.getTracks().forEach(track => track.stop());
      this.screenStream = null;
      this.isScreenSharing = false;

      const localScreen = document.getElementById('localScreen') as HTMLVideoElement;
      if (localScreen) {
        localScreen.srcObject = null;
      }

      if (this.localStream) {
        const videoTrack = this.localStream.getVideoTracks()[0];
        if (videoTrack) {
          this.peerConnections.forEach((peerConnection) => {
            const videoSender = peerConnection.getSenders().find(sender => sender.track?.kind === 'video');
            if (videoSender) {
              videoSender.replaceTrack(videoTrack).catch(err => console.error('Error restoring track:', err));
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

  connectWebSocket() {
    if (this.leaving) return;
    const socket = new WebSocket('ws://localhost:8081/signaling');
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
      this.ws?.send(
        JSON.stringify({
          roomId: this.roomId,
          senderId: this.participantId,
          type: 'new-participant',
          token: this.jwtService.getToken(),
        })
      );
      clearTimeout(this.rolesRefreshTimer);
      this.rolesRefreshTimer = setTimeout(() => this.refreshRoles(), 1000);
    };

    this.ws.onmessage = async (event) => {
      if (this.leaving || this.ws !== socket) return;
      try {
        const data = event.data;
        if (typeof data !== 'string' || data.trim() === '') return;

        let signal;
        try {
          signal = JSON.parse(data);
        } catch (err) {
          return;
        }

        if (signal.type === 'meeting-error') {
          this.handleMeetingEvent(signal);
          return;
        }

        if (signal.roomId !== this.roomId) return;

        if (this.handleMeetingEvent(signal)) return;

        if (['offer', 'answer', 'ice-candidate', 'new-participant'].includes(signal.type)) {
          await this.mediaReady;
          if (this.leaving || this.ws !== socket) return;
        }

        const peerId = signal.senderId;
        if (signal.type === 'new-participant') this.disconnectedPeers.delete(peerId);
        if (peerId === this.participantId) return;
        if (this.disconnectedPeers.has(peerId)) return;

        let peerConnection = this.peerConnections.get(peerId);
        const nonRtcTypes = ['new-participant', 'participant-left', 'status-update', 'chat-message'];
        if (!peerConnection && !nonRtcTypes.includes(signal.type)) {
          peerConnection = this.createPeerConnection(peerId);
          this.peerConnections.set(peerId, peerConnection);
        }

        if (signal.type === 'offer' || signal.type === 'answer') {
          if (!this.signalQueue.has(peerId)) {
            this.signalQueue.set(peerId, []);
          }
          this.signalQueue.get(peerId)!.push({ type: signal.type, signal });
          await this.processSignalQueue(peerId);
        } else if (signal.type === 'ice-candidate') {
          if (peerConnection && signal.candidate && signal.candidate.candidate) {
            if (peerConnection.remoteDescription) {
              await peerConnection.addIceCandidate(new RTCIceCandidate(signal.candidate));
            } else {
              if (!this.pendingIceCandidates.has(peerId)) {
                this.pendingIceCandidates.set(peerId, []);
              }
              this.pendingIceCandidates.get(peerId)!.push(new RTCIceCandidate(signal.candidate));
            }
          }
        } else if (signal.type === 'new-participant') {
          if (!this.peers.some(peer => peer.id === peerId) && !this.disconnectedPeers.has(peerId)) {
            this.peers = [...this.peers, { id: peerId, videoEnabled: true, micEnabled: true, handRaised: false }];
            this.cdr.detectChanges();
          }
          this.sendStatusUpdate();

          if (!this.peerConnections.has(peerId)) {
            peerConnection = this.createPeerConnection(peerId);
            this.peerConnections.set(peerId, peerConnection);
            const offer = await peerConnection.createOffer();
            await peerConnection.setLocalDescription(offer);
            this.ws?.send(
              JSON.stringify({
                roomId: this.roomId,
                senderId: this.participantId,
                targetParticipantId: peerId,
                type: 'offer',
                sdp: peerConnection.localDescription,
              })
            );
          }
        } else if (signal.type === 'participant-left') {
          this.cleanupPeer(peerId);
        } else if (signal.type === 'status-update') {
          if (signal.status?.reaction?.emoji) {
            this.spawnFloatingReaction(signal.status.reaction.emoji, peerId);
          }

          const prevPeer = this.peers.find(p => p.id === peerId);
          const newlyRaised = !prevPeer?.handRaised && !!signal.status.handRaised;
          if (newlyRaised) {
            this.toast.info(`${peerId} vừa giơ tay phát biểu ✋`, '', { timeOut: 3000 });
          }

          this.peers = this.peers.map(peer =>
            peer.id === peerId
              ? {
                  ...peer,
                  videoEnabled: signal.status.videoEnabled,
                  micEnabled: signal.status.micEnabled,
                  handRaised: !!signal.status.handRaised
                }
              : peer
          );
          this.cdr.detectChanges();
        } else if (signal.type === 'chat-message') {
          this.chatMessagesList.push({
            senderId: peerId,
            message: signal.message,
            timestamp: new Date()
          });
          if (!this.isChatOpen) {
            this.hasNewMessages = true;
          }
          this.cdr.detectChanges();
          this.scrollChatToBottom();
        }
      } catch (err) {
        console.error('Error processing WebSocket message:', err);
      }
    };

    this.ws.onerror = (err) => {
      if (this.leaving || this.ws !== socket) return;
      console.error('WebSocket error:', err);
      this.errorMessage = 'Lỗi kết nối WebSocket. Vui lòng kiểm tra kết nối.';
      this.cdr.detectChanges();
    };

    this.ws.onclose = (event) => {
      if (this.ws !== socket) return;
      clearInterval(this.heartbeatTimer);
      clearTimeout(this.rolesRefreshTimer);
      if (this.leaving) return;
      this.rolesError = 'Mất kết nối phòng. Đang kết nối lại…';
      this.rolesLoading = false;
      if (event.code === 1008) {
        this.finishExit();
        return;
      }
      if (this.reconnectAttempts < this.maxReconnectAttempts) {
        this.reconnectTimer = setTimeout(() => {
          this.reconnectAttempts++;
          this.connectWebSocket();
        }, 3000);
      } else {
        this.errorMessage = 'Mất kết nối với server. Vui lòng làm mới trang.';
        this.cdr.detectChanges();
      }
    };
  }

  sendChatMessage() {
    if (!this.chatInput.trim()) return;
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
      this.chatMessagesList.push({
        senderId: this.participantId,
        message: message,
        timestamp: new Date()
      });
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

  toggleChat() {
    this.isChatOpen = !this.isChatOpen;
    if (this.isChatOpen) {
      this.hasNewMessages = false;
      this.scrollChatToBottom();
    }
    this.cdr.detectChanges();
  }

  cleanupPeer(peerId: string) {
    this.disconnectedPeers.add(peerId);
    const peerConnection = this.peerConnections.get(peerId);
    if (peerConnection) {
      peerConnection.close();
      this.peerConnections.delete(peerId);
      this.syncRecordingAudio();
    }
    this.signalQueue.delete(peerId);
    this.pendingIceCandidates.delete(peerId);

    if (this.peers.some(peer => peer.id === peerId)) {
      this.peers = this.peers.filter(peer => peer.id !== peerId);
    }

    const videoElement = document.getElementById(`peerVideo-${peerId}`) as HTMLVideoElement;
    if (videoElement) {
      videoElement.srcObject = null;
      videoElement.remove();
    }
    this.cdr.detectChanges();
  }

  async processSignalQueue(peerId: string) {
    if (this.disconnectedPeers.has(peerId)) {
      this.signalQueue.delete(peerId);
      return;
    }

    const queue = this.signalQueue.get(peerId);
    if (!queue || queue.length === 0) return;

    const peerConnection = this.peerConnections.get(peerId);
    if (!peerConnection) {
      this.signalQueue.delete(peerId);
      return;
    }

    const { type, signal } = queue[0];

    try {
      if (type === 'offer') {
        if (!signal.sdp || !signal.sdp.type || !signal.sdp.sdp || typeof signal.sdp.sdp !== 'string' || !signal.sdp.sdp.startsWith('v=')) {
          queue.shift();
          await this.processSignalQueue(peerId);
          return;
        }
        if (peerConnection.signalingState !== 'stable') {
          setTimeout(() => this.processSignalQueue(peerId), 100);
          return;
        }
        await peerConnection.setRemoteDescription(new RTCSessionDescription(signal.sdp));
        if (this.pendingIceCandidates.has(peerId)) {
          const candidates = this.pendingIceCandidates.get(peerId)!;
          for (const candidate of candidates) {
            await peerConnection.addIceCandidate(candidate);
          }
          this.pendingIceCandidates.delete(peerId);
        }
        const answer = await peerConnection.createAnswer();
        await peerConnection.setLocalDescription(answer);
        this.ws?.send(
          JSON.stringify({
            roomId: this.roomId,
            senderId: this.participantId,
            targetParticipantId: peerId,
            type: 'answer',
            sdp: peerConnection.localDescription,
          })
        );
      } else if (type === 'answer') {
        if (!signal.sdp || !signal.sdp.type || !signal.sdp.sdp || typeof signal.sdp.sdp !== 'string' || !signal.sdp.sdp.startsWith('v=')) {
          queue.shift();
          await this.processSignalQueue(peerId);
          return;
        }
        if (peerConnection.signalingState !== 'have-local-offer') {
          setTimeout(() => this.processSignalQueue(peerId), 100);
          return;
        }
        await peerConnection.setRemoteDescription(new RTCSessionDescription(signal.sdp));
        if (this.pendingIceCandidates.has(peerId)) {
          const candidates = this.pendingIceCandidates.get(peerId)!;
          for (const candidate of candidates) {
            await peerConnection.addIceCandidate(candidate);
          }
          this.pendingIceCandidates.delete(peerId);
        }
      }
      queue.shift();
      await this.processSignalQueue(peerId);
    } catch (err) {
      queue.shift();
      await this.processSignalQueue(peerId);
    }
  }

  createPeerConnection(peerId: string): RTCPeerConnection {
    if (this.disconnectedPeers.has(peerId)) {
      throw new Error(`Peer ${peerId} is disconnected`);
    }

    const peerConnection = new RTCPeerConnection({
      iceServers: [
        { urls: 'stun:stun.l.google.com:19302' },
      ],
    });

    if (this.localStream) {
      this.localStream.getTracks().forEach((track) => {
        peerConnection.addTrack(track, this.localStream!);
      });
    } else {
      this.errorMessage = 'Không có luồng video cục bộ. Vui lòng kiểm tra camera/microphone.';
      this.cdr.detectChanges();
    }

    if (this.screenStream) {
      this.screenStream.getTracks().forEach((track) => {
        peerConnection.addTrack(track, this.screenStream!);
      });
    }

    peerConnection.ontrack = (e) => {
      if (this.disconnectedPeers.has(peerId)) return;

      this.syncRecordingAudio();
      if (e.streams && e.streams[0]) {
        const remoteStream = e.streams[0];
        let videoElement = document.getElementById(`peerVideo-${peerId}`) as HTMLVideoElement;

        if (!videoElement) {
          if (!this.peers.some(peer => peer.id === peerId)) {
            this.peers = [...this.peers, { id: peerId, videoEnabled: true, micEnabled: true, handRaised: false }];
            this.cdr.detectChanges();
          }
          setTimeout(() => {
            videoElement = document.getElementById(`peerVideo-${peerId}`) as HTMLVideoElement;
            if (videoElement && !this.disconnectedPeers.has(peerId)) {
              if (videoElement.srcObject !== remoteStream) {
                videoElement.srcObject = remoteStream;
                videoElement.play().catch((err) => {
                  if (err.name === 'NotAllowedError') {
                    this.errorMessage = 'Vui lòng tương tác với trang (nhấp chuột) để phát video.';
                    this.cdr.detectChanges();
                  }
                });
              }
            }
          }, 500);
        } else if (videoElement.srcObject !== remoteStream && !this.disconnectedPeers.has(peerId)) {
          videoElement.srcObject = remoteStream;
          videoElement.play().catch((err) => {
            if (err.name === 'NotAllowedError') {
              this.errorMessage = 'Vui lòng tương tác với trang (nhấp chuột) để phát video.';
              this.cdr.detectChanges();
            }
          });
        }
      }
    };

    peerConnection.onicecandidate = (e) => {
      if (e.candidate) {
        this.ws?.send(
          JSON.stringify({
            roomId: this.roomId,
            senderId: this.participantId,
            targetParticipantId: peerId,
            type: 'ice-candidate',
            candidate: e.candidate,
          })
        );
      }
    };

    peerConnection.onconnectionstatechange = () => {
      if (peerConnection.connectionState === 'disconnected' || peerConnection.connectionState === 'closed') {
        this.cleanupPeer(peerId);
      } else if (peerConnection.connectionState === 'failed') {
        this.recreatePeerConnection(peerId);
      }
    };

    peerConnection.oniceconnectionstatechange = () => {
      if (peerConnection.iceConnectionState === 'disconnected' || peerConnection.iceConnectionState === 'closed') {
        this.cleanupPeer(peerId);
      } else if (peerConnection.iceConnectionState === 'failed') {
        this.recreatePeerConnection(peerId);
      }
    };

    return peerConnection;
  }

  async recreatePeerConnection(peerId: string) {
    if (this.disconnectedPeers.has(peerId)) return;

    let peerConnection = this.peerConnections.get(peerId);
    if (peerConnection) {
      peerConnection.close();
      this.peerConnections.delete(peerId);
      this.syncRecordingAudio();
    }

    peerConnection = this.createPeerConnection(peerId);
    this.peerConnections.set(peerId, peerConnection);

    try {
      const offer = await peerConnection.createOffer();
      await peerConnection.setLocalDescription(offer);
      this.ws?.send(
        JSON.stringify({
          roomId: this.roomId,
          senderId: this.participantId,
          targetParticipantId: peerId,
          type: 'offer',
          sdp: peerConnection.localDescription,
        })
      );
    } catch (err) {
      this.errorMessage = 'Lỗi khi tạo lại kết nối với người tham gia. Vui lòng thử lại.';
      this.cdr.detectChanges();
    }
  }

  toggleMic() {
    this.micEnabled = !this.micEnabled;
    this.localStream?.getAudioTracks().forEach((track) => {
      track.enabled = this.micEnabled;
    });
    this.sendStatusUpdate();
  }

  roleLabel(name: string): string {
    const member = this.roles && this.roles.participants.find(p => p.userName === name);
    return member && member.role === 'HOST' ? 'Host' : member && member.role === 'CO_HOST' ? 'Co-Host' : '';
  }

  refreshRoles(): void {
    if (this.leaving) return;
    this.meetingService.getRoles(this.roomId).subscribe(state => this.applyRoles(state), err => {
      if (this.leaving) return;
      this.rolesLoading = false;
      this.rolesError = err.error?.message || (err.status === 404
        ? 'API danh sách thành viên chưa sẵn sàng. Hãy kiểm tra phiên bản backend đang chạy.'
        : 'Chưa tải được danh sách thành viên. Vui lòng thử lại.');
      this.cdr.detectChanges();
    });
  }

  toggleParticipants(): void {
    this.isParticipantsOpen = !this.isParticipantsOpen;
    if (this.isParticipantsOpen) this.refreshRoles();
  }

  private applyRoles(state: MeetingRolesDto): void {
    if (this.leaving || (this.roles && state.version < this.roles.version)) return;
    const previous = this.roleLabel(this.participantId);
    this.roles = state;
    this.rolesError = '';
    this.rolesLoading = false;
    const current = this.roleLabel(this.participantId);
    if (previous !== current && current) this.toast.info('Vai trò hiện tại của bạn là ' + current + '.');
    if (state.ended) {
      this.toast.info('Host đã kết thúc cuộc họp.');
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
    if (signal.type === 'meeting-roles-updated') {
      this.applyRoles(signal.state);
      return true;
    }
    if (signal.type !== 'meeting-command') return false;
    if (signal.action === 'REMOVE') {
      this.toast.warning('Bạn đã được quản lý phòng đưa ra khỏi cuộc họp.');
      this.finishExit();
    } else if (signal.action === 'MUTE') {
      if (this.micEnabled) this.toggleMic();
      this.toast.info(signal.actorName + ' đã tắt micro của bạn.');
    } else if (signal.action === 'REQUEST_UNMUTE') {
      this.unmuteRequest = signal.actorName + ' đề nghị bạn bật micro.';
    } else if (signal.action === 'STOP_SCREEN') {
      this.stopScreenShare();
      this.toast.info(signal.actorName + ' đã dừng chia sẻ màn hình của bạn.');
    }
    return true;
  }

  toggleVideo() {
    this.videoEnabled = !this.videoEnabled;
    this.localStream?.getVideoTracks().forEach((track) => {
      track.enabled = this.videoEnabled;
    });
    this.sendStatusUpdate();
  }

  sendStatusUpdate() {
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
    }
  }

  copyLink() {
    navigator.clipboard.writeText(this.roomLink);
    alert('Đã sao chép liên kết!');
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
    clearInterval(this.intervalId);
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
    if (this.isRecording) {
      void this.stopRecording(false);
    } else if (!this.stoppingRecording) {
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
    this.peers = [];
    this.signalQueue.clear();
    this.pendingIceCandidates.clear();
    this.discardRecordedBlob();
  }

  ngOnDestroy() {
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
