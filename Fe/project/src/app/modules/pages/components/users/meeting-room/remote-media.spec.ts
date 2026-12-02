import { RemoteMedia } from './remote-media';
import { PeerNegotiation } from './peer-negotiation';

describe('RemoteMedia', () => {
  const streams: MediaStream[] = [];
  function camera(): MediaStreamTrack {
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = 8;
    const stream = (canvas as any).captureStream() as MediaStream;
    streams.push(stream);
    return stream.getVideoTracks()[0];
  }
  afterEach(() => streams.splice(0).forEach(s => s.getTracks().forEach(t => t.stop())));

  it('accepts a camera track without an associated stream', () => {
    const remote = new RemoteMedia();
    const track = camera();
    remote.receive({ track, streams: [] } as any);
    expect(remote.stream.getVideoTracks()).toEqual([track]);
  });

  it('keeps the same playable stream when a camera track is replaced', () => {
    const remote = new RemoteMedia();
    const stream = remote.stream;
    remote.receive({ track: camera(), streams: [] } as any);
    const next = camera();
    remote.receive({ track: next, streams: [] } as any);
    remote.receive({ track: next, streams: [] } as any);
    expect(remote.stream).toBe(stream);
    expect(stream.getVideoTracks()).toEqual([next]);
  });

  it('receives video frames when a camera is enabled after joining without a stream', async () => {
    const a = new RTCPeerConnection({ iceServers: [] });
    const b = new RTCPeerConnection({ iceServers: [] });
    const sender = a.addTransceiver('video', { direction: 'sendrecv' }).sender;
    const remote = new RemoteMedia();
    const errors: any[] = [];
    const video = document.createElement('video');
    video.muted = true;
    document.body.appendChild(video);
    let streamless = false;
    b.ontrack = event => {
      streamless = event.streams.length === 0; remote.receive(event);
      video.srcObject = remote.stream;
      void video.play().catch(err => errors.push(err));
    };
    let left: PeerNegotiation, right: PeerNegotiation;
    left = new PeerNegotiation(a, false, d => right.receive({ type: d.type, sdp: d }).catch(e => errors.push(e)));
    right = new PeerNegotiation(b, true, d => left.receive({ type: d.type, sdp: d }).catch(e => errors.push(e)));
    a.onicecandidate = e => { if (e.candidate) void right.receive({ type: 'ice-candidate', candidate: e.candidate.toJSON() }).catch(err => errors.push(err)); };
    b.onicecandidate = e => { if (e.candidate) void left.receive({ type: 'ice-candidate', candidate: e.candidate.toJSON() }).catch(err => errors.push(err)); };
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = 32;
    const source: MediaStream = (canvas as any).captureStream(10);
    streams.push(source);
    let tick = 0;
    const drawing = setInterval(() => {
      canvas.getContext('2d').fillStyle = ++tick % 2 ? 'red' : 'blue';
      canvas.getContext('2d').fillRect(0, 0, 32, 32);
    }, 100);
    try {
      await left.offer();
      const deadline = Date.now() + 10000;
      while (b.connectionState !== 'connected' && Date.now() < deadline)
        await new Promise(resolve => setTimeout(resolve, 50));
      expect(b.connectionState).toBe('connected');
      await sender.replaceTrack(source.getVideoTracks()[0]);
      let frames = 0;
      while (!frames && Date.now() < deadline) {
        (await b.getStats()).forEach(report => {
          if (report.type === 'inbound-rtp' && report.kind === 'video') frames += report.framesDecoded || 0;
        });
        if (!frames) await new Promise(resolve => setTimeout(resolve, 50));
      }
      expect(streamless).toBe(true);
      expect(remote.stream.getVideoTracks().length).toBe(1);
      expect(frames).toBeGreaterThan(0);
      expect(errors).toEqual([]);
    } finally {
      clearInterval(drawing); left.stop(); right.stop(); a.close(); b.close();
      video.srcObject = null; video.remove();
    }
  }, 15000);
});
