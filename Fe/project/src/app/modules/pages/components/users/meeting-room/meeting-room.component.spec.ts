import { of, throwError, Subject } from 'rxjs';
import { fakeAsync, tick, flushMicrotasks } from '@angular/core/testing';
import { MeetingRoomComponent } from './meeting-room.component';

describe('MeetingRoomComponent member flow', () => {
  let component: MeetingRoomComponent;
  let service: any;
  let socket: any;
  let resolveMedia: () => void;
  let initialization: Promise<void>;
  const state = {
    meetingId: 1, roomCode: 'room', creatorId: 1, hostId: 1, coHostId: null,
    version: 0, ended: false,
    participants: [{ userId: 1, userName: 'host', displayName: 'Host', role: 'HOST' }]
  };

  beforeEach(async () => {
    service = jasmine.createSpyObj('MeetingService', ['getRoles', 'getChatHistory', 'changeRoles', 'leaveMeeting', 'getIceConfig']);
    service.getIceConfig.and.returnValue(of({ iceServers: [] }));
    service.getRoles.and.returnValue(of(state));
    service.getChatHistory.and.returnValue(of([]));
    socket = {
      send: jasmine.createSpy('send'), close: jasmine.createSpy('close'), readyState: 1,
      onopen: null, onmessage: null, onclose: null, onerror: null
    };
    spyOn(window, 'WebSocket').and.returnValue(socket);
    (window.WebSocket as any).OPEN = 1;
    (window.WebSocket as any).CLOSING = 2;
    component = new MeetingRoomComponent(
      { getName: () => 'host', getToken: () => 'jwt' } as any,
      { snapshot: { paramMap: { get: () => 'room' } } } as any,
      service,
      jasmine.createSpyObj('toast', ['info', 'error', 'warning', 'success']),
      { addParticipant: () => of({}) } as any,
      {} as any,
      { detectChanges: () => {} } as any,
      { navigate: () => {} } as any,
      { status: () => of({ status: 'APPROVED' }), ticket: () => of({ ticket: 'once' }),
        pending: () => of([]) } as any,
      {me: () => of({})} as any
    );
    const media = new Promise<void>(resolve => resolveMedia = resolve);
    spyOn(component, 'startWebRTC').and.returnValue(media);
    initialization = component.ngOnInit();
    await Promise.resolve();
    await component.joinMeeting();
  });

  it('keeps the meeting and draft while viewing VIP and rechecks entitlements on payment', () => {
    const vip = (component as any).vip;
    vip.plan = () => of({days: 30});
    vip.me = jasmine.createSpy('me').and.returnValues(of({vip: false}), of({vip: true}));
    component.admitted = true;
    component.aiInput = 'Ghi chú hôm nay';
    const dialog = document.createElement('dialog');
    document.body.appendChild(dialog);
    component.vipDialog = {nativeElement: dialog};
    try {
      component.openVip();
      expect(dialog.open).toBe(true);
      expect(component.vipAccount.vip).toBe(false);
      dialog.close();
      component.onVipUpdate(new StorageEvent('storage', {key: 'dtu.vip.updated'}));
      expect(component.vipAccount.vip).toBe(true);
      expect(component.aiInput).toBe('Ghi chú hôm nay');
      expect(component.admitted).toBe(true);
      expect(socket.close).not.toHaveBeenCalled();
      expect(service.leaveMeeting).not.toHaveBeenCalled();
    } finally { dialog.remove(); }
  });

  afterEach(async () => {
    resolveMedia();
    await initialization;
    component.ngOnDestroy();
  });

  it('retries every blocked remote playback in the user gesture', () => {
    const first = jasmine.createSpy('first playback');
    const second = jasmine.createSpy('second playback');
    (component as any).remotePlayback.set('a', first);
    (component as any).remotePlayback.set('b', second);
    component.resumeRemotePlayback();
    expect(first).toHaveBeenCalled(); expect(second).toHaveBeenCalled();
    component.cleanupPeer('a');
    first.calls.reset(); second.calls.reset();
    component.resumeRemotePlayback();
    expect(first).not.toHaveBeenCalled(); expect(second).toHaveBeenCalled();
  });

  it('joins before camera permission is resolved', () => {
    expect(window.WebSocket).toHaveBeenCalledWith(
      `${window.location.protocol === 'https:' ? 'wss:' : 'ws:'}//${window.location.host}/signaling`);
    socket.onopen();
    expect(JSON.parse(socket.send.calls.first().args[0])).toEqual({
      roomId: 'room', senderId: 'host', type: 'new-participant', ticket: 'once'
    });
  });
  it('reuses a failed AI turn on retry and displays server-provided sources', () => {
    const ask = jasmine.createSpy('ask').and.returnValue(throwError({ status: 503, error: { message: 'Overloaded' } }));
    (component as any).meetingAi = { ask };
    component.aiReady = true; component.aiInput = 'Tóm tắt cuộc họp hiện tại';
    component.sendAiQuestion();
    expect(component.aiMessages.length).toBe(1); expect(component.aiMessages[0].status).toBe('failed');
    const sources = [{ id: 'N1', noteId: 1, meetingId: 1, roomCode: 'room', meetingTitle: 'Test', excerpt: 'Nội dung mẫu' }];
    ask.and.returnValue(of({ answer: 'Tóm tắt [N1]', sources, scope: 'Cuộc họp hiện tại', coverage: 'Đã đối chiếu' }));
    component.sendAiQuestion();
    expect(component.aiMessages.length).toBe(2); expect(component.aiMessages[0].status).toBe('sent');
    expect(component.aiMessages[1].sources[0].id).toBe('N1');
    expect(ask).toHaveBeenCalledTimes(2);
  });

  it('clears recovered admission errors without overwriting camera errors', () => {
    component.errorMessage = 'Camera đang bị ứng dụng khác sử dụng';
    (component as any).admissionApi.status = () => throwError({ status: 500 });
    component.retryAdmissionConnection();
    expect(component.admissionError).toContain('HTTP 500');
    expect(component.errorMessage).toContain('Camera');
    (component as any).admissionApi.status = () => of({ status: 'APPROVED' });
    component.retryAdmissionConnection();
    expect(component.admissionError).toBe('');
    expect(component.errorMessage).toContain('Camera');
  });
  it('disables AI on room disconnect while preserving the question', () => {
    component.aiReady = true; component.aiInput = 'Hôm qua có sự kiện gì?';
    const ask = jasmine.createSpy('ask'); (component as any).meetingAi = { ask };
    socket.readyState = 3;
    socket.onclose({ code: 1006, reason: 'interrupted' });
    expect(component.aiReady).toBe(false);
    component.sendAiQuestion();
    expect(ask).not.toHaveBeenCalled();
    expect(component.aiInput).toBe('Hôm qua có sự kiện gì?');
  });
  it('requires server-confirmed membership rather than an open socket alone', async () => {
    socket.onopen();
    expect(component.aiReady).toBe(false);
    await socket.onmessage({ data: JSON.stringify({ type: 'meeting-roles-updated', roomId: 'room', state }) });
    expect(component.aiReady).toBe(true);
  });
  it('keeps the failed AI turn and reconnects when the backend reports a missing room connection', () => {
    const ask = jasmine.createSpy('ask').and.returnValue(throwError({ status: 409,
      error: { code: 'MEETING_CONNECTION_REQUIRED', message: 'Reconnect' } }));
    (component as any).meetingAi = { ask };
    component.aiReady = true; component.aiInput = 'Hôm qua có sự kiện gì?';
    component.sendAiQuestion();
    expect(component.aiReady).toBe(false); expect(socket.close).toHaveBeenCalled();
    expect(component.aiInput).toBe('Hôm qua có sự kiện gì?');
    expect(component.aiMessages[0].status).toBe('failed');
    ask.and.returnValue(of({ answer: 'Theo ghi chú hôm qua [N1]' }));
    component.prepareAiChat();
    expect(component.aiReady).toBe(true);
    component.sendAiQuestion();
    expect(component.aiMessages.length).toBe(2);
    expect(component.aiMessages[0].status).toBe('sent');
  });
  it('does not confirm AI readiness from a roles response belonging to an old socket', () => {
    const response = new Subject<any>(); service.getRoles.and.returnValue(response);
    component.prepareAiChat(); expect(component.aiJoining).toBe(true);
    (component as any).ws = { readyState: 1 };
    response.next(state); response.complete();
    expect(component.aiReady).toBe(false);
    (component as any).ws = socket;
  });
  it('reconnects the room rather than writing another participant record on AI retry', async () => {
    component.ws = null;
    const reconnect = spyOn(component, 'connectWebSocket').and.returnValue(Promise.resolve());
    const add = jasmine.createSpy('addParticipant'); (component as any).participantsService = { addParticipant: add };
    component.prepareAiChat();
    expect(reconnect).toHaveBeenCalled(); expect(add).not.toHaveBeenCalled();
    expect(component.aiReady).toBe(false);
  });

  it('keeps waiting-list failures separate from permission to enter the room', () => {
    component.roles = state as any;
    (component as any).admissionApi.pending = () => throwError({ status: 503 });
    component.retryAdmissionConnection();
    expect(component.waitingListError).toContain('HTTP 503');
    expect(component.admissionError).toBe('');
    expect(component.admitted).toBe(true);
  });

  it('does not open media or another socket when the server omits the ticket', async () => {
    component.admitted = false;
    component.ws = null;
    (component.startWebRTC as jasmine.Spy).calls.reset();
    (component as any).admissionApi.ticket = () => of({});
    const sockets = (window.WebSocket as any).calls.count();
    await component.connectWebSocket();
    expect(component.admitted).toBe(false);
    expect(component.startWebRTC).not.toHaveBeenCalled();
    expect((window.WebSocket as any).calls.count()).toBe(sockets);
    expect(component.admissionError).toContain('vé kết nối');
  });

  it('opens media even when the optional camera permissions query is unsupported', async () => {
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = 8;
    const capture: MediaStream = (canvas as any).captureStream();
    const query = spyOn(navigator.permissions, 'query').and.throwError('Unsupported permission');
    spyOn(navigator.mediaDevices, 'getUserMedia').and.returnValue(Promise.resolve(capture));
    await component.preview.setEnabled('video', true);
    await MeetingRoomComponent.prototype.startWebRTC.call(component);
    expect(query).not.toHaveBeenCalled();
    expect(component.localStream.getVideoTracks()[0]).toBe(capture.getVideoTracks()[0]);
  });

  it('shows the camera-off placeholder with a useful permission error', async () => {
    spyOn(navigator.mediaDevices, 'getUserMedia').and.returnValue(Promise.reject({ name: 'NotAllowedError' }));
    await component.preview.setEnabled('video', true);
    expect(component.videoEnabled).toBe(false);
    expect(component.micEnabled).toBe(false);
    expect(component.preview.error).toContain('cấp quyền');
  });

  it('includes the new raised-hand state in authenticated room status messages', () => {
    component.toggleHandRaise();
    const status = JSON.parse(socket.send.calls.mostRecent().args[0]);
    expect(status.type).toBe('status-update');
    expect(status.status.handRaised).toBe(true);
    expect(component.raisedHandUsers).toEqual(['Bạn']);
  });

  it('waits for the recording decision before leaving the room', async () => {
    service.leaveMeeting.and.returnValue(of(null));
    component.recordedBlob = new Blob(['synthetic recording']);
    await component.disconnect();
    expect(component.showSaveRecordModal).toBe(true);
    expect(service.leaveMeeting).not.toHaveBeenCalled();
    component.confirmDiscardRecording();
    expect(service.leaveMeeting).toHaveBeenCalledWith('room');
    expect(component.recordedBlob).toBe(null);
  });

  it('requests the elected peer to recover instead of creating a competing offer', async () => {
    const pc: any = { setConfiguration: jasmine.createSpy('configuration'), close: () => {} };
    const offer = jasmine.createSpy('offer');
    component.peerConnections.set('alice', pc);
    (component as any).negotiations.set('alice', { offer, stop: () => {} });
    await component.recreatePeerConnection('alice');
    expect(offer).not.toHaveBeenCalled();
    expect(JSON.parse(socket.send.calls.mostRecent().args[0])).toEqual({
      roomId: 'room', type: 'request-offer', targetParticipantId: 'alice'
    });
  });

  it('only the elected side generates the recovery offer', async () => {
    const pc: any = { setConfiguration: () => {}, close: () => {} };
    const offer = jasmine.createSpy('offer').and.returnValue(Promise.resolve());
    component.peerConnections.set('zoe', pc);
    (component as any).negotiations.set('zoe', { offer, stop: () => {} });
    await component.recreatePeerConnection('zoe');
    expect(offer).toHaveBeenCalledWith(true);
  });
  it('coalesces ICE configuration refresh and preserves the previous config on failure', async () => {
    await component.refreshIceConfiguration();
    const response = new Subject<any>(); service.getIceConfig.and.returnValue(response);
    const first = component.refreshIceConfiguration(), second = component.refreshIceConfiguration();
    expect(first).toBe(second);
    const servers = [{ urls: 'turn:relay.example', username: 'test', credential: 'synthetic' }];
    response.next({ iceServers: servers, turnConfigured: true }); response.complete();
    expect(await first).toBe(true); expect(component.iceStatus).toBe('configured');
    expect((component as any).iceConfig).toEqual({ iceServers: servers });
    service.getIceConfig.and.returnValue(throwError({ status: 503 }));
    expect(await component.refreshIceConfiguration()).toBe(false);
    expect(component.iceStatus).toBe('error');
    expect((component as any).iceConfig.iceServers).toBe(servers);
  });
  it('honors a recovery request even when the elected offerer still reports connected', async () => {
    const pc: any = { connectionState: 'connected', iceConnectionState: 'connected', setConfiguration: jasmine.createSpy('configure'), close: () => {} };
    const offer = jasmine.createSpy('offer').and.returnValue(Promise.resolve());
    component.peerConnections.set('zoe', pc);
    (component as any).negotiations.set('zoe', { offer, stop: () => {} });
    await component.recreatePeerConnection('zoe', true);
    expect(offer).toHaveBeenCalledWith(true); expect(pc.setConfiguration).toHaveBeenCalled();
  });
  it('deduplicates repeated manual retry clicks', async () => {
    component.peerConnections.set('zoe', { connectionState: 'connected', iceConnectionState: 'connected', close: () => {} } as any);
    const retry = spyOn(component, 'recreatePeerConnection').and.returnValue(Promise.resolve());
    await Promise.all([component.retryPeer('zoe'), component.retryPeer('zoe')]);
    expect(retry).toHaveBeenCalledTimes(1);
  });

  it('keeps a disconnected member tile and retries at most three times', fakeAsync(() => {
    const pc: any = { connectionState: 'connected', iceConnectionState: 'connected', signalingState: 'stable',
      close: jasmine.createSpy('close') };
    spyOn(window, 'RTCPeerConnection').and.returnValue(pc);
    spyOn(component, 'recreatePeerConnection').and.returnValue(Promise.resolve());
    component.createPeerConnection('member');
    pc.onconnectionstatechange();
    pc.connectionState = pc.iceConnectionState = 'disconnected';
    pc.onconnectionstatechange();
    pc.oniceconnectionstatechange();
    tick(7999);
    expect(component.recreatePeerConnection).not.toHaveBeenCalled();
    expect(component.peers.some(peer => peer.id === 'member')).toBe(true);
    tick(1); flushMicrotasks();
    tick(12000); flushMicrotasks();
    tick(12000); flushMicrotasks();
    tick(12000); flushMicrotasks();
    expect(component.recreatePeerConnection).toHaveBeenCalledTimes(3);
    expect(pc.close).not.toHaveBeenCalled();
    expect(component.mediaStates.get('member')).toContain('Thử lại');
    component.cleanupPeer('member');
    expect(pc.close).toHaveBeenCalledTimes(1);
    expect(component.peers.length).toBe(0);
  }));

  it('cancels recovery when media reconnects without removing the member', fakeAsync(() => {
    const pc: any = { connectionState: 'connected', iceConnectionState: 'connected', signalingState: 'stable', close: () => {} };
    spyOn(window, 'RTCPeerConnection').and.returnValue(pc);
    spyOn(component, 'recreatePeerConnection').and.returnValue(Promise.resolve());
    component.createPeerConnection('member');
    pc.onconnectionstatechange();
    pc.connectionState = 'disconnected'; pc.onconnectionstatechange();
    tick(1000);
    pc.connectionState = 'connected'; pc.onconnectionstatechange();
    tick(30000);
    expect(component.recreatePeerConnection).not.toHaveBeenCalled();
    expect(component.mediaStates.has('member')).toBe(false);
    expect(component.peers.length).toBe(1);
    component.cleanupPeer('member');
  }));

  it('restarts a connected peer whose expected camera never decodes frames', fakeAsync(() => {
    const pc: any = { connectionState: 'connected', iceConnectionState: 'connected', signalingState: 'stable',
      close: () => {}, getStats: () => Promise.resolve(new Map([['v',
        { type: 'inbound-rtp', kind: 'video', framesDecoded: 0 }]])) };
    spyOn(window, 'RTCPeerConnection').and.returnValue(pc);
    spyOn(component, 'recreatePeerConnection').and.returnValue(Promise.resolve());
    component.createPeerConnection('member');
    component.peers.find(p => p.id === 'member').videoEnabled = true;
    pc.onconnectionstatechange();
    for (let i = 0; i < 6; i++) { tick(4000); flushMicrotasks(); }
    tick(1000); flushMicrotasks();
    expect(component.recreatePeerConnection).toHaveBeenCalledWith('member', true);
    component.cleanupPeer('member');
  }));

  it('renders member state while camera permission is still pending', async () => {
    await socket.onmessage({ data: JSON.stringify({
      type: 'meeting-roles-updated', roomId: 'room', state
    }) });
    expect(component.roles.participants.length).toBe(1);
    expect(component.roleLabel('host')).toBe('Host');
    expect(component.rolesLoading).toBe(false);
  });

  it('receives chat while camera permission is still pending', async () => {
    await socket.onmessage({ data: JSON.stringify({
      type: 'chat-message', roomId: 'room', senderId: 'member', message: 'Xin chào'
    }) });
    expect(component.chatMessagesList.length).toBe(1);
    expect(component.chatMessagesList[0].message).toBe('Xin chào');
  });

  it('fetches members again when the panel is opened', () => {
    component.toggleParticipants();
    expect(service.getRoles).toHaveBeenCalledWith('room');
    expect(component.isParticipantsOpen).toBe(true);
    expect(component.roles.participants.length).toBe(1);
  });

  it('shows API errors and allows a successful retry', () => {
    service.getRoles.and.returnValue(throwError({ status: 404 }));
    component.refreshRoles();
    expect(component.rolesError).toContain('backend');
    expect(component.rolesLoading).toBe(false);
    service.getRoles.and.returnValue(of(state));
    component.refreshRoles();
    expect(component.rolesError).toBe('');
    expect(component.roles.participants.length).toBe(1);
  });

  it('does not process events from an old socket after reconnecting', async () => {
    const previousHandler = socket.onmessage;
    (component as any).ws = {};
    await previousHandler({ data: JSON.stringify({
      type: 'meeting-roles-updated', roomId: 'room', state
    }) });
    expect(component.roles).toBe(null);
    (component as any).ws = socket;
  });

  it('keeps the user in the room if leaving has no successor', () => {
    service.leaveMeeting.and.returnValue(throwError({
      status: 409, error: { message: 'Hãy chọn Co-Host.' }
    }));
    component.disconnect();
    expect(service.leaveMeeting).toHaveBeenCalledWith('room');
    expect(socket.close).not.toHaveBeenCalled();
    expect(component.roleBusy).toBe(false);
  });

  it('ignores a stale HTTP snapshot after a newer participant event', async () => {
    await socket.onmessage({ data: JSON.stringify({
      type: 'meeting-roles-updated', roomId: 'room',
      state: { ...state, version: 4, participants: [
        ...state.participants, { userId: 2, userName: 'member', displayName: 'Member', role: 'PARTICIPANT' }
      ] }
    }) });
    service.getRoles.and.returnValue(of({ ...state, version: 3 }));
    component.refreshRoles();
    expect(component.roles.participants.length).toBe(2);
    expect(component.roles.version).toBe(4);
  });

  it('processes moderation while media permission is pending and asks before unmuting', async () => {
    const toggle = spyOn(component, 'toggleMic').and.callFake(async () => { component.micEnabled = true; });
    await socket.onmessage({ data: JSON.stringify({
      type: 'meeting-command', roomId: 'room', action: 'MUTE', actorName: 'manager'
    }) });
    expect(component.micEnabled).toBe(false);
    await socket.onmessage({ data: JSON.stringify({
      type: 'meeting-command', roomId: 'room', action: 'REQUEST_UNMUTE', actorName: 'manager'
    }) });
    expect(component.micEnabled).toBe(false);
    expect(component.unmuteRequest).toContain('manager');
    expect(toggle).not.toHaveBeenCalled();
    component.acceptUnmute();
    expect(component.micEnabled).toBe(true);
  });

  it('does not enable the camera until the user accepts a manager request', async () => {
    const toggle = spyOn(component, 'toggleVideo').and.callFake(async () => { component.videoEnabled = true; });
    await socket.onmessage({ data: JSON.stringify({ type: 'meeting-command', roomId: 'room', action: 'REQUEST_VIDEO', actorName: 'manager' }) });
    expect(toggle).not.toHaveBeenCalled();
    expect(component.cameraRequest).toContain('manager');
    await component.acceptCameraRequest();
    expect(toggle).toHaveBeenCalledTimes(1);
    expect(component.cameraRequest).toBe('');
  });

  it('cancels a pending screen capture when the host stops sharing', async () => {
    let resolveScreen: (stream: any) => void;
    spyOn(navigator.mediaDevices, 'getDisplayMedia').and.returnValue(
      new Promise<MediaStream>(resolve => resolveScreen = resolve));
    const stop = jasmine.createSpy('stop');
    const capture = component.toggleScreenShare();
    await socket.onmessage({ data: JSON.stringify({
      type: 'meeting-command', roomId: 'room', action: 'STOP_SCREEN', actorName: 'manager'
    }) });
    resolveScreen({ getTracks: () => [{ stop }] });
    await capture;
    expect(stop).toHaveBeenCalled();
    expect(component.isScreenSharing).toBe(false);
    expect(component.screenStream).toBe(null);
  });
});
