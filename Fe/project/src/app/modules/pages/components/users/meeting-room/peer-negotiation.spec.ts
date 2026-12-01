import { PeerNegotiation } from './peer-negotiation';

describe('PeerNegotiation', () => {
  let pc: any;
  let sent: RTCSessionDescriptionInit[];
  beforeEach(() => {
    sent = [];
    pc = {
      signalingState: 'stable', remoteDescription: null, localDescription: null,
      createOffer: jasmine.createSpy('offer').and.callFake(async () => ({ type: 'offer', sdp: 'v=offer' })),
      createAnswer: jasmine.createSpy('answer').and.callFake(async () => ({ type: 'answer', sdp: 'v=answer' })),
      setLocalDescription: jasmine.createSpy('local').and.callFake(async description => {
        pc.localDescription = description;
        pc.signalingState = description.type === 'offer' ? 'have-local-offer' : 'stable';
      }),
      setRemoteDescription: jasmine.createSpy('remote').and.callFake(async description => {
        pc.remoteDescription = description;
        pc.signalingState = description.type === 'offer' ? 'have-remote-offer' : 'stable';
      }),
      addIceCandidate: jasmine.createSpy('ice').and.returnValue(Promise.resolve())
    };
  });
  it('serializes duplicate notifications so only one initial offer is sent', async () => {
    const peer = new PeerNegotiation(pc, false, d => sent.push(d));
    await Promise.all([peer.offer(), peer.offer()]);
    expect(pc.createOffer).toHaveBeenCalledTimes(1);
    expect(sent.length).toBe(1);
  });
  it('queues ICE until the remote SDP is installed', async () => {
    const peer = new PeerNegotiation(pc, true, d => sent.push(d));
    await peer.receive({ type: 'ice-candidate', candidate: { candidate: 'candidate:test' } });
    expect(pc.addIceCandidate).not.toHaveBeenCalled();
    await peer.receive({ type: 'offer', sdp: { type: 'offer', sdp: 'v=test' } });
    expect(pc.addIceCandidate).toHaveBeenCalledTimes(1);
    expect(sent[0].type).toBe('answer');
  });
  it('rolls back on the polite side of simultaneous offers', async () => {
    const peer = new PeerNegotiation(pc, true, d => sent.push(d));
    await peer.offer();
    await peer.receive({ type: 'offer', sdp: { type: 'offer', sdp: 'v=collision' } });
    expect(pc.setRemoteDescription).toHaveBeenCalledWith({ type: 'offer', sdp: 'v=collision' });
    expect(sent.map(d => d.type)).toEqual(['offer', 'answer']);
  });
  it('ignores the colliding offer and ICE on the other side, then accepts its answer', async () => {
    const peer = new PeerNegotiation(pc, false, d => sent.push(d));
    await peer.offer();
    await peer.receive({ type: 'offer', sdp: { type: 'offer', sdp: 'v=collision' } });
    await peer.receive({ type: 'ice-candidate', candidate: { candidate: 'candidate:ignored' } });
    expect(pc.setRemoteDescription).not.toHaveBeenCalled();
    expect(pc.addIceCandidate).not.toHaveBeenCalled();
    await peer.receive({ type: 'answer', sdp: { type: 'answer', sdp: 'v=answer' } });
    expect(pc.signalingState).toBe('stable');
  });
  it('restarts an unanswered offer without a signaling-state polling loop', async () => {
    const clock = spyOn(Date, 'now').and.returnValue(10000);
    const peer = new PeerNegotiation(pc, false, d => sent.push(d));
    await peer.offer();
    clock.and.returnValue(20000);
    await peer.offer(true);
    expect(pc.createOffer).toHaveBeenCalledWith({ iceRestart: true });
    expect(pc.setLocalDescription).toHaveBeenCalledWith({ type: 'rollback' });
  });
  it('does not replace a fresh offer when duplicate recovery requests arrive', async () => {
    const peer = new PeerNegotiation(pc, false, d => sent.push(d));
    await peer.offer();
    await Promise.all([peer.offer(true), peer.offer(true)]);
    expect(pc.createOffer).toHaveBeenCalledTimes(1);
  });
});

describe('Three participant WebRTC mesh', () => {
  it('connects all three pairs and survives ICE restart with a single offerer per pair', async () => {
    const connections: RTCPeerConnection[] = [];
    const negotiations: PeerNegotiation[] = [];
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = 32;
    canvas.getContext('2d').fillRect(0, 0, 32, 32);
    const stream: MediaStream = (canvas as any).captureStream(5);
    let tracks = 0;
    const errors: any[] = [];
    let timer: any;
    try {
      for (const pair of ['host-A', 'host-B', 'A-B']) {
        const a = new RTCPeerConnection({ iceServers: [] });
        const b = new RTCPeerConnection({ iceServers: [] });
        connections.push(a, b);
        stream.getTracks().forEach(track => { a.addTrack(track, stream); b.addTrack(track, stream); });
        a.ontrack = b.ontrack = () => tracks++;
        let left: PeerNegotiation, right: PeerNegotiation;
        left = new PeerNegotiation(a, false, d => right.receive({ type: d.type, sdp: d }).catch(e => errors.push(e)));
        right = new PeerNegotiation(b, true, d => left.receive({ type: d.type, sdp: d }).catch(e => errors.push(e)));
        negotiations.push(left, right);
        a.onicecandidate = e => { if (e.candidate) right.receive({ type: 'ice-candidate', candidate: e.candidate.toJSON() }).catch(e => errors.push(e)); };
        b.onicecandidate = e => { if (e.candidate) left.receive({ type: 'ice-candidate', candidate: e.candidate.toJSON() }).catch(e => errors.push(e)); };
        await left.offer();
      }
      // Match the room protocol: one designated offerer also owns recovery.
      await new Promise(resolve => setTimeout(resolve, 500));
      for (let index = 0; index < negotiations.length; index += 2) {
        await negotiations[index].offer(true);
      }
      await new Promise<void>((resolve, reject) => {
        const deadline = Date.now() + 12000;
        const check = () => {
          if (connections.every(pc => pc.connectionState === 'connected') && tracks === 6) resolve();
          else if (Date.now() > deadline) reject(new Error('Three-way mesh did not connect: ' + JSON.stringify({
            tracks, errors: errors.map(e => e.message), states: connections.map(pc => [pc.connectionState, pc.iceConnectionState, pc.signalingState, pc.iceGatheringState,
              (pc.localDescription?.sdp.match(/a=candidate:/g) || []).length, (pc.remoteDescription?.sdp.match(/a=candidate:/g) || []).length])
          })));
          else timer = setTimeout(check, 50);
        };
        check();
      });
      expect(tracks).toBe(6);
      expect(errors).toEqual([]);
    } finally {
      clearTimeout(timer);
      negotiations.forEach(peer => peer.stop());
      connections.forEach(pc => pc.close());
      stream.getTracks().forEach(track => track.stop());
    }
  }, 20000);
});
